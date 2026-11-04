package org.unityconnect.phone.ui

import android.content.Intent
import android.net.Uri
import android.os.*
import android.telecom.Call
import androidx.activity.enableEdgeToEdge
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import org.unityconnect.phone.core.*
import org.unityconnect.phone.phone
import org.unityconnect.phone.telecom.CallPolicy

class CallActivity : ComponentActivity() {
    private var proximity: PowerManager.WakeLock?=null
    private var resumed=false
    private val requestedKeypad=mutableStateOf(false)
    private val requestedCall=mutableStateOf<String?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge(); setShowWhenLocked(true); setTurnScreenOn(true); readIntent(intent)
        val power=getSystemService(PowerManager::class.java)
        if(power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) proximity=power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,"UnityPhone:Proximity").apply { setReferenceCounted(false) }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { phone.calls.state.collect { updateProximity(it) } } }
        setContent {
            val settings by phone.preferences.collectAsStateWithLifecycle()
            val snapshot by phone.calls.state.collectAsStateWithLifecycle()
            PhoneTheme(settings) { CallScreen(snapshot,settings.showNumbers,requestedKeypad.value,requestedCall.value,
                action={ id,action -> perform { phone.calls.command(id,action) } },
                mute={ perform { phone.calls.mute(it) } },audio={ perform { phone.calls.audio(it) } },
                tone={ id,digit -> perform { phone.calls.dtmf(id,digit) } },
                swap={ perform { phone.calls.swap(it) } },
                selectSim={ id,sim -> perform { phone.calls.selectAccount(id,sim) } },
                sims=phone.sims.accounts(),
                add={ startActivity(Intent(this,MainActivity::class.java).setAction(Intent.ACTION_DIAL)) },
                close={ finish() })
            val postDial by phone.calls.postDialWait.collectAsStateWithLifecycle()
            postDial?.let { (id,digits) -> AlertDialog(onDismissRequest={ phone.calls.continuePostDial(id,false) },title={ Text("Send additional tones?") },text={ Text(digits) },confirmButton={ TextButton(onClick={ phone.calls.continuePostDial(id,true) }) { Text("Send") } },dismissButton={ TextButton(onClick={ phone.calls.continuePostDial(id,false) }) { Text("Cancel") } }) }
            }
        }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); readIntent(intent) }
    private fun readIntent(intent: Intent) { requestedKeypad.value=intent.getBooleanExtra("keypad",false); requestedCall.value=intent.data?.lastPathSegment }
    private fun perform(action: ()->Unit) { runCatching(action).onFailure { phone.calls.setError(it.message ?: "Call action failed") } }
    @android.annotation.SuppressLint("Wakelock") // Active earpiece calls only; onPause releases immediately, onDestroy is a fallback.
    private fun updateProximity(snapshot: CallSnapshot) {
        val endpoint=snapshot.endpoints.firstOrNull { it.id==snapshot.endpoint }
        val earpiece=endpoint?.let { it.id=="legacy:1" || (Build.VERSION.SDK_INT>=34 && it.type==android.telecom.CallEndpoint.TYPE_EARPIECE) }==true
        val active=snapshot.calls.any { it.state==Call.STATE_ACTIVE }
        val lock=proximity ?: return
        if(resumed && active && earpiece) { if(!lock.isHeld) runCatching { lock.acquire(24*60*60*1000L) } }
        else if(lock.isHeld) lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
    }
    override fun onResume() { super.onResume(); resumed=true; updateProximity(phone.calls.state.value) }
    override fun onPause() {
        resumed=false; updateProximity(phone.calls.state.value)
        phone.calls.state.value.calls.forEach { call -> runCatching { phone.calls.dtmf(call.id,null) } }
        super.onPause()
    }
    @android.annotation.SuppressLint("Wakelock") // Fallback after the normal onPause release.
    override fun onDestroy() { proximity?.let { if(it.isHeld) it.release() }; super.onDestroy() }
}

