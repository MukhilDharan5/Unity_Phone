package org.unityconnect.phone

import android.Manifest
import android.app.NotificationManager
import android.app.role.RoleManager
import android.net.Uri
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.TelecomManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import org.unityconnect.phone.telecom.PhoneInCallService
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[33],application=PhoneApplication::class)
@LooperMode(LooperMode.Mode.PAUSED)
class TelecomLifecycleTest {
    private fun fixture(state: Int, number: String="15550123", presentation: Int=TelecomManager.PRESENTATION_ALLOWED): Call {
        val ctor=Call::class.java.declaredConstructors.first()
        ctor.isAccessible=true
        val args=Array<Any?>(ctor.parameterCount) { index -> when(ctor.parameterTypes[index]) { Integer.TYPE->33; java.lang.Boolean.TYPE->false; String::class.java->"fixture"; else->null } }
        val call=ctor.newInstance(*args) as Call
        val details=Shadow.newInstanceOf(Call.Details::class.java)
        ReflectionHelpers.setField(details,"mState",state)
        ReflectionHelpers.setField(details,"mHandle",Uri.fromParts("tel",number,null))
        ReflectionHelpers.setField(details,"mHandlePresentation",presentation)
        ReflectionHelpers.setField(details,"mCallerDisplayName","Test caller")
        ReflectionHelpers.setField(details,"mCallDirection",Call.Details.DIRECTION_INCOMING)
        ReflectionHelpers.setField(details,"mCallCapabilities",Call.Details.CAPABILITY_HOLD or Call.Details.CAPABILITY_MUTE)
        ReflectionHelpers.setField(call,"mDetails",details)
        ReflectionHelpers.setField(call,"mState",state)
        ReflectionHelpers.setField(call,"mCallbackRecords",java.util.concurrent.CopyOnWriteArrayList<Any>())
        ReflectionHelpers.setField(call,"mChildrenIds",arrayListOf<String>())
        ReflectionHelpers.setField(call,"mChildren",arrayListOf<Call>())
        ReflectionHelpers.setField(call,"mUnmodifiableChildren",emptyList<Call>())
        ReflectionHelpers.setField(call,"mChildrenCached",true)
        ReflectionHelpers.setField(call,"mConferenceableCalls",arrayListOf<Call>())
        ReflectionHelpers.setField(call,"mUnmodifiableConferenceableCalls",emptyList<Call>())
        return call
    }
    @Test fun multipleCallsHaveDistinctIdentityAndNotificationsAreRemoved() {
        val controller=Robolectric.buildService(PhoneInCallService::class.java).create()
        val service=controller.get(); val app=service.phone
        val first=fixture(Call.STATE_ACTIVE); val waiting=fixture(Call.STATE_RINGING,"15550456")
        service.onCallAdded(first); service.onCallAdded(waiting)
        assertEquals(2,app.calls.state.value.calls.size)
        assertEquals(2,app.calls.state.value.calls.map { it.id }.distinct().size)
        val manager=Shadows.shadowOf(service.getSystemService(NotificationManager::class.java))
        assertEquals(2,manager.allNotifications.size)
        // Android rejects non-FGS CallStyle alerts without an FSI, including ongoing calls.
        assertTrue(manager.allNotifications.all { it.fullScreenIntent!=null })
        service.onCallRemoved(waiting)
        assertEquals(1,app.calls.state.value.calls.size)
        assertEquals(1,manager.allNotifications.size)
        controller.destroy()
        assertTrue(app.calls.state.value.calls.isEmpty()); assertEquals(0,manager.allNotifications.size)
    }
    @Test fun privateCallDoesNotExposeItsNumberOrContactName() {
        val controller=Robolectric.buildService(PhoneInCallService::class.java).create()
        val service=controller.get(); service.onCallAdded(fixture(Call.STATE_RINGING,presentation=TelecomManager.PRESENTATION_RESTRICTED))
        val info=service.phone.calls.state.value.calls.single()
        assertEquals("",info.number); assertEquals("Private number",info.name); assertNull(info.photo)
        controller.destroy()
    }
    @Test fun unbindingClearsCallsAndNotificationsBeforeServiceDestruction() {
        val controller=Robolectric.buildService(PhoneInCallService::class.java).create()
        val service=controller.get()
        service.onCallAdded(fixture(Call.STATE_RINGING))
        val manager=Shadows.shadowOf(service.getSystemService(NotificationManager::class.java))
        assertEquals(1,manager.allNotifications.size)
        service.onUnbind(android.content.Intent(android.telecom.InCallService.SERVICE_INTERFACE))
        assertTrue(service.phone.calls.state.value.calls.isEmpty())
        assertTrue(service.phone.calls.state.value.endpoints.isEmpty())
        assertEquals(0,manager.allNotifications.size)
        // Android can bind the same service instance for a later call.
        service.onBind(android.content.Intent(android.telecom.InCallService.SERVICE_INTERFACE))
        service.onCallAdded(fixture(Call.STATE_RINGING,"15550999"))
        assertEquals(1,service.phone.calls.state.value.calls.size)
        assertEquals(1,manager.allNotifications.size)
        controller.destroy()
    }
    @Test fun legacyEndpointsReflectTelecomAndRejectUnavailableDevices() {
        val controller=Robolectric.buildService(PhoneInCallService::class.java).create()
        val service=controller.get(); service.onCallAdded(fixture(Call.STATE_ACTIVE))
        val routes=CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER
        Shadows.shadowOf(service).setSupportedRouteMask(routes)
        service.onCallAudioStateChanged(CallAudioState(true,CallAudioState.ROUTE_EARPIECE,routes))
        val repo=service.phone.calls
        assertTrue(repo.state.value.muted); assertEquals(2,repo.state.value.endpoints.size)
        val before=repo.audioSelectionVersion
        repo.audio("legacy:8")
        assertEquals(before+1,repo.audioSelectionVersion)
        assertEquals(CallAudioState.ROUTE_SPEAKER,service.callAudioState.route)
        val chosen=repo.audioSelectionVersion
        repeat(3) { service.onCallAudioStateChanged(CallAudioState(false,CallAudioState.ROUTE_EARPIECE,routes)) }
        assertEquals(chosen,repo.audioSelectionVersion)
        assertEquals(CallAudioState.ROUTE_SPEAKER,service.callAudioState.route)
        assertThrows(IllegalArgumentException::class.java) { repo.audio("legacy:2") }
        assertThrows(IllegalStateException::class.java) { repo.command("stale-id","end") }
        controller.destroy()
    }
    @Test fun outgoingCallsRequireCurrentRoleAndPhonePermission() {
        val app=RuntimeEnvironment.getApplication() as PhoneApplication
        val role=app.getSystemService(RoleManager::class.java)
        assertThrows(IllegalStateException::class.java) { app.calls.place("15550123") }
        Shadows.shadowOf(role).addHeldRole(RoleManager.ROLE_DIALER)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.CALL_PHONE)
        app.calls.place("+4415550123")
        val telecom=Shadows.shadowOf(app.getSystemService(TelecomManager::class.java))
        assertEquals("+4415550123",telecom.onlyOutgoingCall.address.schemeSpecificPart)
        Shadows.shadowOf(role).removeHeldRole(RoleManager.ROLE_DIALER)
        assertThrows(IllegalStateException::class.java) { app.calls.place("15550123") }
    }
    @Test @Config(sdk=[34]) fun modernEndpointAndMuteCallbacksUpdateTheSnapshot() {
        val controller=Robolectric.buildService(PhoneInCallService::class.java).create()
        val service=controller.get()
        val id=android.os.ParcelUuid(java.util.UUID.randomUUID())
        val endpoint=android.telecom.CallEndpoint("Bluetooth headset",android.telecom.CallEndpoint.TYPE_BLUETOOTH,id)
        service.onAvailableCallEndpointsChanged(mutableListOf(endpoint))
        service.onCallEndpointChanged(endpoint); service.onMuteStateChanged(true)
        assertEquals(id.toString(),service.phone.calls.state.value.endpoint)
        assertEquals("Bluetooth headset",service.phone.calls.state.value.endpoints.single().name)
        assertTrue(service.phone.calls.state.value.muted)
        assertThrows(IllegalStateException::class.java) { service.phone.calls.audio("stale-endpoint") }
        controller.destroy()
    }
}
