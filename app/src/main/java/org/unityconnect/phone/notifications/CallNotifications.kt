package org.unityconnect.phone.notifications

import android.Manifest
import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import android.telecom.Call
import org.unityconnect.phone.R
import org.unityconnect.phone.core.*
import org.unityconnect.phone.phone
import org.unityconnect.phone.ui.CallActivity
import org.unityconnect.phone.ui.MainActivity

class CallNotifications(private val context: Context) {
    private val manager=context.getSystemService(NotificationManager::class.java)
    private val ids=mutableSetOf<Int>()
    private val identities=mutableMapOf<String,Int>()
    private var nextId=2000
    init {
        manager.createNotificationChannels(listOf(
            NotificationChannel("incoming","Incoming calls",NotificationManager.IMPORTANCE_HIGH).apply { description="Answer or decline cellular calls"; setSound(null,null); enableVibration(false); lockscreenVisibility=Notification.VISIBILITY_PRIVATE },
            NotificationChannel("active","Ongoing calls",NotificationManager.IMPORTANCE_LOW).apply { setSound(null,null) },
            NotificationChannel("missed","Missed calls",NotificationManager.IMPORTANCE_DEFAULT)))
    }
    fun canPresentIncoming() = manager.areNotificationsEnabled() && manager.getNotificationChannel("incoming").importance!=NotificationManager.IMPORTANCE_NONE &&
        (Build.VERSION.SDK_INT<34 || manager.canUseFullScreenIntent())
    fun clearStaleCalls() { manager.activeNotifications.filter { it.notification.channelId in listOf("incoming","active") }.forEach { manager.cancel(it.id) } }
    private fun action(call: CallInfo, action: String): PendingIntent = PendingIntent.getBroadcast(context,0,
        Intent(context,CallActionReceiver::class.java).setAction(action).setData("unity-phone://call/${call.id}/$action".toUri())
            .putExtra("callId",call.id),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun update(snapshot: CallSnapshot) {
        val current=mutableSetOf<Int>()
        snapshot.calls.filter { it.parent==null && it.state!=Call.STATE_DISCONNECTED }.forEach { call ->
            val id=identities.getOrPut(call.id) { nextId++ }; current+=id
            val ringing=CallPolicyBridge.ringing(call.state)
            val intent=Intent(context,CallActivity::class.java).setData("unity-phone://call/${call.id}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val content=PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val person=Person.Builder().setName(call.name.ifBlank { "Unknown caller" }).setImportant(true).build()
            val style=if(ringing) Notification.CallStyle.forIncomingCall(person,action(call,"reject"),action(call,"answer")) else Notification.CallStyle.forOngoingCall(person,action(call,"end"))
            val builder=Notification.Builder(context,if(ringing) "incoming" else "active").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(call.name).setContentText(listOf(call.simLabel,org.unityconnect.phone.telecom.CallPolicy.stateName(call.state)).filter { it.isNotBlank() }.joinToString(" · "))
                .setStyle(style).setContentIntent(content).setCategory(Notification.CATEGORY_CALL).setOngoing(true).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
            // CallStyle requires an FSI when it is not posted by a foreground service.
            // Only incoming calls request high priority; the ongoing channel remains quiet.
            builder.setFullScreenIntent(content,ringing)
            if(call.connectedAt>0 && call.state==Call.STATE_ACTIVE) builder.setWhen(call.connectedAt).setUsesChronometer(true)
            runCatching { manager.notify(id,builder.build()) }.onFailure { context.phone.calls.setError("Enable call notifications in Settings") }
        }
        (ids-current).forEach(manager::cancel); ids.clear(); ids.addAll(current)
        identities.entries.removeAll { it.value !in current }
    }
    fun cancel() { ids.forEach(manager::cancel); ids.clear() }
    companion object { fun settings(context: Context, channel: String) = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID,channel) }
}
private object CallPolicyBridge { fun ringing(state: Int) = state==Call.STATE_RINGING || state==Call.STATE_SIMULATED_RINGING }

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id=intent.getStringExtra("callId") ?: return
        runCatching { context.phone.calls.command(id,intent.action.orEmpty()) }.onFailure { context.phone.calls.setError(it.message) }
    }
}

/** Telecom is the sole producer, avoiding duplicate service-generated missed alerts. */
class MissedCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if(intent.action!="android.telecom.action.SHOW_MISSED_CALLS_NOTIFICATION") return
        CallNotifications(context)
        val count=intent.getIntExtra(android.telecom.TelecomManager.EXTRA_NOTIFICATION_COUNT,1)
        val number=intent.getStringExtra(android.telecom.TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER).orEmpty()
        val manager=context.getSystemService(NotificationManager::class.java)
        if(count==0) { manager.cancel(900); return }
        val open=PendingIntent.getActivity(context,900,Intent(context,MainActivity::class.java).putExtra("recents",true),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val dial=PendingIntent.getActivity(context,901,Intent(context,MainActivity::class.java).setAction(Intent.ACTION_DIAL).setData(Uri.fromParts("tel",number,null)),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=Notification.Builder(context,"missed").setSmallIcon(R.drawable.ic_notification).setContentTitle(if(count>1) "$count missed calls" else "Missed call")
            .setContentText(number.ifBlank { "Unknown caller" }).setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
        if(number.isNotBlank()) notification.addAction(Notification.Action.Builder(null,"Call back",dial).build())
        runCatching { manager.notify(900,notification.build()) }
    }
}
