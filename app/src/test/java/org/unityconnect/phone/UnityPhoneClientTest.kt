package org.unityconnect.phone

import android.app.Application
import android.content.*
import android.content.pm.*
import android.os.Looper
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.unityconnect.phone.integration.CompanionTrust
import org.unityconnect.phone.ipc.*
import java.security.cert.CertificateFactory
import java.util.concurrent.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class UnityPhoneClientTest {
    private class Remote : IUnityPhone.Stub() {
        val entered=CountDownLatch(1)
        val release=CountDownLatch(1)
        val removed=CountDownLatch(1)
        var blocked=false
        var registrations=0
        override fun registerListener(listener: IPhoneEvents) { registrations++ }
        override fun unregisterListener(listener: IPhoneEvents) { registrations--; removed.countDown() }
        override fun request(requestJson: String): String {
            entered.countDown()
            if(blocked) check(release.await(5,TimeUnit.SECONDS))
            val request=JSONObject(requestJson)
            return JSONObject().put("version",1).put("id",request.getString("id")).put("ok",true).put("result",JSONObject()).toString()
        }
    }
    private class Binding(context: Context, private val remote: Remote) : ContextWrapper(context) {
        var binds=0; var unbinds=0
        override fun bindService(intent: Intent, connection: ServiceConnection, flags: Int): Boolean {
            assertEquals(ComponentName(UnityPhoneClient.PACKAGE,UnityPhoneClient.SERVICE),intent.component)
            binds++; connection.onServiceConnected(intent.component!!,remote); return true
        }
        override fun unbindService(connection: ServiceConnection) { unbinds++ }
    }
    private fun fixture(remote: Remote, pin: String=CompanionTrust.pins.getValue("org.unityconnect.companion.preview.next")): Pair<UnityPhoneClient,Binding> {
        val app=RuntimeEnvironment.getApplication()
        val certificate=javaClass.getResourceAsStream("/companion-preview-next.cer")!!.use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val signing=Shadow.newInstanceOf(SigningInfo::class.java)
        Shadows.shadowOf(signing).setSignatures(arrayOf(Signature(certificate.encoded)))
        Shadows.shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName=UnityPhoneClient.PACKAGE; signingInfo=signing
            applicationInfo=ApplicationInfo().apply { packageName=UnityPhoneClient.PACKAGE }
        })
        val context=Binding(app,remote)
        return UnityPhoneClient(context,pin,connected={},disconnected={},event={}) to context
    }
    @Test fun closeUnregistersWithoutWaitingForAnInflightRequestOnTheUiThread() {
        val remote=Remote().apply { blocked=true }
        val (client,context)=fixture(remote)
        client.connect(); Shadows.shadowOf(Looper.getMainLooper()).idle()
        val request=CompletableFuture.supplyAsync { client.request("getCallState") }
        assertTrue(remote.entered.await(5,TimeUnit.SECONDS))
        assertEquals(1,remote.registrations)
        client.close(); client.close()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1,context.unbinds)
        remote.release.countDown(); request.get(5,TimeUnit.SECONDS)
        assertTrue(remote.removed.await(5,TimeUnit.SECONDS)); assertEquals(0,remote.registrations)
        client.connect(); Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1,context.binds)
    }
    @Test fun synchronousUiRequestsAndUntrustedServersAreRejected() {
        val remote=Remote(); val (client,context)=fixture(remote,"0".repeat(64))
        client.connect(); Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(client.isConnected); assertEquals(0,context.binds)
        assertThrows(IllegalStateException::class.java) { client.request("getCallState") }
        client.close()
    }
}
