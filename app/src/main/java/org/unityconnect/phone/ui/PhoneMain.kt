package org.unityconnect.phone.ui

import android.content.Intent
import android.provider.CallLog
import android.telecom.TelecomManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.unityconnect.phone.core.*
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneMain(vm: PhoneViewModel, dialIntent: String, openRecents: Boolean, openKeypad: Boolean, intentVersion: Int, role: ()->Unit, permissions: ()->Unit) {
    val context=LocalContext.current
    val settings by vm.phone.preferences.collectAsStateWithLifecycle()
    val calls by vm.phone.calls.state.collectAsStateWithLifecycle()
    val contacts by vm.contacts.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val missed by vm.missed.collectAsStateWithLifecycle()
    val letter by vm.letter.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf("Recents") }
    var number by rememberSaveable { mutableStateOf("") }
    var detailId by rememberSaveable { mutableStateOf<Long?>(null) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var createLocal by rememberSaveable { mutableStateOf(false) }
    var editLocalId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingCall by remember { mutableStateOf<String?>(null) }
    var callOptions by remember { mutableStateOf<ContactDetail?>(null) }
    var recentDetail by remember { mutableStateOf<RecentCall?>(null) }
    var clearHistory by remember { mutableStateOf(false) }
    val snackbar=remember { SnackbarHostState() }
    androidx.activity.compose.BackHandler(enabled=settingsOpen || detailId!=null || createLocal) {
        if(createLocal) createLocal=false else if(detailId!=null) detailId=null else settingsOpen=false
    }
    fun launch(intent: Intent) { runCatching { context.startActivity(intent) }.onFailure { vm.message.value=it.message ?: "No application can perform this action" } }
    fun insert(value: String="") { runCatching { context.startActivity(vm.phone.contacts.insertIntent(value)) }.onFailure { number=value; editLocalId=null; createLocal=true } }
    fun dial(value: String) {
        if(vm.phone.sims.accounts().count { it.enabled }>1 && settings.defaultSim.isEmpty()) pendingCall=value
        else vm.action { vm.phone.calls.place(value,settings.defaultSim) }
    }
    LaunchedEffect(intentVersion) { if(intentVersion>0) {
        if(openKeypad) { number=dialIntent; tab="Keypad"; detailId=null; settingsOpen=false; createLocal=false }
        else if(openRecents) { tab="Recents"; detailId=null; settingsOpen=false; createLocal=false }
    } }
    LaunchedEffect(tab) { vm.favorites.value=tab=="Favorites"; vm.letter.value=null; vm.query.value=if(tab=="Keypad") number else "" }
    LaunchedEffect(number,tab) { if(tab=="Keypad") vm.query.value=number }
    LaunchedEffect(Unit) { vm.message.collect { message -> if(message!=null) { snackbar.showSnackbar(message); vm.message.value=null } } }
    PhoneTheme(settings) {
        val secondary=settingsOpen || detailId!=null || createLocal
        Scaffold(containerColor=MaterialTheme.colorScheme.background,snackbarHost={ SnackbarHost(snackbar) },topBar={
            Row(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                if(secondary) {
                    IconButton(onClick={ settingsOpen=false; detailId=null; createLocal=false }) { PhoneIcon("back","Back",tint=MaterialTheme.colorScheme.primary) }
                    Text(if(createLocal) (if(editLocalId!=null) "Edit contact" else "New contact") else if(settingsOpen) "Settings" else "Contact",style=MaterialTheme.typography.titleLarge)
                }
                Spacer(Modifier.weight(1f))
                if(!secondary) {
                    if(tab=="Contacts") IconButton(onClick={ insert() }) { PhoneIcon("add","New contact",tint=MaterialTheme.colorScheme.primary) }
                    if(tab=="Recents" && history.items.isNotEmpty()) IconButton(onClick={ clearHistory=true }) { PhoneIcon("trash","Clear history",tint=MaterialTheme.colorScheme.primary) }
                    IconButton(onClick={ settingsOpen=true }) { PhoneIcon("settings","Settings",tint=MaterialTheme.colorScheme.primary) }
                }
            }
        },bottomBar={ if(!secondary) PhoneTabs(tab) { tab=it } }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if(!secondary && tab!="Keypad") Text(tab,style=MaterialTheme.typography.headlineLarge)
                if(!context.isDialer() && !secondary) GroupCard { ActionRow("Set up Phone",action=role,trailing={ PhoneIcon("outgoing",tint=MaterialTheme.colorScheme.primary) }) }
                if(calls.calls.isNotEmpty() && !secondary) Button(onClick={ launch(Intent(context,CallActivity::class.java)) },colors=ButtonDefaults.buttonColors(containerColor=PhoneGreen),modifier=Modifier.fillMaxWidth()) { PhoneIcon("phone",tint=androidx.compose.ui.graphics.Color.White); Spacer(Modifier.width(8.dp)); Text("Return to call") }
                when {
                    settingsOpen -> SettingsScreen(vm,role,permissions,::dial)
                    createLocal -> LocalContactEditor(vm,number,onDone={ id -> createLocal=false; editLocalId=null; detailId=id },onCancel={ createLocal=false; editLocalId=null },contactId=editLocalId)
                    detailId!=null -> ContactScreen(vm,detailId!!,onCall=::dial,onEdit={ id -> runCatching { context.startActivity(vm.phone.contacts.editIntent(id)) }.onFailure { vm.action { vm.phone.contacts.localDraft(id); editLocalId=id; createLocal=true } } },onDeleted={ detailId=null },onLinked={ detailId=null })
                    tab=="Recents" -> {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            listOf("All","Missed").forEachIndexed { index,label ->
                                SegmentedButton(selected=missed==(index==1),onClick={ vm.missed.value=index==1 },shape=SegmentedButtonDefaults.itemShape(index,2),icon={}) { Text(label) }
                            }
                        }
                        if(history.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if(history.error!=null) { EmptyState("History access",history.error!!); Button(onClick=permissions) { Text("Allow access") } }
                        else if(history.items.isEmpty() && !history.loading) EmptyState("No recent calls")
                        LazyColumn {
                            items(history.items,key={ it.id }) { call ->
                                val missedCall=call.type==CallLog.Calls.MISSED_TYPE
                                val callable=call.number.isNotBlank() && call.presentation==TelecomManager.PRESENTATION_ALLOWED
                                Row(Modifier.fillMaxWidth().clickable { if(callable) dial(call.number) else recentDetail=call }.padding(vertical=13.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text(call.name.ifBlank { if(call.presentation==TelecomManager.PRESENTATION_ALLOWED) call.number.ifBlank { "Unknown caller" } else "Private number" },fontSize=18.sp,fontWeight=FontWeight.SemiBold,color=if(missedCall) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis)
                                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                                            PhoneIcon(if(call.type==CallLog.Calls.OUTGOING_TYPE) "outgoing" else "incoming",modifier=Modifier.size(13.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(when(call.type) { CallLog.Calls.MISSED_TYPE->"Missed"; CallLog.Calls.REJECTED_TYPE->"Declined"; else->"Mobile" },style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Text(recentDate(call.date),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    IconButton(onClick={ recentDetail=call }) { PhoneIcon("info","Call details",tint=MaterialTheme.colorScheme.primary) }
                                }
                                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant,thickness=.5.dp)
                            }
                            if(history.next!=null) item { TextButton(onClick=vm::moreHistory,Modifier.fillMaxWidth()) { Text("More") }; LaunchedEffect(history.next) { vm.moreHistory() } }
                            item { Spacer(Modifier.height(20.dp)) }
                        }
                    }
                    tab=="Contacts" || tab=="Favorites" -> {
                        PhoneSearch(query,update={ vm.letter.value=null; vm.query.value=it },clear={ vm.letter.value=null; vm.query.value="" })
                        if(contacts.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if(contacts.error!=null) { EmptyState("Contacts access",contacts.error!!); Button(onClick=permissions) { Text("Allow access") } }
                        else if(contacts.items.isEmpty() && !contacts.loading) EmptyState(if(tab=="Favorites") "No favorites" else "No contacts")
                        Row(Modifier.weight(1f)) {
                            LazyColumn(Modifier.weight(1f)) {
                                items(contacts.items,key={ it.id }) { contact ->
                                    Row(Modifier.fillMaxWidth().clickable { detailId=contact.id }.padding(vertical=11.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                        Avatar(contact.name,contact.photo)
                                        Column(Modifier.weight(1f)) {
                                            Text(contact.name,fontSize=17.sp,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
                                            if(contact.number.isNotBlank()) Text(contact.number,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
                                        }
                                        IconButton(onClick={ if(tab=="Favorites" && contact.number.isNotBlank()) dial(contact.number) else vm.action { callOptions=vm.phone.contacts.detail(contact.id) } }) { PhoneIcon("phone","Call ${contact.name}",tint=MaterialTheme.colorScheme.primary) }
                                    }
                                    HorizontalDivider(Modifier.padding(start=54.dp),color=MaterialTheme.colorScheme.outlineVariant,thickness=.5.dp)
                                }
                                if(contacts.next!=null) item { TextButton(onClick=vm::moreContacts,Modifier.fillMaxWidth()) { Text("More") }; LaunchedEffect(contacts.next) { vm.moreContacts() } }
                                item { Spacer(Modifier.height(20.dp)) }
                            }
                            if(tab=="Contacts" && query.isBlank()) Column(Modifier.width(22.dp).fillMaxHeight(),verticalArrangement=Arrangement.SpaceEvenly,horizontalAlignment=Alignment.CenterHorizontally) {
                                Text("•",color=MaterialTheme.colorScheme.primary,modifier=Modifier.clickable { vm.letter.value=null }.semantics { contentDescription="All contacts" })
                                ('A'..'Z').forEach { initial -> Text(initial.toString(),fontSize=10.sp,fontWeight=if(letter==initial.toString()) FontWeight.Bold else FontWeight.Normal,color=MaterialTheme.colorScheme.primary,
                                    modifier=Modifier.clickable { vm.query.value=""; vm.letter.value=initial.toString() }.semantics { contentDescription="Contacts starting with $initial" }) }
                            }
                        }
                    }
                    else -> PhoneKeypad(number,update={ number=it },dial={ dial(number) },insert={ insert(number) },long={ key ->
                        if(key=="0") number=(number+"+").take(128)
                        else settings.speedDials[key]?.let(::dial) ?: run { vm.message.value="Set speed dial in Settings" }
                    })
                }
            }
        }
        pendingCall?.let { value -> AlertDialog(onDismissRequest={ pendingCall=null },title={ Text("Call using") },text={ Column {
            TextButton(onClick={ pendingCall=null; vm.action { vm.phone.calls.place(value) } }) { Text("Android default / ask each time") }
            vm.phone.sims.accounts().filter { it.enabled }.forEach { account -> TextButton(onClick={ pendingCall=null; vm.action { vm.phone.calls.place(value,account.id) } }) { Text(account.label) } }
        } },confirmButton={},dismissButton={ TextButton(onClick={ pendingCall=null }) { Text("Cancel") } }) }
        callOptions?.let { contact -> AlertDialog(onDismissRequest={ callOptions=null },title={ Text(contact.summary.name) },text={ Column {
            if(contact.phones.isEmpty()) Text("This contact has no phone number")
            contact.phones.forEach { field -> TextButton(onClick={ callOptions=null; dial(field.value) }) { Text("${field.label} · ${field.value}") } }
        } },confirmButton={},dismissButton={ TextButton(onClick={ callOptions=null }) { Text("Close") } }) }
        recentDetail?.let { call -> RecentDialog(vm,call,::dial,::insert,onContact={ detailId=it; recentDetail=null },onDismiss={ recentDetail=null }) }
        if(clearHistory) AlertDialog(onDismissRequest={ clearHistory=false },title={ Text("Clear all call history?") },text={ Text("This deletes the device's call log for every app. It cannot be undone.") },confirmButton={ TextButton(onClick={ clearHistory=false; vm.action { vm.phone.history.delete(null) } }) { Text("Delete all") } },dismissButton={ TextButton(onClick={ clearHistory=false }) { Text("Cancel") } })
    }
}

@Composable
private fun RecentDialog(vm: PhoneViewModel, call: RecentCall, dial: (String)->Unit, insert: (String)->Unit, onContact: (Long)->Unit, onDismiss: ()->Unit) {
    var confirm by remember { mutableStateOf(false) }
    val contact by produceState<ContactSummary?>(null,call.id) { value=vm.phone.contacts.resolve(call.number) }
    AlertDialog(onDismissRequest=onDismiss,title={ Text(call.name.ifBlank { call.number.ifBlank { "Unknown caller" } }) },text={ Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(call.number); Text(DateFormat.getDateTimeInstance().format(Date(call.date))); Text("Duration: ${call.duration/60}m ${call.duration%60}s")
        Text("Type: ${when(call.type) { 1->"Incoming"; 2->"Outgoing"; 3->"Missed"; 5->"Rejected"; 6->"Blocked"; else->"Other" }}")
        val sim=vm.phone.sims.accounts().firstOrNull { it.id==call.accountComponent+"|"+call.accountId }
        Text("SIM: ${sim?.label ?: call.accountId.ifBlank { "Not recorded" }}")
        if(call.number.isNotBlank() && call.presentation==TelecomManager.PRESENTATION_ALLOWED) {
            Button(onClick={ onDismiss(); dial(call.number) }) { Text("Call again") }
            TextButton(onClick={ contact?.let { onContact(it.id) } ?: insert(call.number); onDismiss() }) { Text(if(contact==null) "Add to contacts" else "Open contact") }
        }
        TextButton(onClick={ confirm=true }) { Text("Delete entry") }
    } },confirmButton={ TextButton(onClick=onDismiss) { Text("Close") } })
    if(confirm) AlertDialog(onDismissRequest={ confirm=false },title={ Text("Delete this call entry?") },confirmButton={ TextButton(onClick={ vm.action { vm.phone.history.delete(call.id) }; onDismiss() }) { Text("Delete") } },dismissButton={ TextButton(onClick={ confirm=false }) { Text("Cancel") } })
}

private fun recentDate(time: Long): String {
    val now=java.util.Calendar.getInstance()
    val date=java.util.Calendar.getInstance().apply { timeInMillis=time }
    return if(now.get(java.util.Calendar.ERA)==date.get(java.util.Calendar.ERA) && now.get(java.util.Calendar.YEAR)==date.get(java.util.Calendar.YEAR) && now.get(java.util.Calendar.DAY_OF_YEAR)==date.get(java.util.Calendar.DAY_OF_YEAR)) DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(time))
    else DateFormat.getDateInstance(DateFormat.SHORT).format(Date(time))
}
