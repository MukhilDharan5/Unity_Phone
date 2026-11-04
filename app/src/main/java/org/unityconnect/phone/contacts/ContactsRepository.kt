package org.unityconnect.phone.contacts

import android.Manifest
import android.content.*
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract as CC
import android.provider.ContactsContract.CommonDataKinds.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn
import org.json.JSONObject
import org.unityconnect.phone.core.*
import org.unityconnect.phone.integration.EventHub

class ContactsRepository(private val context: Context, private val events: EventHub) {
    private val resolver get() = context.contentResolver
    private fun read() { check(context.granted(Manifest.permission.READ_CONTACTS)) { "Allow Contacts access in Settings" } }
    private fun write() { check(context.granted(Manifest.permission.WRITE_CONTACTS)) { "Allow contact editing in Settings" } }
    @Volatile private var readOnlyProjectionSupported=true
    /** Some OEM providers omit this optional projection. Unknown writability is
     * read-only to our mutations; Android's account editor can still handle it. */
    private fun rawSources(uri: Uri, selection: String?=null, args: Array<String>?=null): List<RawSource> {
        val base=arrayOf(CC.RawContacts._ID,CC.RawContacts.ACCOUNT_NAME,CC.RawContacts.ACCOUNT_TYPE)
        val column=CC.RawContacts.RAW_CONTACT_IS_READ_ONLY
        val include=readOnlyProjectionSupported
        val cursor=try { resolver.query(uri,if(include) base+column else base,selection,args,null) }
        catch(error: IllegalArgumentException) {
            if(!include || !error.message.orEmpty().contains(column)) throw error
            resolver.query(uri,base,selection,args,null).also { readOnlyProjectionSupported=false }
        }
        val sources=arrayListOf<RawSource>()
        cursor?.use { c ->
            val flag=c.getColumnIndex(column)
            while(c.moveToNext()) {
                val known=flag>=0 && !c.isNull(flag)
                sources+=RawSource(c.getLong(0),c.getString(1) ?: "Device",c.getString(2),known && c.getInt(flag)==0,known)
            }
        }
        return sources
    }
    val changes = callbackFlow {
        val handler = Handler(Looper.getMainLooper())
        val update = Runnable { trySend(Unit); events.emit("CONTACT_UPDATED", JSONObject().put("invalidate", true)) }
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) { handler.removeCallbacks(update); handler.postDelayed(update, 250) }
        }
        resolver.registerContentObserver(CC.Contacts.CONTENT_URI, true, observer)
        trySend(Unit)
        awaitClose { handler.removeCallbacks(update); resolver.unregisterContentObserver(observer) }
    }.shareIn((context.applicationContext as? org.unityconnect.phone.PhoneApplication)?.scope ?: CoroutineScope(SupervisorJob()+Dispatchers.IO),SharingStarted.WhileSubscribed(1000),replay=1)
    suspend fun list(query: String = "", favorites: Boolean = false, offset: Int = 0, limit: Int = 100, letter: String? = null): Page<ContactSummary> = withContext(Dispatchers.IO) {
        read(); InputRules.page(offset, limit)
        val q = InputRules.query(query)
        require(letter==null || (letter.length==1 && letter[0] in 'A'..'Z'))
        if (q.contains('@') || (q.any { it.isDigit() } && q.all { it in "0123456789+ -().*#" })) {
            val filter = if(q.contains('@')) Email.CONTENT_FILTER_URI else Phone.CONTENT_FILTER_URI
            val term = if(q.contains('@')) q else android.telephony.PhoneNumberUtils.normalizeNumber(q)
            val seen=hashSetOf<Long>()
            val result=arrayListOf<ContactSummary>()
            var skipped=0; var more=false
            val clauses=mutableListOf<String>()
            if(favorites) clauses+="${CC.Contacts.STARRED}=1"
            if(letter!=null) clauses+="${CC.Contacts.DISPLAY_NAME_PRIMARY} LIKE ?"
            resolver.query(Uri.withAppendedPath(filter,Uri.encode(term)),
                arrayOf(Phone.CONTACT_ID,CC.Contacts.LOOKUP_KEY,CC.Contacts.DISPLAY_NAME_PRIMARY,CC.Contacts.PHOTO_THUMBNAIL_URI,CC.Contacts.STARRED),
                clauses.takeIf { it.isNotEmpty() }?.joinToString(" AND "),letter?.let { arrayOf("$it%") },
                "${CC.Contacts.SORT_KEY_PRIMARY} COLLATE LOCALIZED ASC, ${Phone.CONTACT_ID} ASC, ${CC.Data._ID} ASC")?.use { c ->
                while(c.moveToNext()) {
                    if(!seen.add(c.getLong(0))) continue
                    if(skipped++<offset) continue
                    if(result.size==limit) { more=true; break }
                    result+=ContactSummary(c.getLong(0),c.getString(1).orEmpty(),c.getString(2) ?: "Unnamed contact",c.getString(3),c.getInt(4)!=0)
                }
            }
            return@withContext Page(withNumbers(result),if(more) offset+result.size else null)
        }
        val uri = if (q.isEmpty()) CC.Contacts.CONTENT_URI else CC.Contacts.CONTENT_FILTER_URI.buildUpon().appendPath(q).build()
        val result = arrayListOf<ContactSummary>()
        var more = false
        val clauses=mutableListOf<String>()
        if(favorites) clauses+="${CC.Contacts.STARRED}=1"
        if(letter!=null) clauses+="${CC.Contacts.DISPLAY_NAME_PRIMARY} LIKE ?"
        resolver.query(uri, arrayOf(CC.Contacts._ID, CC.Contacts.LOOKUP_KEY, CC.Contacts.DISPLAY_NAME_PRIMARY, CC.Contacts.PHOTO_THUMBNAIL_URI, CC.Contacts.STARRED),
            clauses.takeIf { it.isNotEmpty() }?.joinToString(" AND "),letter?.let { arrayOf("$it%") }, "${CC.Contacts.SORT_KEY_PRIMARY} COLLATE LOCALIZED ASC, ${CC.Contacts._ID} ASC")?.use { c ->
            if (c.moveToPosition(offset)) do {
                if (result.size == limit) { more = true; break }
                result += ContactSummary(c.getLong(0), c.getString(1).orEmpty(), c.getString(2) ?: "Unnamed contact", c.getString(3), c.getInt(4) != 0)
            } while (c.moveToNext())
        }
        Page(withNumbers(result), if (more) offset + result.size else null)
    }
    private fun withNumbers(items: List<ContactSummary>): List<ContactSummary> {
        if(items.isEmpty()) return items
        val numbers=mutableMapOf<Long,String>()
        resolver.query(Phone.CONTENT_URI,arrayOf(Phone.CONTACT_ID,Phone.NUMBER),"${Phone.CONTACT_ID} IN (${items.joinToString(",") { "?" }})",items.map { it.id.toString() }.toTypedArray(),"${CC.Data.IS_SUPER_PRIMARY} DESC, ${CC.Data.IS_PRIMARY} DESC")?.use { c ->
            while(c.moveToNext()) { val id=c.getLong(0); if(id !in numbers) numbers[id]=c.getString(1).orEmpty() }
        }
        return items.map { it.copy(number=numbers[it.id].orEmpty()) }
    }
    private fun summary(id: Long): ContactSummary? = resolver.query(ContentUris.withAppendedId(CC.Contacts.CONTENT_URI, id),
        arrayOf(CC.Contacts._ID, CC.Contacts.LOOKUP_KEY, CC.Contacts.DISPLAY_NAME_PRIMARY, CC.Contacts.PHOTO_THUMBNAIL_URI, CC.Contacts.STARRED), null, null, null)?.use {
        if (it.moveToFirst()) ContactSummary(it.getLong(0), it.getString(1).orEmpty(), it.getString(2) ?: "Unnamed contact", it.getString(3), it.getInt(4) == 1) else null
    }
    suspend fun detail(id: Long): ContactDetail? = withContext(Dispatchers.IO) {
        read(); require(id > 0)
        val summary = summary(id) ?: return@withContext null
        val fields = arrayListOf<ContactField>()
        val groups = arrayListOf<String>()
        resolver.query(CC.Data.CONTENT_URI, arrayOf(CC.Data.MIMETYPE, CC.Data.DATA1, CC.Data.DATA2, CC.Data.DATA3, CC.Data.DATA4),
            "${CC.Data.CONTACT_ID}=?", arrayOf(id.toString()), null)?.use { c ->
            while (c.moveToNext()) {
                val mime = c.getString(0); if (mime == Photo.CONTENT_ITEM_TYPE) continue
                val value = c.getString(1).orEmpty()
                val type = c.getString(2)?.toIntOrNull() ?: 0
                val custom = c.getString(3)
                val label = when (mime) {
                    Phone.CONTENT_ITEM_TYPE -> Phone.getTypeLabel(context.resources, type, custom).toString()
                    Email.CONTENT_ITEM_TYPE -> Email.getTypeLabel(context.resources, type, custom).toString()
                    StructuredPostal.CONTENT_ITEM_TYPE -> StructuredPostal.getTypeLabel(context.resources, type, custom).toString()
                    Event.CONTENT_ITEM_TYPE -> Event.getTypeLabel(context.resources, type, custom).toString()
                    else -> ""
                }
                if (mime == GroupMembership.CONTENT_ITEM_TYPE) groups += value
                else if (value.isNotBlank()) fields += ContactField(mime, value, label, if (mime == Organization.CONTENT_ITEM_TYPE) c.getString(4).orEmpty() else "",type)
            }
        }
        val sources=rawSources(CC.RawContacts.CONTENT_URI,
            "${CC.RawContacts.CONTACT_ID}=? AND ${CC.RawContacts.DELETED}=0",arrayOf(id.toString()))
        val titles = groups.mapNotNull { group -> resolver.query(ContentUris.withAppendedId(CC.Groups.CONTENT_URI, group.toLongOrNull() ?: return@mapNotNull null),
            arrayOf(CC.Groups.TITLE), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }
        ContactDetail(summary, fields, sources, titles)
    }
    suspend fun resolve(number: String): ContactSummary? = withContext(Dispatchers.IO) {
        if (!context.granted(Manifest.permission.READ_CONTACTS) || number.isBlank()) return@withContext null
        runCatching { resolver.query(Uri.withAppendedPath(CC.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
            arrayOf(CC.PhoneLookup._ID, CC.PhoneLookup.LOOKUP_KEY, CC.PhoneLookup.DISPLAY_NAME, CC.PhoneLookup.PHOTO_THUMBNAIL_URI, CC.PhoneLookup.STARRED), null, null, null)?.use {
            if (it.moveToFirst()) ContactSummary(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getString(3), it.getInt(4) == 1) else null
        } }.getOrNull()
    }
    suspend fun star(id: Long, value: Boolean) = withContext(Dispatchers.IO) {
        write(); check(resolver.update(ContentUris.withAppendedId(CC.Contacts.CONTENT_URI, id), ContentValues().apply { put(CC.Contacts.STARRED, if (value) 1 else 0) }, null, null) > 0)
        Unit // The shared provider observer emits the coalesced update.
    }
    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        write(); val detail = detail(id) ?: error("Contact no longer exists")
        check(detail.sources.isNotEmpty() && detail.sources.all { it.writable }) { "This contact includes read-only data. Manage its account in the system Contacts app." }
        check(resolver.delete(ContentUris.withAppendedId(CC.Contacts.CONTENT_URI, id), null, null) > 0) { "Contact could not be deleted" }
        events.emit("CONTACT_DELETED", JSONObject().put("id", id))
    }
    suspend fun aggregate(first: Long, second: Long, together: Boolean) = withContext(Dispatchers.IO) {
        write(); require(first != second)
        val allowed=listOf(first,second).all { raw -> rawSources(ContentUris.withAppendedId(CC.RawContacts.CONTENT_URI,raw)).singleOrNull()?.writable==true }
        check(allowed) { "Read-only account contacts cannot be linked here" }
        resolver.update(CC.AggregationExceptions.CONTENT_URI, ContentValues().apply {
            put(CC.AggregationExceptions.TYPE, if (together) CC.AggregationExceptions.TYPE_KEEP_TOGETHER else CC.AggregationExceptions.TYPE_KEEP_SEPARATE)
            put(CC.AggregationExceptions.RAW_CONTACT_ID1, first); put(CC.AggregationExceptions.RAW_CONTACT_ID2, second)
        }, null, null)
        Unit
    }
    suspend fun groups(source: RawSource): List<ContactGroup> = withContext(Dispatchers.IO) {
        read()
        val membership=hashSetOf<Long>()
        resolver.query(CC.Data.CONTENT_URI,arrayOf(GroupMembership.GROUP_ROW_ID),"${CC.Data.RAW_CONTACT_ID}=? AND ${CC.Data.MIMETYPE}=?",arrayOf(source.id.toString(),GroupMembership.CONTENT_ITEM_TYPE),null)?.use { c -> while(c.moveToNext()) membership+=c.getLong(0) }
        val list=arrayListOf<ContactGroup>()
        val selection=if(source.type==null) "${CC.Groups.ACCOUNT_TYPE} IS NULL AND ${CC.Groups.DELETED}=0" else "${CC.Groups.ACCOUNT_NAME}=? AND ${CC.Groups.ACCOUNT_TYPE}=? AND ${CC.Groups.DELETED}=0"
        resolver.query(CC.Groups.CONTENT_URI,arrayOf(CC.Groups._ID,CC.Groups.TITLE,CC.Groups.GROUP_IS_READ_ONLY),selection,if(source.type==null) null else arrayOf(source.account,source.type),"${CC.Groups.TITLE} COLLATE LOCALIZED ASC")?.use { c ->
            while(c.moveToNext()) list+=ContactGroup(c.getLong(0),c.getString(1).orEmpty(),c.getInt(2)!=0,c.getLong(0) in membership)
        }; list
    }
    suspend fun membership(source: RawSource, groupId: Long, enabled: Boolean) = withContext(Dispatchers.IO) {
        write(); check(source.writable)
        val group=groups(source).firstOrNull { it.id==groupId } ?: error("Group is no longer available")
        check(!group.readOnly) { "This account group is read-only" }
        if(enabled && !group.member) resolver.insert(CC.Data.CONTENT_URI,ContentValues().apply { put(CC.Data.RAW_CONTACT_ID,source.id); put(CC.Data.MIMETYPE,GroupMembership.CONTENT_ITEM_TYPE); put(GroupMembership.GROUP_ROW_ID,groupId) })
        else if(!enabled && group.member) resolver.delete(CC.Data.CONTENT_URI,"${CC.Data.RAW_CONTACT_ID}=? AND ${CC.Data.MIMETYPE}=? AND ${GroupMembership.GROUP_ROW_ID}=?",arrayOf(source.id.toString(),GroupMembership.CONTENT_ITEM_TYPE,groupId.toString()))
        Unit
    }
    suspend fun createLocalGroup(title: String): Long = withContext(Dispatchers.IO) {
        write(); require(title.isNotBlank() && title.length<=128)
        val uri=resolver.insert(CC.Groups.CONTENT_URI,ContentValues().apply { put(CC.Groups.TITLE,title.trim()); putNull(CC.Groups.ACCOUNT_NAME); putNull(CC.Groups.ACCOUNT_TYPE) }) ?: error("This provider does not support local groups")
        ContentUris.parseId(uri)
    }
    private val editableMimes=listOf(StructuredName.CONTENT_ITEM_TYPE,Phone.CONTENT_ITEM_TYPE,Email.CONTENT_ITEM_TYPE,StructuredPostal.CONTENT_ITEM_TYPE,Organization.CONTENT_ITEM_TYPE,Event.CONTENT_ITEM_TYPE,Note.CONTENT_ITEM_TYPE,Website.CONTENT_ITEM_TYPE,Photo.CONTENT_ITEM_TYPE)
    suspend fun localDraft(contactId: Long): LocalContactDraft = withContext(Dispatchers.IO) {
        read(); val detail=detail(contactId) ?: error("Contact no longer exists")
        val source=detail.sources.singleOrNull()?.takeIf { it.writable && it.type==null } ?: error("This account requires an installed system Contacts editor")
        var first=""; var middle=""; var last=""; var display=detail.summary.name; var photo: ByteArray?=null
        resolver.query(CC.Data.CONTENT_URI,arrayOf(StructuredName.GIVEN_NAME,StructuredName.MIDDLE_NAME,StructuredName.FAMILY_NAME,StructuredName.DISPLAY_NAME),"${CC.Data.RAW_CONTACT_ID}=? AND ${CC.Data.MIMETYPE}=?",arrayOf(source.id.toString(),StructuredName.CONTENT_ITEM_TYPE),null)?.use { c ->
            if(c.moveToFirst()) { first=c.getString(0).orEmpty(); middle=c.getString(1).orEmpty(); last=c.getString(2).orEmpty(); display=c.getString(3).orEmpty() }
        }
        resolver.query(CC.Data.CONTENT_URI,arrayOf(Photo.PHOTO),"${CC.Data.RAW_CONTACT_ID}=? AND ${CC.Data.MIMETYPE}=?",arrayOf(source.id.toString(),Photo.CONTENT_ITEM_TYPE),null)?.use { c -> if(c.moveToFirst()) photo=c.getBlob(0) }
        val fields=detail.fields.filter { it.mime in editableMimes && it.mime!=StructuredName.CONTENT_ITEM_TYPE }
        check(fields.sumOf { it.value.length }<=65536 && (photo?.size ?: 0)<=512*1024) { "Use the system Contacts editor for this large contact" }
        LocalContactDraft(source.id,first,middle,last,display,fields,photo)
    }
    /** Original local-account editor fallback; synchronized accounts use their system editor. */
    suspend fun createLocal(first: String, middle: String, last: String, display: String, fields: List<ContactField>, photo: ByteArray?): Long = saveLocal(null,first,middle,last,display,fields,photo)
    suspend fun updateLocal(rawId: Long, first: String, middle: String, last: String, display: String, fields: List<ContactField>, photo: ByteArray?): Long = saveLocal(rawId,first,middle,last,display,fields,photo)
    private suspend fun saveLocal(existingRawId: Long?, first: String, middle: String, last: String, display: String, fields: List<ContactField>, photo: ByteArray?): Long = withContext(Dispatchers.IO) {
        write(); require(listOf(first,middle,last,display).all { it.length<=256 }); require(fields.size <= 50)
        require(fields.sumOf { it.value.length+it.label.length+it.extra.length }<=65536) { "Contact editor text limit reached" }
        require(display.isNotBlank() || first.isNotBlank() || fields.any { it.mime == Phone.CONTENT_ITEM_TYPE && it.value.isNotBlank() }) { "Enter a name or phone number" }
        val ops=arrayListOf<ContentProviderOperation>()
        if(existingRawId==null) ops+=ContentProviderOperation.newInsert(CC.RawContacts.CONTENT_URI).withValue(CC.RawContacts.ACCOUNT_NAME,null).withValue(CC.RawContacts.ACCOUNT_TYPE,null).build()
        else {
            read()
            val source=rawSources(ContentUris.withAppendedId(CC.RawContacts.CONTENT_URI,existingRawId)).singleOrNull()
            val editable=source?.let { it.writable && it.type==null }==true
            check(editable) { "This contact requires the account's system editor" }
            ops+=ContentProviderOperation.newDelete(CC.Data.CONTENT_URI).withSelection("${CC.Data.RAW_CONTACT_ID}=? AND ${CC.Data.MIMETYPE} IN (${editableMimes.joinToString(",") { "?" }})",arrayOf(existingRawId.toString(),*editableMimes.toTypedArray())).build()
        }
        fun row(mime: String, values: ContentValues) {
            val builder=ContentProviderOperation.newInsert(CC.Data.CONTENT_URI).withValue(CC.Data.MIMETYPE,mime).withValues(values)
            if(existingRawId==null) builder.withValueBackReference(CC.Data.RAW_CONTACT_ID,0) else builder.withValue(CC.Data.RAW_CONTACT_ID,existingRawId)
            ops+=builder.build()
        }
        row(StructuredName.CONTENT_ITEM_TYPE, ContentValues().apply { put(StructuredName.GIVEN_NAME, first); put(StructuredName.MIDDLE_NAME,middle); put(StructuredName.FAMILY_NAME,last); if(display.isNotBlank()) put(StructuredName.DISPLAY_NAME,display) })
        fields.filter { it.value.isNotBlank() }.forEach { f ->
            require(f.value.length <= 16384)
            require(f.mime in editableMimes && f.mime !in listOf(Photo.CONTENT_ITEM_TYPE,StructuredName.CONTENT_ITEM_TYPE))
            row(f.mime, ContentValues().apply { put(CC.Data.DATA1, f.value)
                when (f.mime) {
                    Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE -> { put(CC.Data.DATA2,f.type); if(f.type==0) put(CC.Data.DATA3,f.label.ifBlank { "Other" }) }
                    Event.CONTENT_ITEM_TYPE -> { put(Event.TYPE, if(f.type==0 && f.label.isBlank()) Event.TYPE_BIRTHDAY else f.type); if(f.type==0 && f.label.isNotBlank()) put(Event.LABEL,f.label) }
                    Organization.CONTENT_ITEM_TYPE -> put(Organization.TITLE, f.extra)
                }
            })
        }
        photo?.let { require(it.size <= 512*1024); row(Photo.CONTENT_ITEM_TYPE, ContentValues().apply { put(Photo.PHOTO,it) }) }
        val result = resolver.applyBatch(CC.AUTHORITY,ops)
        val rawId = existingRawId ?: ContentUris.parseId(result[0].uri!!)
        val id = resolver.query(ContentUris.withAppendedId(CC.RawContacts.CONTENT_URI,rawId),arrayOf(CC.RawContacts.CONTACT_ID),null,null,null)?.use { if(it.moveToFirst()) it.getLong(0) else null } ?: rawId
        if(existingRawId==null) events.emit("CONTACT_CREATED",JSONObject().put("id",id)); id
    }
    fun editIntent(id: Long) = Intent(Intent.ACTION_EDIT,ContentUris.withAppendedId(CC.Contacts.CONTENT_URI,id)).putExtra("finishActivityOnSaveCompleted",true)
    fun insertIntent(number: String = "") = Intent(Intent.ACTION_INSERT,CC.Contacts.CONTENT_URI).putExtra(CC.Intents.Insert.PHONE,number).putExtra("finishActivityOnSaveCompleted",true)
}
