package org.unityconnect.phone.ui

import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import android.provider.ContactsContract as CC
import android.provider.ContactsContract.CommonDataKinds.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.unityconnect.phone.core.*

@Composable
fun ContactScreen(vm: PhoneViewModel, id: Long, onCall: (String)->Unit, onEdit: (Long)->Unit, onDeleted: ()->Unit, onLinked: ()->Unit) {
    val context=LocalContext.current
    var contact by remember(id) { mutableStateOf<ContactDetail?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var delete by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf(false) }
    var groupsOpen by remember { mutableStateOf(false) }
    var numberAction by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(id,revision) { try { contact=vm.phone.contacts.detail(id); if(contact==null) error="Contact no longer exists" } catch(e: Exception) { error=e.message } }
    LaunchedEffect(id) { vm.phone.contacts.changes.collect { revision++ } }
    fun launch(intent: Intent) { runCatching { context.startActivity(intent) }.onFailure { vm.message.value="No installed app can handle this action" } }
    if(error!=null) EmptyState("Contact unavailable",error!!)
    else if(contact==null) LinearProgressIndicator(Modifier.fillMaxWidth())
    contact?.let { c ->
        fun useNumber(number: String, mode: String) {
            if(mode=="call") onCall(number) else launch(Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",number,null)))
        }
        fun quickNumber(mode: String) {
            if(c.phones.size==1) useNumber(c.phones.first().value,mode) else numberAction=mode
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Column(Modifier.fillMaxWidth().padding(vertical=16.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Avatar(c.summary.name,c.summary.photo,true); Text(c.summary.name,style=MaterialTheme.typography.headlineMedium)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                    RoundAction("Call","phone",enabled=c.phones.isNotEmpty(),size=58.dp) { quickNumber("call") }
                    RoundAction("Message","message",enabled=c.phones.isNotEmpty(),size=58.dp) { quickNumber("message") }
                    RoundAction("Favorite","star",selected=c.summary.starred,size=58.dp) { vm.action { vm.phone.contacts.star(id,!c.summary.starred); revision++ } }
                    RoundAction("Edit","edit",enabled=c.sources.any { it.writable || !it.writableKnown },size=58.dp) { onEdit(id) }
                }
            }
            GroupCard {
                c.phones.forEach { field -> ActionRow(field.value,field.label,{ onCall(field.value) },trailing={
                    IconButton(onClick={ launch(Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",field.value,null))) }) { PhoneIcon("message","Message ${field.value}",tint=MaterialTheme.colorScheme.primary) }
                }) }
                if(c.phones.isEmpty()) ActionRow("No phone numbers")
            }
            val other=c.fields.filter { it.mime !in listOf(Phone.CONTENT_ITEM_TYPE,StructuredName.CONTENT_ITEM_TYPE) }
            if(other.isNotEmpty()) GroupCard { other.forEach { f ->
                val title=when(f.mime) { Email.CONTENT_ITEM_TYPE->"Email"; Organization.CONTENT_ITEM_TYPE->"Organization"; StructuredPostal.CONTENT_ITEM_TYPE->"Address"; Event.CONTENT_ITEM_TYPE->"${f.label.ifBlank { "Date" }}"; Note.CONTENT_ITEM_TYPE->"Notes"; Website.CONTENT_ITEM_TYPE->"Website"; else->"Details" }
                ActionRow(f.value+if(f.extra.isNotBlank()) " · ${f.extra}" else "",listOf(title,f.label).filter { it.isNotBlank() }.distinct().joinToString(" · "),when(f.mime) {
                    Email.CONTENT_ITEM_TYPE -> ({ launch(Intent(Intent.ACTION_SENDTO,Uri.fromParts("mailto",f.value,null))) })
                    Website.CONTENT_ITEM_TYPE -> ({ val uri=(if(f.value.contains("://")) f.value else "https://${f.value}").toUri(); if(uri.scheme in listOf("http","https")) launch(Intent(Intent.ACTION_VIEW,uri)) else vm.message.value="Unsupported website address" })
                    StructuredPostal.CONTENT_ITEM_TYPE -> ({ launch(Intent(Intent.ACTION_VIEW,"geo:0,0?q=${Uri.encode(f.value)}".toUri())) })
                    else -> null
                })
            } }
            GroupCard { ActionRow("Groups",c.groups.joinToString(", ").ifBlank { "" },{ groupsOpen=true }) }
            GroupCard {
                c.sources.forEach { source -> ActionRow(source.account,when { !source.writableKnown->"Edit on phone"; source.writable->"Editable contact account"; else->"Read-only account" }) }
                ActionRow("Share contact",action={ launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(CC.Contacts.CONTENT_VCARD_TYPE)
                    .putExtra(Intent.EXTRA_STREAM,Uri.withAppendedPath(CC.Contacts.CONTENT_VCARD_URI,c.summary.lookup)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share contact")) })
                ActionRow("Link contact",action={ link=true })
                if(c.sources.size>1) c.sources.filter { it.writable }.forEach { source ->
                    ActionRow("Separate ${source.account}","Unlink this source from the aggregated contact",{ vm.action {
                        c.sources.filter { it.id!=source.id }.forEach { vm.phone.contacts.aggregate(source.id,it.id,false) }; onLinked()
                    } })
                }
                ActionRow("Delete contact","Delete from this device and its synchronized account",{ delete=true })
            }
            Spacer(Modifier.height(20.dp))
        }
        numberAction?.let { mode -> AlertDialog(onDismissRequest={ numberAction=null },title={ Text(if(mode=="call") "Call" else "Message") },text={ Column {
            c.phones.forEach { field -> ActionRow(field.value,field.label,action={ numberAction=null; useNumber(field.value,mode) }) }
        } },confirmButton={},dismissButton={ TextButton(onClick={ numberAction=null }) { Text("Cancel") } }) }
        if(delete) AlertDialog(onDismissRequest={ delete=false },title={ Text("Delete ${c.summary.name}?") },text={ Text("The contact will also be deleted from its synchronized account. Read-only sources cannot be deleted here.") },confirmButton={ TextButton(onClick={ delete=false; vm.action { vm.phone.contacts.delete(id); onDeleted() } }) { Text("Delete") } },dismissButton={ TextButton(onClick={ delete=false }) { Text("Cancel") } })
        if(link) LinkContactDialog(vm,c,onDismiss={ link=false },onLinked=onLinked)
        if(groupsOpen) GroupsDialog(vm,c,onDismiss={ groupsOpen=false; revision++ })
    }
}

@Composable
private fun GroupsDialog(vm: PhoneViewModel, detail: ContactDetail, onDismiss: ()->Unit) {
    var sourceId by remember { mutableStateOf(detail.sources.firstOrNull { it.writable }?.id) }
    val source=detail.sources.firstOrNull { it.id==sourceId }
    var groups by remember { mutableStateOf(emptyList<ContactGroup>()) }
    var title by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(sourceId,refresh) { source?.let { vm.attempt { groups=vm.phone.contacts.groups(it) } } }
    AlertDialog(onDismissRequest=onDismiss,title={ Text("Contact groups") },text={ Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        detail.sources.filter { it.writable }.forEach { raw -> FilterChip(selected=sourceId==raw.id,onClick={ sourceId=raw.id },label={ Text(raw.account) }) }
        if(source==null) Text("All contact sources are read-only")
        else {
            groups.forEach { group -> Row(verticalAlignment=Alignment.CenterVertically) {
                Checkbox(group.member,onCheckedChange={ enabled -> vm.action { vm.phone.contacts.membership(source,group.id,enabled); refresh++ } },enabled=!group.readOnly)
                Text(group.title)
            } }
            if(groups.isEmpty()) Text("No groups exposed by this account")
            if(source.type==null) {
                OutlinedTextField(title,{ title=it.take(128) },label={ Text("New device group") })
                TextButton(onClick={ vm.action { val id=vm.phone.contacts.createLocalGroup(title); vm.phone.contacts.membership(source,id,true); title=""; refresh++ } },enabled=title.isNotBlank()) { Text("Create and add") }
            }
        }
    } },confirmButton={ TextButton(onClick=onDismiss) { Text("Done") } })
}

@Composable
private fun LinkContactDialog(vm: PhoneViewModel, source: ContactDetail, onDismiss: ()->Unit, onLinked: ()->Unit) {
    var query by remember { mutableStateOf("") }
    var items by remember { mutableStateOf(emptyList<ContactSummary>()) }
    LaunchedEffect(query) { kotlinx.coroutines.delay(200); vm.attempt { items=vm.phone.contacts.list(query).items.filter { it.id!=source.summary.id } } }
    AlertDialog(onDismissRequest=onDismiss,title={ Text("Link contact") },text={ Column {
        OutlinedTextField(query,{ query=it },label={ Text("Find contact") })
        LazyColumn(Modifier.heightIn(max=330.dp)) { items(items,key={ it.id }) { target -> TextButton(onClick={ vm.action {
            val first=source.sources.firstOrNull { it.writable } ?: error("This contact is read-only")
            val second=vm.phone.contacts.detail(target.id)?.sources?.firstOrNull { it.writable } ?: error("The selected contact is read-only")
            vm.phone.contacts.aggregate(first.id,second.id,true); onDismiss(); onLinked()
        } }) { Text(target.name) } } }
    } },confirmButton={},dismissButton={ TextButton(onClick=onDismiss) { Text("Cancel") } })
}

private val fieldsSaver=Saver<List<ContactField>,String>(save={ fields -> JSONArray(fields.map { JSONObject().put("mime",it.mime).put("value",it.value).put("label",it.label).put("extra",it.extra).put("type",it.type) }).toString() },restore={ text ->
    val arr=JSONArray(text); (0 until arr.length()).map { arr.getJSONObject(it).let { f -> ContactField(f.getString("mime"),f.getString("value"),f.getString("label"),f.getString("extra"),f.optInt("type",0)) } }
})
@Composable
fun LocalContactEditor(vm: PhoneViewModel, initialNumber: String, onDone: (Long)->Unit, onCancel: ()->Unit, contactId: Long?=null) {
    var first by rememberSaveable { mutableStateOf("") }
    var middle by rememberSaveable { mutableStateOf("") }
    var last by rememberSaveable { mutableStateOf("") }
    var display by rememberSaveable { mutableStateOf("") }
    var fields by rememberSaveable(stateSaver=fieldsSaver) { mutableStateOf(listOf(ContactField(Phone.CONTENT_ITEM_TYPE,initialNumber,"Mobile"))) }
    var photo by rememberSaveable { mutableStateOf<String?>(null) }
    var rawId by rememberSaveable { mutableStateOf<Long?>(null) }
    var loaded by rememberSaveable { mutableStateOf(contactId==null) }
    var saving by remember { mutableStateOf(false) }
    val context=LocalContext.current
    LaunchedEffect(contactId) { if(!loaded && contactId!=null) vm.attempt {
        val draft=vm.phone.contacts.localDraft(contactId)
        first=draft.first; middle=draft.middle; last=draft.last; display=draft.display; fields=draft.fields; rawId=draft.rawId
        photo=draft.photo?.let { bytes -> withContext(Dispatchers.IO) { java.io.File.createTempFile("contact-",".jpg",context.cacheDir).apply { writeBytes(bytes) }.absolutePath } }
        loaded=true
    } }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if(uri!=null) vm.action {
        val previous=photo
        photo=withContext(Dispatchers.IO) {
            val bounds=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
            context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it,null,bounds) }
            require(bounds.outWidth>0 && bounds.outHeight>0) { "Unable to read photo" }
            var sample=1; while(maxOf(bounds.outWidth,bounds.outHeight)/sample>720) sample*=2
            val bitmap=context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it,null,android.graphics.BitmapFactory.Options().apply { inSampleSize=sample }) } ?: error("Unable to read photo")
            val bytes=java.io.ByteArrayOutputStream().use { stream -> bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,85,stream); bitmap.recycle(); stream.toByteArray().also { require(it.size<=512*1024) { "Photo too large" } } }
            java.io.File.createTempFile("contact-",".jpg",context.cacheDir).apply { writeBytes(bytes) }.absolutePath.also { previous?.let { java.io.File(it).delete() } }
        }
    } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        if(!loaded) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("Stored on this device. For Google and other accounts, create a contact in the system Contacts editor.",style=MaterialTheme.typography.bodyMedium)
        OutlinedTextField(first,{ first=it.take(256) },label={ Text("First name") },modifier=Modifier.fillMaxWidth())
        OutlinedTextField(middle,{ middle=it.take(256) },label={ Text("Middle name") },modifier=Modifier.fillMaxWidth())
        OutlinedTextField(last,{ last=it.take(256) },label={ Text("Last name") },modifier=Modifier.fillMaxWidth())
        OutlinedTextField(display,{ display=it.take(256) },label={ Text("Display name (optional)") },modifier=Modifier.fillMaxWidth())
        Row { TextButton(onClick={ picker.launch("image/*") }) { Text(if(photo==null) "Add photo" else "Change photo ✓") }; if(photo!=null) TextButton(onClick={ photo=null }) { Text("Remove photo") } }
        fields.forEachIndexed { index,f ->
            val label=when(f.mime) { Phone.CONTENT_ITEM_TYPE->"Phone number"; Email.CONTENT_ITEM_TYPE->"Email"; Organization.CONTENT_ITEM_TYPE->"Organization"; StructuredPostal.CONTENT_ITEM_TYPE->"Postal address"; Event.CONTENT_ITEM_TYPE->"Birthday (YYYY-MM-DD or --MM-DD)"; Note.CONTENT_ITEM_TYPE->"Notes"; else->"Website" }
            GroupCard {
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(f.value,{ value -> if(fields.sumOf { it.value.length }-f.value.length+value.take(16384).length<=65536) fields=fields.toMutableList().apply { this[index]=f.copy(value=value.take(16384)) } else vm.message.value="Contact editor text limit reached" },label={ Text(label) },modifier=Modifier.fillMaxWidth())
                    if(f.mime in listOf(Phone.CONTENT_ITEM_TYPE,Email.CONTENT_ITEM_TYPE,StructuredPostal.CONTENT_ITEM_TYPE)) OutlinedTextField(f.label,{ value -> fields=fields.toMutableList().apply { this[index]=f.copy(label=value.take(64),type=0) } },label={ Text("Label (Mobile, Home, Work or custom)") },modifier=Modifier.fillMaxWidth())
                    if(f.mime==Organization.CONTENT_ITEM_TYPE) OutlinedTextField(f.extra,{ value -> fields=fields.toMutableList().apply { this[index]=f.copy(extra=value.take(256)) } },label={ Text("Job title") },modifier=Modifier.fillMaxWidth())
                    TextButton(onClick={ fields=fields.filterIndexed { i,_->i!=index } }) { Text("Remove field") }
                }
            }
        }
        Text("Add information",style=MaterialTheme.typography.titleMedium)
        listOf("Phone" to Phone.CONTENT_ITEM_TYPE,"Email" to Email.CONTENT_ITEM_TYPE,"Organization" to Organization.CONTENT_ITEM_TYPE,"Address" to StructuredPostal.CONTENT_ITEM_TYPE,"Birthday" to Event.CONTENT_ITEM_TYPE,"Notes" to Note.CONTENT_ITEM_TYPE,"Website" to Website.CONTENT_ITEM_TYPE).chunked(3).forEach { row -> Row { row.forEach { (label,mime) -> TextButton(onClick={ if(fields.size<50) fields=fields+ContactField(mime,"") }) { Text("+ $label") } } } }
        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Button(onClick={ saving=true; vm.action { try {
                val bytes=photo?.let { path -> withContext(Dispatchers.IO) { java.io.File(path).readBytes() } }
                val saved=rawId?.let { vm.phone.contacts.updateLocal(it,first,middle,last,display,fields,bytes) } ?: vm.phone.contacts.createLocal(first,middle,last,display,fields,bytes)
                withContext(Dispatchers.IO) { photo?.let { java.io.File(it).delete() } }; onDone(saved)
            } finally { saving=false } } },enabled=!saving && loaded) { Text(if(saving) "Saving…" else "Save contact") }
            OutlinedButton(onClick=onCancel,enabled=!saving) { Text("Cancel") }
        }
        Spacer(Modifier.height(24.dp))
    }
}
