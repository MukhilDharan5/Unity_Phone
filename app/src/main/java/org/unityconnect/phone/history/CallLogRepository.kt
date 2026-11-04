package org.unityconnect.phone.history

import android.Manifest
import android.content.*
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CallLog.Calls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn
import org.unityconnect.phone.core.*
import org.unityconnect.phone.integration.EventHub

class CallLogRepository(private val context: Context, private val events: EventHub) {
    val changes = callbackFlow {
        val handler = Handler(Looper.getMainLooper())
        val task = Runnable { trySend(Unit); events.emit("CALL_LOG_UPDATED") }
        val observer = object : ContentObserver(handler) { override fun onChange(selfChange: Boolean) { handler.removeCallbacks(task); handler.postDelayed(task, 300) } }
        context.contentResolver.registerContentObserver(Calls.CONTENT_URI,true,observer); trySend(Unit)
        awaitClose { handler.removeCallbacks(task); context.contentResolver.unregisterContentObserver(observer) }
    }.shareIn((context.applicationContext as? org.unityconnect.phone.PhoneApplication)?.scope ?: CoroutineScope(SupervisorJob()+Dispatchers.IO),SharingStarted.WhileSubscribed(1000),replay=1)
    suspend fun list(missed: Boolean = false, offset: Int = 0, limit: Int = 100): Page<RecentCall> = withContext(Dispatchers.IO) {
        check(context.granted(Manifest.permission.READ_CALL_LOG)) { "Choose Unity Phone as your Phone app and allow call history access" }
        InputRules.page(offset,limit)
        val items = arrayListOf<RecentCall>(); var more = false
        context.contentResolver.query(Calls.CONTENT_URI, arrayOf(Calls._ID,Calls.NUMBER,Calls.CACHED_NAME,Calls.DATE,Calls.DURATION,Calls.TYPE,Calls.PHONE_ACCOUNT_ID,Calls.PHONE_ACCOUNT_COMPONENT_NAME,Calls.NUMBER_PRESENTATION),
            if(missed) "${Calls.TYPE}=?" else null,if(missed) arrayOf(Calls.MISSED_TYPE.toString()) else null,"${Calls.DATE} DESC, ${Calls._ID} DESC")?.use { c ->
            if(c.moveToPosition(offset)) do {
                if(items.size==limit) { more=true; break }
                val presentation=c.getInt(8)
                val allowed=presentation==android.telecom.TelecomManager.PRESENTATION_ALLOWED
                items += RecentCall(c.getLong(0),if(allowed) c.getString(1).orEmpty() else "",if(allowed) c.getString(2).orEmpty() else "",c.getLong(3),c.getLong(4),c.getInt(5),c.getString(6).orEmpty(),c.getString(7).orEmpty(),presentation)
            } while(c.moveToNext())
        }
        Page(items,if(more) offset+items.size else null)
    }
    suspend fun delete(id: Long?) = withContext(Dispatchers.IO) {
        check(context.isDialer() && context.granted(Manifest.permission.WRITE_CALL_LOG)) { "Call history editing requires the default Phone role and permission" }
        context.contentResolver.delete(if(id==null) Calls.CONTENT_URI else ContentUris.withAppendedId(Calls.CONTENT_URI,id),null,null)
        Unit // Observer sends one coalesced invalidation after the provider commits.
    }
}
