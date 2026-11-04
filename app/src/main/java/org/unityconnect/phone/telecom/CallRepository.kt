package org.unityconnect.phone.telecom

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.*
import android.telecom.*
import android.telephony.TelephonyManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.unityconnect.phone.PhoneApplication
import org.unityconnect.phone.core.*
import org.unityconnect.phone.integration.Wire
import java.util.UUID

@Suppress("DEPRECATION")
class CallRepository(private val app: PhoneApplication) {
    private val main = Handler(Looper.getMainLooper())
    private val live = linkedMapOf<String,Call>()
    private val callbacks = mutableMapOf<Call,Call.Callback>()
    private val resolved = mutableMapOf<Call,ContactSummary>()
    private val resolving = mutableMapOf<Call,Job>()
    private val previous = mutableMapOf<String,Int>()
    private var service: PhoneInCallService? = null
    private var endpoints = emptyList<CallEndpoint>()
    private var legacyAudio: CallAudioState? = null
    var audioSelectionVersion = 0L
        private set
    fun bluetoothAddress(): String? = runCatching { legacyAudio?.takeIf { it.route==CallAudioState.ROUTE_BLUETOOTH }?.activeBluetoothDevice?.address }.getOrNull()
    private val mutable = MutableStateFlow(CallSnapshot())
    val state = mutable.asStateFlow()
    val postDialWait = MutableStateFlow<Pair<String,String>?>(null)
    var onChanged: (() -> Unit)? = null
    private fun thread() { check(Looper.myLooper()==Looper.getMainLooper()) { "Telecom commands must run on the main thread" } }
    fun attach(service: PhoneInCallService) { thread(); this.service=service; changed() }
    fun detach(service: PhoneInCallService) {
        thread(); if(this.service !== service) return
        live.values.toList().forEach(::remove)
        audioSelectionVersion++; this.service=null; endpoints=emptyList(); legacyAudio=null; mutable.value=CallSnapshot(); onChanged=null
    }
    fun add(call: Call): String {
        thread(); live.entries.firstOrNull { it.value===call }?.let { return it.key }
        setError(null)
        val id = UUID.randomUUID().toString(); live[id]=call
        val cb = object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) { changed() }
            override fun onDetailsChanged(call: Call, details: Call.Details) { resolve(call); changed() }
            override fun onParentChanged(call: Call, parent: Call?) { changed() }
            override fun onChildrenChanged(call: Call, children: MutableList<Call>) { changed() }
            override fun onConferenceableCallsChanged(call: Call, conferenceableCalls: MutableList<Call>) { changed() }
            override fun onPostDialWait(call: Call, remainingPostDialSequence: String) { postDialWait.value=id to remainingPostDialSequence; app.events.emit("CALL_POST_DIAL_WAIT") }
            override fun onCallDestroyed(call: Call) { remove(call) }
        }
        callbacks[call]=cb; call.registerCallback(cb,main)
        resolve(call)
        changed()
        val direction = call.details.callDirection
        app.events.emit(if(direction==Call.Details.DIRECTION_INCOMING) "CALL_INCOMING" else "CALL_OUTGOING",Wire.call(state.value.calls.first { it.id==id }).put("callId",id))
        return id
    }
    private fun resolve(call: Call) {
        resolving.remove(call)?.cancel()
        if(call.details.handlePresentation != TelecomManager.PRESENTATION_ALLOWED) { resolved.remove(call); return }
        val number = call.details.handle?.schemeSpecificPart.orEmpty()
        resolving[call] = app.scope.launch {
            val contact=app.contacts.resolve(number)
            if(live.containsValue(call)) { if(contact!=null) resolved[call]=contact else resolved.remove(call); changed() }
        }
    }
    fun remove(call: Call) {
        thread(); val id=live.entries.firstOrNull { it.value===call }?.key ?: return
        callbacks.remove(call)?.let(call::unregisterCallback)
        main.removeCallbacksAndMessages(call)
        runCatching { call.stopDtmfTone() }
        resolving.remove(call)?.cancel(); resolved.remove(call); live.remove(id); previous.remove(id)
        if(postDialWait.value?.first==id) postDialWait.value=null
        app.events.emit("CALL_REMOVED",JSONObject().put("callId",id)); changed()
        val cause=call.details.disconnectCause
        if(live.isEmpty() && cause?.code in listOf(DisconnectCause.ERROR,DisconnectCause.RESTRICTED,DisconnectCause.BUSY,DisconnectCause.REJECTED)) {
            setError(cause?.label?.toString()?.takeIf { it.isNotBlank() } ?: cause?.description?.toString()?.takeIf { it.isNotBlank() } ?: "The call could not connect")
        }
    }
    private fun id(call: Call?) = live.entries.firstOrNull { it.value===call }?.key
    fun changed() {
        thread()
        val calls=live.map { (id,call) ->
            val d=call.details; val allowed=d.handlePresentation==TelecomManager.PRESENTATION_ALLOWED
            val contact=resolved[call]
            val account=d.accountHandle
            val choices=d.extras?.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS).orEmpty()
            val info=CallInfo(id,d.state,if(allowed) d.handle?.schemeSpecificPart.orEmpty() else "",
                if(!allowed) (if(d.handlePresentation==TelecomManager.PRESENTATION_RESTRICTED) "Private number" else "Unknown caller")
                else contact?.name?.takeIf { it.isNotBlank() } ?: d.contactDisplayName?.takeIf { it.isNotBlank() } ?: d.callerDisplayName?.takeIf { it.isNotBlank() } ?: d.handle?.schemeSpecificPart ?: "Unknown caller",
                if(allowed) contact?.photo ?: (if(Build.VERSION.SDK_INT>=34) d.contactPhotoUri?.toString() else null) else null,
                account?.let(app.sims::id).orEmpty(),app.sims.label(account),d.connectTimeMillis,d.callCapabilities,
                id(call.parent),call.children.mapNotNull(::id),call.conferenceableCalls.mapNotNull(::id),d.hasProperty(Call.Details.PROPERTY_CONFERENCE),d.callDirection,
                d.disconnectCause?.label?.toString() ?: d.disconnectCause?.description?.toString().orEmpty(),choices.map(app.sims::id))
            if(previous.put(id,d.state)!=d.state) {
                val event=when(d.state) {
                    Call.STATE_RINGING,Call.STATE_SIMULATED_RINGING -> "CALL_RINGING"
                    Call.STATE_DIALING -> "CALL_CONNECTING"
                    Call.STATE_ACTIVE -> "CALL_ACTIVE"
                    Call.STATE_HOLDING -> "CALL_HELD"
                    Call.STATE_DISCONNECTED -> "CALL_DISCONNECTED"
                    else -> "CALL_CONNECTING"
                }
                app.events.emit(event,Wire.call(info).put("callId",id))
            }
            info
        }
        mutable.value=mutable.value.copy(calls=calls,canAddCall=service?.canAddCall()==true)
        onChanged?.invoke()
    }
    fun setError(message: String?) { mutable.value=mutable.value.copy(error=message) }
    fun command(id: String, action: String) {
        thread(); val call=live[id] ?: error("Call no longer exists")
        val info=state.value.calls.firstOrNull { it.id==id } ?: error("Call no longer exists")
        check(CallPolicy.can(info,action)) { "${action.replaceFirstChar { it.uppercase() }} is unavailable for this call" }
        when(action) {
            "answer" -> call.answer(VideoProfile.STATE_AUDIO_ONLY)
            "reject" -> call.reject(false,null)
            "end" -> call.disconnect()
            "hold" -> call.hold()
            "resume" -> call.unhold()
            "merge" -> if(call.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) call.mergeConference() else call.conference(call.conferenceableCalls.first())
            "split" -> call.splitFromConference()
            "swapConference" -> call.swapConference()
        }
    }
    fun swap(id: String) {
        thread(); val info=state.value.calls.firstOrNull { it.id==id } ?: error("Call no longer exists")
        if(CallPolicy.can(info,"swapConference")) command(id,"swapConference")
        else { val held=state.value.calls.firstOrNull { it.state==Call.STATE_HOLDING && it.parent==null } ?: error("No held call"); command(held.id,"resume") }
    }
    fun selectAccount(id: String, account: String) {
        thread(); val call=live[id] ?: error("Call no longer exists")
        check(call.details.state==Call.STATE_SELECT_PHONE_ACCOUNT)
        val info=state.value.calls.first { it.id==id }
        require(info.accountChoices.isEmpty() || account in info.accountChoices)
        call.phoneAccountSelected(app.sims.handle(account),false)
    }
    fun dtmf(id: String, digit: Char?) {
        thread(); val call=live[id] ?: error("Call no longer exists")
        main.removeCallbacksAndMessages(call)
        if(digit==null) call.stopDtmfTone() else {
            check(call.details.state==Call.STATE_ACTIVE); InputRules.digit(digit.toString()); call.playDtmfTone(digit)
            // Bound remote/broken-touch tones even if a client dies without key-up.
            main.postAtTime({ call.stopDtmfTone() },call,SystemClock.uptimeMillis()+5000)
        }
    }
    fun continuePostDial(id: String, proceed: Boolean) { thread(); val call=live[id] ?: error("Call no longer exists"); check(postDialWait.value?.first==id) { "No pending post-dial sequence" }; call.postDialContinue(proceed); postDialWait.value=null; app.events.emit("CALL_POST_DIAL_WAIT") }
    fun mute(value: Boolean) { thread(); val s=service ?: error("No call service"); check(live.isNotEmpty()); s.setMuted(value) }
    fun legacyAudio(value: CallAudioState) {
        val previousBluetooth=bluetoothAddress()
        legacyAudio=value
        if(Build.VERSION.SDK_INT>=34 && previousBluetooth!=bluetoothAddress()) app.events.emit("CALL_AUDIO_CHANGED")
        if(Build.VERSION.SDK_INT<34) {
            muted(value.isMuted)
            val routes=listOf(CallAudioState.ROUTE_EARPIECE to "Earpiece",CallAudioState.ROUTE_SPEAKER to "Speaker",CallAudioState.ROUTE_WIRED_HEADSET to "Wired headset",CallAudioState.ROUTE_BLUETOOTH to "Bluetooth")
                .filter { value.supportedRouteMask and it.first!=0 }.map { AudioEndpoint("legacy:${it.first}",it.second,it.first) }
            mutable.value=mutable.value.copy(muted=value.isMuted,endpoints=routes,endpoint="legacy:${value.route}")
            app.events.emit("CALL_AVAILABLE_ENDPOINTS_CHANGED")
            app.events.emit("CALL_AUDIO_ENDPOINT_CHANGED")
            app.events.emit("CALL_AUDIO_CHANGED"); onChanged?.invoke()
        }
    }
    @androidx.annotation.RequiresApi(34)
    fun endpoints(value: List<CallEndpoint>) { endpoints=value; mutable.value=mutable.value.copy(endpoints=value.map { AudioEndpoint(it.identifier.toString(),it.endpointName.toString(),it.endpointType) }); app.events.emit("CALL_AVAILABLE_ENDPOINTS_CHANGED"); app.events.emit("CALL_AUDIO_CHANGED") }
    @androidx.annotation.RequiresApi(34)
    fun endpoint(value: CallEndpoint) { mutable.value=mutable.value.copy(endpoint=value.identifier.toString(),error=null); app.events.emit("CALL_AUDIO_ENDPOINT_CHANGED"); app.events.emit("CALL_AUDIO_CHANGED") }
    fun muted(value: Boolean) { if(mutable.value.muted!=value) { mutable.value=mutable.value.copy(muted=value); app.events.emit("CALL_MUTE_STATE_CHANGED",JSONObject().put("muted",value)); app.events.emit("CALL_MUTED",JSONObject().put("muted",value)) } }
    fun audio(id: String) {
        thread(); val s=service ?: error("No call service")
        if(Build.VERSION.SDK_INT>=34) {
            val endpoint=endpoints.firstOrNull { it.identifier.toString()==id } ?: error("Audio device is no longer available")
            val choice=++audioSelectionVersion
            s.requestCallEndpointChange(endpoint,app.mainExecutor,object : OutcomeReceiver<Void,CallEndpointException> {
                override fun onResult(result: Void?) { if(choice!=audioSelectionVersion || service!==s) return; setError(null); app.events.emit("CALL_AUDIO_CHANGED") }
                override fun onError(error: CallEndpointException) { if(choice!=audioSelectionVersion || service!==s) return; setError(error.message ?: "Audio switch failed"); app.events.emit("CALL_AUDIO_CHANGED",JSONObject().put("error",error.message ?: "Audio switch failed")) }
            })
        } else { require(state.value.endpoints.any { it.id==id }); audioSelectionVersion++; s.setAudioRoute(id.removePrefix("legacy:").toInt()) }
        app.events.emit("CALL_AUDIO_SELECTION_REQUESTED")
    }
    /** Address-based bridge for Unity's already-paired HFP computer. Uses only Telecom's eligible devices. */
    fun bluetooth(address: String) {
        thread(); require(address.matches(Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}"))) { "Invalid Bluetooth address" }
        check(app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==android.content.pm.PackageManager.PERMISSION_GRANTED) { "Allow Nearby devices permission in Unity Phone" }
        val device=legacyAudio?.supportedBluetoothDevices?.singleOrNull { it.address.equals(address,true) }
            ?: error("The paired computer is not an available Bluetooth call audio device")
        val s=service ?: error("No call service")
        audioSelectionVersion++; s.requestBluetoothAudio(device); app.events.emit("CALL_AUDIO_SELECTION_REQUESTED")
    }
    fun place(raw: String, accountId: String = "", remote: Boolean = false) {
        thread(); val number=InputRules.number(raw,remote)
        check(app.isDialer()) { "Choose Unity Phone as the default Phone app" }
        check(app.checkSelfPermission(Manifest.permission.CALL_PHONE)==android.content.pm.PackageManager.PERMISSION_GRANTED) { "Allow Phone permission" }
        if(remote) check(!app.getSystemService(TelephonyManager::class.java).isEmergencyNumber(number)) { "Use the phone directly for emergency calls" }
        val extras=Bundle()
        val emergency=runCatching { app.getSystemService(TelephonyManager::class.java).isEmergencyNumber(number) }.getOrDefault(false)
        if(accountId.isNotBlank() && !emergency) {
            val handle=if(remote) app.sims.handle(accountId) else app.sims.handles().firstOrNull { app.sims.id(it)==accountId }
            if(handle!=null) extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE,handle)
        }
        // Telecom routes emergency calls to the preinstalled system dialer.
        app.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel",number,null),extras)
    }
    fun requireRemoteControlAllowed() {
        thread()
        val manager=app.getSystemService(TelephonyManager::class.java)
        check(live.values.none { call ->
            call.details.hasProperty(Call.Details.PROPERTY_NETWORK_IDENTIFIED_EMERGENCY_CALL) || call.details.hasProperty(Call.Details.PROPERTY_EMERGENCY_CALLBACK_MODE) ||
                call.details.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() }?.let { manager.isEmergencyNumber(it) }==true
        }) { "Use the phone directly for emergency calls" }
    }
}
