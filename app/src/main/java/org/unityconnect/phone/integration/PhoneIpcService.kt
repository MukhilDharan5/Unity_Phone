package org.unityconnect.phone.integration

import android.app.Service
import android.content.Intent
import android.os.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.json.JSONArray
import org.unityconnect.phone.core.*
import org.unityconnect.phone.ipc.*
import org.unityconnect.phone.phone

class PhoneIpcService : Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val verifier by lazy { CallerVerifier(this) }
    private var watchers: Job?=null
    private val deliveryLock=Any()
    private val listeners=object : RemoteCallbackList<IPhoneEvents>() {
        override fun onCallbackDied(callback: IPhoneEvents?, cookie: Any?) { scope.launch { synchronized(deliveryLock) {
            phone.integrationClients.value=registeredCallbackCount
            if(registeredCallbackCount==0) { watchers?.cancel(); watchers=null }
        } } }
    }
    private fun authorize(uid: Int = Binder.getCallingUid()) {
        verifier.verify(uid)
        val settings=if(phone.preferences.value.loaded) phone.preferences.value else try {
            runBlocking { withTimeout(2000) { phone.preferences.first { it.loaded } } }
        } catch(e: TimeoutCancellationException) { throw SecurityException("Unity Phone settings are loading; reconnect shortly") }
        if(!settings.integration) throw SecurityException("Enable Unity integration in Unity Phone settings first")
    }
    private fun watch() {
        synchronized(deliveryLock) {
        if(listeners.registeredCallbackCount==0) return
        if(watchers?.isActive==true) return
        watchers=scope.launch {
            launch { runCatching { phone.contacts.changes.collect {} } }
            launch { runCatching { phone.history.changes.collect {} } }
        }
        }
    }
    private val binder=object : IUnityPhone.Stub() {
        override fun request(requestJson: String): String {
            authorize()
            var requestId: Any=JSONObject.NULL
            return try {
                InputRules.envelope(requestJson, 240*1024)
                val req=JSONObject(requestJson)
                require(req.getInt("version")==Wire.VERSION) { "Unsupported protocol version" }
                requestId=req.optString("id","").take(128)
                val method=req.getString("method")
                require(!req.has("args") || req.opt("args") is JSONObject) { "args must be a JSON object" }
                val args=req.optJSONObject("args") ?: JSONObject()
                val result=runBlocking { withTimeout(5000) { execute(method,args) } }
                val response=JSONObject().put("version",1).put("id",requestId).put("ok",true).put("result",result ?: JSONObject.NULL).toString()
                check(response.toByteArray().size<=240*1024) { "Response too large; request a smaller page" }
                response
            } catch(e: Exception) {
                JSONObject().put("version",1).put("id",requestId).put("ok",false).put("error",JSONObject()
                    .put("code",when(e) { is SecurityException -> "PERMISSION_DENIED"; is IllegalArgumentException, is org.json.JSONException -> "INVALID_REQUEST"; is TimeoutCancellationException -> "TIMEOUT"; else -> "UNAVAILABLE" })
                    .put("message",e.message?.take(512) ?: "Request failed")).toString()
            }
        }
        override fun registerListener(listener: IPhoneEvents) {
            val uid=Binder.getCallingUid(); authorize(uid)
            synchronized(deliveryLock) {
                check(listeners.registeredCallbackCount<8) { "Too many IPC listeners" }
                listeners.register(listener,uid); phone.integrationClients.value=listeners.registeredCallbackCount
            }
            scope.launch { watch() }
        }
        override fun unregisterListener(listener: IPhoneEvents) { authorize(); synchronized(deliveryLock) {
            listeners.unregister(listener); phone.integrationClients.value=listeners.registeredCallbackCount
            if(listeners.registeredCallbackCount==0) { watchers?.cancel(); watchers=null }
        } }
    }
    override fun onCreate() {
        super.onCreate()
        scope.launch {
            phone.events.events.collect { event ->
                synchronized(deliveryLock) {
                    val count=listeners.beginBroadcast()
                    try { for(i in 0 until count) runCatching { authorize(listeners.getBroadcastCookie(i) as Int); listeners.getBroadcastItem(i).onEvent(event) } }
                    finally { listeners.finishBroadcast() }
                }
            }
        }
        scope.launch {
            var previous: PhoneSettings?=null
            phone.preferences.collect { settings ->
                if(previous!=null && settings.loaded && settings.integration && previous!=settings) phone.events.emit("PHONE_SETTINGS_CHANGED")
                previous=settings
                if(!settings.integration) synchronized(deliveryLock) {
                val revoked=mutableListOf<IPhoneEvents>()
                val count=listeners.beginBroadcast()
                try { for(i in 0 until count) {
                    val listener=listeners.getBroadcastItem(i); revoked+=listener
                    runCatching { verifier.verify(listeners.getBroadcastCookie(i) as Int); listener.onEvent(JSONObject().put("version",1).put("event","INTEGRATION_DISABLED").put("data",JSONObject()).toString()) }
                } } finally { listeners.finishBroadcast() }
                revoked.forEach { listeners.unregister(it) }; phone.integrationClients.value=0; watchers?.cancel(); watchers=null
            } }
        }
    }
    private suspend fun execute(method: String, a: JSONObject): Any? {
        if(method in RemotePhoneApi.methods) {
            check(phone.preferences.value.integration) { "Unity integration was disabled" }
            return RemotePhoneApi(this).execute(method,a)
        }
        val offset=a.optInt("offset",0); val limit=a.optInt("limit",50)
        return when(method) {
            "getContacts", "searchContacts", "getFavoriteContacts" -> Wire.page(phone.contacts.list(if(method=="searchContacts") a.getString("query") else "",method=="getFavoriteContacts",offset,limit),Wire::contact)
            "getContact" -> phone.contacts.detail(a.getString("contactId").toLong())?.let(Wire::detail)
            "getRecentCalls" -> Wire.page(phone.history.list(a.optBoolean("missed",false),offset,limit),Wire::recent)
            else -> withContext(Dispatchers.Main.immediate) {
                authorizeCommandRole(method)
                val calls=phone.calls
                when(method) {
                    "getCallState" -> Wire.snapshot(calls.state.value).put("audioSelectionVersion",calls.audioSelectionVersion).put("bluetoothAddress",calls.bluetoothAddress()).put("postDialWait",calls.postDialWait.value?.let { JSONObject().put("callId",it.first).put("digits",it.second) })
                    "getActiveCalls" -> JSONArray(calls.state.value.calls.filter { it.state!=android.telecom.Call.STATE_DISCONNECTED }.map(Wire::call))
                    "getAvailableAudioEndpoints" -> JSONArray(calls.state.value.endpoints.map(Wire::endpoint))
                    "getCurrentAudioEndpoint" -> calls.state.value.endpoints.firstOrNull { it.id==calls.state.value.endpoint }?.let(Wire::endpoint)
                    "getSimAccounts" -> JSONArray(phone.sims.accounts().map { JSONObject().put("id",it.id).put("label",it.label).put("enabled",it.enabled) })
                    "answerCall", "rejectCall", "endCall", "holdCall", "resumeCall", "mergeCall", "splitCall" -> {
                        val action=mapOf("answerCall" to "answer","rejectCall" to "reject","endCall" to "end","holdCall" to "hold","resumeCall" to "resume","mergeCall" to "merge","splitCall" to "split").getValue(method)
                        calls.command(a.getString("callId"),action); JSONObject().put("submitted",true)
                    }
                    "swapCalls" -> { calls.swap(a.getString("callId")); JSONObject().put("submitted",true) }
                    "setMuted" -> { calls.mute(a.getBoolean("enabled")); JSONObject().put("submitted",true) }
                    "setAudioEndpoint" -> { calls.audio(a.getString("endpointId")); JSONObject().put("submitted",true).put("selectionVersion",calls.audioSelectionVersion) }
                    "setPairedBluetoothDevice" -> { calls.bluetooth(a.getString("address")); JSONObject().put("submitted",true).put("selectionVersion",calls.audioSelectionVersion) }
                    "sendDtmf" -> { calls.dtmf(a.getString("callId"),InputRules.digit(a.getString("digit"))); JSONObject().put("submitted",true) }
                    "stopDtmf" -> { calls.dtmf(a.getString("callId"),null); JSONObject().put("submitted",true) }
                    "selectCallAccount" -> { calls.selectAccount(a.getString("callId"),a.getString("simId")); JSONObject().put("submitted",true) }
                    "continuePostDial" -> { calls.continuePostDial(a.getString("callId"),a.getBoolean("proceed")); JSONObject().put("submitted",true) }
                    "placeCall" -> { calls.place(a.getString("number"),a.optString("simId",phone.preferences.value.defaultSim),true); JSONObject().put("submitted",true) }
                    else -> throw IllegalArgumentException("Unknown method: $method")
                }
            }
        }
    }
    private fun authorizeCommandRole(method: String) {
        if(!method.startsWith("get")) { check(isDialer()) { "Unity Phone is not the default Phone app" }; phone.calls.requireRemoteControlAllowed() }
        // Identity has already been checked on the Binder thread before dispatching.
        check(phone.preferences.value.integration) { "Unity integration was disabled" }
    }
    override fun onBind(intent: Intent): IBinder? = if(intent.component?.packageName==packageName) binder else null
    override fun onDestroy() { scope.cancel(); listeners.kill(); phone.integrationClients.value=0; super.onDestroy() }
}
