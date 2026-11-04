package org.unityconnect.phone.integration

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

class EventHub {
    private val sequence = AtomicLong()
    val events = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    fun emit(type: String, data: JSONObject = JSONObject()) {
        events.tryEmit(JSONObject().put("version", 1).put("sequence", sequence.incrementAndGet())
            .put("event", type).put("timestamp", System.currentTimeMillis()).put("data", data).toString())
    }
}
