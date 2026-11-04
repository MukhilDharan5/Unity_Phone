package org.unityconnect.phone.telecom

import android.content.Intent
import android.telecom.*
import androidx.core.net.toUri
import org.unityconnect.phone.phone
import org.unityconnect.phone.notifications.CallNotifications
import org.unityconnect.phone.ui.CallActivity

class PhoneInCallService : InCallService() {
    private lateinit var notifications: CallNotifications
    override fun onCreate() {
        super.onCreate(); notifications=CallNotifications(this); notifications.clearStaleCalls()
        phone.calls.attach(this); phone.calls.onChanged={ notifications.update(phone.calls.state.value) }
    }
    override fun onCallAdded(call: Call) {
        super.onCallAdded(call); val id=phone.calls.add(call)
        if(call.details.callDirection==Call.Details.DIRECTION_OUTGOING) showCall(callId=id)
        else if(!notifications.canPresentIncoming()) showCall(callId=id)
    }
    override fun onCallRemoved(call: Call) { phone.calls.remove(call); super.onCallRemoved(call) }
    override fun onBringToForeground(showDialpad: Boolean) { showCall(showDialpad) }
    private fun showCall(keypad: Boolean = false, callId: String? = null) {
        val intent=Intent(this,CallActivity::class.java).putExtra("keypad",keypad).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if(callId!=null) intent.data="unity-phone://call/$callId".toUri()
        runCatching { startActivity(intent) }
            .onFailure { notifications.update(phone.calls.state.value) }
    }
    override fun onCanAddCallChanged(canAddCall: Boolean) { phone.calls.changed() }
    @Deprecated("Legacy routing for Android 12/13")
    override fun onCallAudioStateChanged(audioState: CallAudioState) { phone.calls.legacyAudio(audioState) }
    override fun onAvailableCallEndpointsChanged(availableEndpoints: MutableList<CallEndpoint>) { if(android.os.Build.VERSION.SDK_INT>=34) phone.calls.endpoints(availableEndpoints) }
    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) { if(android.os.Build.VERSION.SDK_INT>=34) phone.calls.endpoint(callEndpoint) }
    override fun onMuteStateChanged(isMuted: Boolean) { phone.calls.muted(isMuted) }
    override fun onBind(intent: Intent): android.os.IBinder? {
        val binder=super.onBind(intent)
        phone.calls.attach(this); phone.calls.onChanged={ notifications.update(phone.calls.state.value) }
        return binder
    }
    override fun onUnbind(intent: Intent): Boolean {
        phone.calls.detach(this); notifications.cancel()
        return super.onUnbind(intent)
    }
    override fun onRebind(intent: Intent) {
        super.onRebind(intent)
        phone.calls.attach(this); phone.calls.onChanged={ notifications.update(phone.calls.state.value) }
    }
    override fun onDestroy() { phone.calls.detach(this); notifications.cancel(); super.onDestroy() }
}