@Composable
internal fun CallScreen(snapshot: CallSnapshot, showNumbers: Boolean, startKeypad: Boolean, initialCallId: String?,
    action: (String,String)->Unit, mute: (Boolean)->Unit, audio: (String)->Unit, tone: (String,Char?)->Unit,
    swap: (String)->Unit, selectSim: (String,String)->Unit, sims: List<SimAccount>, add: ()->Unit, close: ()->Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var keypad by rememberSaveable { mutableStateOf(startKeypad) }
    var digits by rememberSaveable { mutableStateOf("") }
    var audioDialog by remember { mutableStateOf(false) }
    LaunchedEffect(initialCallId) { if(initialCallId!=null) selected=initialCallId }
    LaunchedEffect(startKeypad) { if(startKeypad) keypad=true }
    val top=snapshot.calls.filter { it.parent==null }
    val ringing=top.firstOrNull { CallPolicy.can(it,"answer") }
    val activeId=top.firstOrNull { it.state==Call.STATE_ACTIVE }?.id
    LaunchedEffect(ringing?.id) { if(ringing!=null) selected=ringing.id }
    LaunchedEffect(activeId) { if(activeId!=null && ringing==null) selected=activeId }
    val call=ringing ?: top.firstOrNull { it.id==selected } ?: top.firstOrNull { it.state==Call.STATE_ACTIVE } ?: top.firstOrNull()
    LaunchedEffect(call?.id) { digits="" }
    val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycle,call?.id,call?.state) {
        if(call?.state==Call.STATE_ACTIVE) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while(isActive) { now=System.currentTimeMillis(); delay(1000) } }
    }
    DisposableEffect(call?.id) { onDispose { call?.let { tone(it.id,null) } } }
    val endSize=(LocalConfiguration.current.screenWidthDp*.23f).dp.coerceIn(76.dp,96.dp)
    val activity=androidx.activity.compose.LocalActivity.current
    SideEffect { activity?.window?.insetsController?.setSystemBarsAppearance(0,
        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS) }
    MaterialTheme(colorScheme=CallColors) {
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal=20.dp,vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().height(44.dp),horizontalArrangement=Arrangement.End) {
                IconButton(onClick=close) { PhoneIcon(if(call==null) "close" else "down",if(call==null) "Close" else "Minimize") }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val availableHeight=maxHeight
            val avatarSize=(maxWidth*.28f).coerceIn(80.dp,128.dp)
            val keySize=minOf((maxWidth-32.dp)/3,(maxHeight-146.dp)/4).coerceIn(54.dp,112.dp)
            val keyGap=((maxHeight-110.dp-keySize*4)/3).coerceIn(8.dp,24.dp)
            val controlSize=minOf((maxWidth-32.dp)/3,(maxHeight-280.dp)/2).coerceIn(60.dp,104.dp)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min=availableHeight),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.SpaceEvenly) {
                if(call==null) { Spacer(Modifier.height(80.dp)); EmptyState("No active calls",snapshot.error.orEmpty()); return@Column }
                if(top.size>1) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    top.forEach { other -> FilterChip(selected=call.id==other.id,onClick={ selected=other.id },label={ Text(other.name,maxLines=1,overflow=TextOverflow.Ellipsis) }) }
                }
                if(!keypad) Avatar(call.name,call.photo,true,diameter=avatarSize)
                Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Text(if(call.conference) "Conference" else call.name,fontSize=if(keypad) 22.sp else 34.sp,lineHeight=40.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(showNumbers && !keypad && call.number.isNotBlank() && call.number!=call.name) Text(call.number,fontSize=17.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    val duration=((now-call.connectedAt)/1000).coerceAtLeast(0)
                    val status=if(call.state==Call.STATE_ACTIVE && call.connectedAt>0) "%02d:%02d".format(duration/60,duration%60) else CallPolicy.stateName(call.state)
                    Text(listOf(status,call.simLabel).filter { it.isNotBlank() }.joinToString(" · "),fontSize=17.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=TextAlign.Center)
                }
                if(call.disconnectReason.isNotBlank() && call.state==Call.STATE_DISCONNECTED) Text(call.disconnectReason,textAlign=TextAlign.Center)
                snapshot.error?.let { Text(it,color=PhoneRed,textAlign=TextAlign.Center) }
                if(call.state==Call.STATE_SELECT_PHONE_ACCOUNT) sims.filter { call.accountChoices.isEmpty() || it.id in call.accountChoices }.forEach { account ->
                    FilledTonalButton(onClick={ selectSim(call.id,account.id) }) { Text(account.label) }
                }
                if(CallPolicy.can(call,"answer")) {
                    if(top.any { it.state==Call.STATE_ACTIVE }) Text("Call waiting",color=MaterialTheme.colorScheme.onSurfaceVariant)
                } else if(keypad && CallPolicy.can(call,"dtmf")) {
                    Text(digits.takeLast(24).ifEmpty { " " },fontSize=26.sp,maxLines=1)
                    DialKeys(onDigit={ digits+=it },onTone={ tone(call.id,it) },keyDiameter=keySize,rowGap=keyGap)
                } else {
                    val size=controlSize
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        RoundAction(if(snapshot.muted) "Unmute" else "Mute","mute",enabled=call.capabilities and Call.Details.CAPABILITY_MUTE!=0,selected=snapshot.muted,size=size) { mute(!snapshot.muted) }
                        RoundAction("Keypad","keypad",enabled=CallPolicy.can(call,"dtmf"),size=size) { keypad=true }
                        val endpoint=snapshot.endpoints.firstOrNull { it.id==snapshot.endpoint }
                        RoundAction("Audio",if(endpoint?.type==2) "bluetooth" else "audio",enabled=snapshot.endpoints.isNotEmpty(),size=size) { audioDialog=true }
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        RoundAction("Add","add",enabled=snapshot.canAddCall,size=size,action=add)
                        val held=call.state==Call.STATE_HOLDING
                        RoundAction(if(held) "Resume" else "Hold",if(held) "resume" else "hold",enabled=CallPolicy.can(call,if(held) "resume" else "hold"),selected=held,size=size) { action(call.id,if(held) "resume" else "hold") }
                        if(CallPolicy.can(call,"merge")) RoundAction("Merge","merge",size=size) { action(call.id,"merge") }
                        else RoundAction("Swap","swap",enabled=CallPolicy.can(call,"swapConference") || top.any { CallPolicy.can(it,"resume") },size=size) { swap(call.id) }
                    }
                    // Conference controls remain available when the keypad is closed.
                    if(call.children.isNotEmpty()) GroupCard { call.children.mapNotNull { id -> snapshot.calls.firstOrNull { it.id==id } }.forEach { child ->
                        ActionRow(child.name,CallPolicy.stateName(child.state),trailing={ Row {
                            if(CallPolicy.can(child,"split")) TextButton(onClick={ action(child.id,"split") }) { Text("Separate") }
                            if(child.capabilities and Call.Details.CAPABILITY_DISCONNECT_FROM_CONFERENCE!=0) IconButton(onClick={ action(child.id,"end") }) { PhoneIcon("end","End ${child.name}",tint=PhoneRed) }
                        } })
                    } }
                }
            }
            }
            // Primary actions stay outside the scroll area, including on compact screens.
            if(call!=null) Row(Modifier.fillMaxWidth().padding(top=16.dp,bottom=16.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
                if(CallPolicy.can(call,"answer")) {
                    RoundAction("Decline","end",color=PhoneRed,size=endSize) { action(call.id,"reject") }
                    RoundAction("Answer","phone",color=PhoneGreen,size=endSize) { action(call.id,"answer") }
                } else {
                    Box(Modifier.weight(1f),contentAlignment=Alignment.Center) { if(keypad) TextButton(onClick={ keypad=false }) { Text("Hide",color=Color.White) } }
                    RoundAction("End call","end",enabled=CallPolicy.can(call,"end"),color=PhoneRed,size=endSize,showLabel=false) { action(call.id,"end") }
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    if(audioDialog) AlertDialog(onDismissRequest={ audioDialog=false },title={ Text("Audio") },text={ Column {
        snapshot.endpoints.forEach { endpoint ->
            ActionRow(endpoint.name,action={ audio(endpoint.id); audioDialog=false },trailing={ if(endpoint.id==snapshot.endpoint) PhoneIcon("check",description="Selected") })
        }
    } },confirmButton={},dismissButton={ TextButton(onClick={ audioDialog=false }) { Text("Cancel") } })
    }
}
