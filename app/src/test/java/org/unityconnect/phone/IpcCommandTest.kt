package org.unityconnect.phone

import android.Manifest
import android.app.role.RoleManager
import android.content.*
import android.content.pm.*
import android.os.Looper
import android.telecom.TelecomManager
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBinder
import org.unityconnect.phone.integration.PhoneIpcService
import org.unityconnect.phone.ipc.IUnityPhone
import org.unityconnect.phone.ipc.IPhoneEvents
import java.security.cert.CertificateFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=PhoneApplication::class)
@LooperMode(LooperMode.Mode.PAUSED)
class IpcCommandTest {
    private lateinit var controller: org.robolectric.android.controller.ServiceController<PhoneIpcService>
    private lateinit var app: PhoneApplication
    private lateinit var api: IUnityPhone
    @Before fun setup() {
        app=RuntimeEnvironment.getApplication() as PhoneApplication
        val certificate=javaClass.getResourceAsStream("/companion-preview-next.cer")!!.use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val signing=Shadow.newInstanceOf(SigningInfo::class.java)
        Shadows.shadowOf(signing).setSignatures(arrayOf(Signature(certificate.encoded)))
        val info=PackageInfo().apply {
            packageName="org.unityconnect.companion.preview.next"
            signingInfo=signing
            applicationInfo=ApplicationInfo().apply { packageName=infoPackage(); uid=12345 }
        }
        Shadows.shadowOf(app.packageManager).installPackage(info)
        controller=Robolectric.buildService(PhoneIpcService::class.java).create()
        api=IUnityPhone.Stub.asInterface(controller.get().onBind(Intent().setComponent(ComponentName(app,PhoneIpcService::class.java))))
        ShadowBinder.setCallingUid(12345)
        runBlocking { app.settings.integration(false) }
        repeat(200) { Shadows.shadowOf(Looper.getMainLooper()).idle(); if(!app.preferences.value.loaded || app.preferences.value.integration) Thread.sleep(5) }
    }
    private fun infoPackage()="org.unityconnect.companion.preview.next"
    private fun consent() {
        runBlocking { app.settings.integration(true) }
        repeat(200) { Shadows.shadowOf(Looper.getMainLooper()).idle(); if(app.preferences.value.integration) return; Thread.sleep(5) }
        fail("Consent preference did not load")
    }
    @After fun close() { controller.destroy(); ShadowBinder.reset() }
    private fun request(method: String, args: JSONObject=JSONObject(), version: Int=1): JSONObject = JSONObject(api.request(JSONObject().put("version",version).put("id","test").put("method",method).put("args",args).toString()))
    @Test fun realPinnedCertificateStillRequiresConsentAndMalformedCommandsAreStructured() {
        assertThrows(SecurityException::class.java) { request("getCallState") }
        consent()
        val snapshot=request("getCallState")
        assertTrue(snapshot.getBoolean("ok")); assertEquals(0,snapshot.getJSONObject("result").getJSONArray("calls").length())
        assertEquals("INVALID_REQUEST",request("getCallState",version=2).getJSONObject("error").getString("code"))
        assertEquals("INVALID_REQUEST",request("getUnknown").getJSONObject("error").getString("code"))
        val malformed=JSONObject(api.request("not json")); assertFalse(malformed.getBoolean("ok")); assertEquals("INVALID_REQUEST",malformed.getJSONObject("error").getString("code"))
        assertEquals("INVALID_REQUEST",request("getContact").getJSONObject("error").getString("code"))
        val badArgs=JSONObject(api.request("""{"version":1,"id":"bad","method":"getCallState","args":"ignored"}"""))
        assertEquals("INVALID_REQUEST",badArgs.getJSONObject("error").getString("code"))
    }
    @Test fun authenticatedDialUsesTelecomAndRevokedRoleStopsFurtherCommands() {
        consent()
        val role=app.getSystemService(RoleManager::class.java)
        Shadows.shadowOf(role).addHeldRole(RoleManager.ROLE_DIALER)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.CALL_PHONE,Manifest.permission.READ_PHONE_STATE)
        val result=request("placeCall",JSONObject().put("number","+441234"))
        assertTrue(result.toString(),result.getBoolean("ok"))
        val telecom=Shadows.shadowOf(app.getSystemService(TelecomManager::class.java))
        assertEquals("+441234",telecom.onlyOutgoingCall.address.schemeSpecificPart)
        val invalid=request("sendDtmf",JSONObject().put("callId","missing").put("digit","XY"))
        assertEquals("INVALID_REQUEST",invalid.getJSONObject("error").getString("code"))
        Shadows.shadowOf(role).removeHeldRole(RoleManager.ROLE_DIALER)
        assertFalse(request("placeCall",JSONObject().put("number","12345")).getBoolean("ok"))
        assertEquals(1,telecom.allOutgoingCalls.size)
    }
    @Test fun desktopMirrorSettingsAreAuthenticatedAndCannotChangeConsent() {
        consent()
        assertTrue(request("getPhoneSettings").getBoolean("ok"))
        assertEquals(2,request("getCallState").getJSONObject("result").getInt("apiVersion"))
        val invalid=request("setPhoneSettings",JSONObject().put("integration",true))
        assertFalse(invalid.getBoolean("ok"))
        assertEquals("INVALID_REQUEST",invalid.getJSONObject("error").getString("code"))
        assertTrue(request("setPhoneSettings",JSONObject().put("showNumbers",false).put("speedDials",JSONObject().put("2","12345"))).getBoolean("ok"))
        assertFalse(request("saveContact",JSONObject().put("display","Example").put("fields",org.json.JSONArray())).getBoolean("ok"))
        assertFalse(request("clearRecentCalls",JSONObject().put("confirmed",true)).getBoolean("ok"))
        assertFalse(request("deleteRecentCall",JSONObject().put("recentId","../1")).getBoolean("ok"))
        assertFalse(request("setPhoneSettings",JSONObject().put("speedDials",JSONObject().put("1","123"))).getBoolean("ok"))
    }
    @Test fun eventsAreBidirectionalAndConsentRevocationStopsAccess() {
        consent()
        val received=java.util.concurrent.LinkedBlockingQueue<JSONObject>()
        api.registerListener(object : IPhoneEvents.Stub() { override fun onEvent(eventJson: String) { received.offer(JSONObject(eventJson)) } })
        repeat(200) { if(app.events.events.subscriptionCount.value==0) Thread.sleep(5) }
        app.events.emit("CALL_MUTED",JSONObject().put("muted",true))
        val event=received.poll(2,java.util.concurrent.TimeUnit.SECONDS)
        assertNotNull(event); assertEquals("CALL_MUTED",event!!.getString("event"))
        assertTrue(event.getJSONObject("data").getBoolean("muted"))
        runBlocking { app.settings.integration(false) }
        repeat(200) { Shadows.shadowOf(Looper.getMainLooper()).idle(); if(app.preferences.value.integration) Thread.sleep(5) }
        val revoked=received.poll(2,java.util.concurrent.TimeUnit.SECONDS)
        assertNotNull(revoked); assertEquals("INTEGRATION_DISABLED",revoked!!.getString("event"))
        assertThrows(SecurityException::class.java) { request("getCallState") }
    }
}
