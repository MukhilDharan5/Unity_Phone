package org.unityconnect.phone

import android.Manifest
import android.app.Application
import android.content.*
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.content.pm.ProviderInfo
import android.provider.ContactsContract as CC
import android.provider.ContactsContract.CommonDataKinds.*
import android.provider.CallLog.Calls
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.unityconnect.phone.contacts.ContactsRepository
import org.unityconnect.phone.history.CallLogRepository
import org.unityconnect.phone.core.*
import org.unityconnect.phone.integration.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], application=Application::class)
class ProviderRepositoryTest {
    private lateinit var app: Application
    private lateinit var contacts: ContactsRepository
    private lateinit var history: CallLogRepository
    private lateinit var provider: FixtureProvider
    @Before fun setup() {
        app=RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS,Manifest.permission.WRITE_CONTACTS,Manifest.permission.READ_CALL_LOG)
        provider=FixtureProvider()
        provider.attachInfo(app,ProviderInfo().apply { authority=CC.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(CC.AUTHORITY,provider)
        ShadowContentResolver.registerProviderInternal(Calls.CONTENT_URI.authority!!,provider)
        contacts=ContactsRepository(app,EventHub()); history=CallLogRepository(app,EventHub())
    }
    @Test fun contactPagingIsStableAndBounded() = runBlocking {
        provider.rows=(1..4).map { mapOf(CC.Contacts._ID to it.toLong(),CC.Contacts.LOOKUP_KEY to "lookup$it",CC.Contacts.DISPLAY_NAME_PRIMARY to "Person $it",CC.Contacts.STARRED to 0) }
        val first=contacts.list(limit=2)
        assertEquals(listOf(1L,2L),first.items.map { it.id }); assertEquals(2,first.next)
        val next=contacts.list(offset=2,limit=2)
        assertEquals(listOf(3L,4L),next.items.map { it.id }); assertNull(next.next)
        assertTrue(provider.sorts.any { it.contains("COLLATE LOCALIZED") })
    }
    @Test fun permissionRevocationDoesNotReturnCachedContacts() = runBlocking {
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        assertFailure { contacts.list() }
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.READ_CALL_LOG)
        assertFailure { history.list() }
    }
    @Test fun phoneSearchDeduplicatesContactsBeforeApplyingPageOffsets() = runBlocking {
        provider.rows=listOf(1,1,2,2,3).map { mapOf(Phone.CONTACT_ID to it.toLong(),CC.Contacts.LOOKUP_KEY to "key$it",CC.Contacts.DISPLAY_NAME_PRIMARY to "Person $it",CC.Contacts.STARRED to 1) }
        val first=contacts.list(query="123",favorites=true,limit=2)
        assertEquals(listOf(1L,2L),first.items.map { it.id }); assertEquals(2,first.next)
        val next=contacts.list(query="123",favorites=true,offset=2,limit=2)
        assertEquals(listOf(3L),next.items.map { it.id }); assertNull(next.next)
        assertTrue(provider.queries.filter { it.first.path!!.contains("filter") }.all { it.second=="${CC.Contacts.STARRED}=1" && it.third!!.contains("${Phone.CONTACT_ID} ASC") })
    }
    @Test fun restrictedCallHistoryNeverExposesCachedCallerMetadata() = runBlocking {
        provider.rows=listOf(mapOf(Calls._ID to 9L,Calls.NUMBER to "15550123",Calls.CACHED_NAME to "Hidden contact",Calls.NUMBER_PRESENTATION to android.telecom.TelecomManager.PRESENTATION_RESTRICTED))
        val call=history.list().items.single()
        assertEquals("",call.number); assertEquals("",call.name)
        assertEquals("",Wire.recent(call).getString("number"))
    }
    @Test fun oversizedLocalDraftFailsBeforeAnyProviderMutation() = runBlocking {
        val fields=List(5) { ContactField(Note.CONTENT_ITEM_TYPE,"x".repeat(16384)) }
        var rejected=false
        try { contacts.createLocal("Name","","","",fields,null) } catch(e: IllegalArgumentException) { rejected=true }
        assertTrue(rejected); assertTrue(provider.inserted.isEmpty()); assertTrue(provider.deleted.isEmpty())
    }
    @Test fun localInsertUsesAtomicBatchAndTypedFields() = runBlocking {
        val id=contacts.createLocal("Ada","M","Lovelace","Ada",listOf(ContactField(Phone.CONTENT_ITEM_TYPE,"+44123","Work"),ContactField(Email.CONTENT_ITEM_TYPE,"ada@example.org","Home"),ContactField(Organization.CONTENT_ITEM_TYPE,"Analytical Engines",extra="Engineer")),byteArrayOf(1,2,3))
        assertEquals(7L,id)
        assertEquals(CC.RawContacts.CONTENT_URI,provider.inserted.first().first)
        val data=provider.inserted.drop(1).map { it.second }
        assertTrue(data.all { it.getAsLong(CC.Data.RAW_CONTACT_ID)==7L })
        assertEquals("M",data.first().getAsString(StructuredName.MIDDLE_NAME))
        assertTrue(data.any { it.getAsString(CC.Data.MIMETYPE)==Organization.CONTENT_ITEM_TYPE && it.getAsString(Organization.TITLE)=="Engineer" })
        assertTrue(data.any { it.getAsByteArray(Photo.PHOTO)?.contentEquals(byteArrayOf(1,2,3))==true })
    }
    @Test fun starredMutationUsesProviderAndMissingPermissionFails() = runBlocking {
        contacts.star(9,true)
        assertEquals(1,provider.updated!!.getAsInteger(CC.Contacts.STARRED))
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.WRITE_CONTACTS)
        assertFailure { contacts.star(9,false) }
    }
    @Test fun localEditOnlyReplacesSupportedRowsForItsOwnRawContact() = runBlocking {
        provider.rows=listOf(mapOf(CC.RawContacts.ACCOUNT_TYPE to null,CC.RawContacts.RAW_CONTACT_IS_READ_ONLY to 0))
        val id=contacts.updateLocal(7,"Ada","","Byron","Ada Byron",listOf(ContactField(Phone.CONTENT_ITEM_TYPE,"123","Home")),null)
        assertEquals(7L,id)
        val deletion=provider.deleted.single()
        assertEquals(CC.Data.CONTENT_URI,deletion.first)
        assertTrue(deletion.second!!.contains("${CC.Data.RAW_CONTACT_ID}=?"))
        assertEquals("7",deletion.third!![0])
        assertFalse(deletion.third!!.contains(GroupMembership.CONTENT_ITEM_TYPE))
        assertTrue(provider.inserted.all { it.second.getAsLong(CC.Data.RAW_CONTACT_ID)==7L })
        assertTrue(provider.inserted.none { it.first==CC.RawContacts.CONTENT_URI })
    }
    @Test fun unsupportedReadOnlyColumnStillOpensTheCardWithoutAssumingWriteAccess() = runBlocking {
        provider.readOnlyFailure=IllegalArgumentException("Invalid column raw_contact_is_read_only")
        provider.rows=listOf(mapOf(CC.Contacts._ID to 7L,CC.Contacts.DISPLAY_NAME_PRIMARY to "Ada",CC.RawContacts.ACCOUNT_NAME to "Account",CC.RawContacts.ACCOUNT_TYPE to "example",CC.Data.MIMETYPE to Phone.CONTENT_ITEM_TYPE,CC.Data.DATA1 to "123"))
        val card=contacts.detail(7)!!
        assertEquals("Ada",card.summary.name);assertEquals("123",card.phones.single().value)
        assertFalse(card.sources.single().writable);assertFalse(card.sources.single().writableKnown)
        assertFalse(Wire.detail(card).getJSONArray("accounts").getJSONObject(0).getBoolean("writableKnown"))
        assertFailure { contacts.aggregate(7,8,true) };assertFailure { contacts.updateLocal(7,"Ada","","","Ada",emptyList(),null) };assertFailure { contacts.delete(7) }
        assertNull(provider.updated);assertTrue(provider.deleted.isEmpty());assertTrue(provider.inserted.isEmpty())
        assertEquals(1,provider.projections.count { CC.RawContacts.RAW_CONTACT_IS_READ_ONLY in it })
    }
    @Test fun supportedReadOnlyFlagIsStillEnforced() = runBlocking {
        provider.rows=listOf(mapOf(CC.Contacts._ID to 7L,CC.Contacts.DISPLAY_NAME_PRIMARY to "Ada",CC.RawContacts.RAW_CONTACT_IS_READ_ONLY to 1))
        val card=contacts.detail(7)!!;assertTrue(card.sources.single().writableKnown);assertFalse(card.sources.single().writable)
        assertFailure { contacts.delete(7) };assertTrue(provider.deleted.isEmpty())
    }
    @Test fun projectionCompatibilityDoesNotSwallowProviderPermissionFailures() = runBlocking {
        provider.readOnlyFailure=SecurityException("Contact access revoked")
        provider.rows=listOf(mapOf(CC.Contacts._ID to 7L,CC.Contacts.DISPLAY_NAME_PRIMARY to "Ada"))
        try { contacts.detail(7);fail("Provider permission failure must propagate") } catch(expected: SecurityException) { assertEquals("Contact access revoked",expected.message) }
        assertFalse(provider.projections.any { it==listOf(CC.RawContacts._ID,CC.RawContacts.ACCOUNT_NAME,CC.RawContacts.ACCOUNT_TYPE) })
    }
    @Test fun missedCallQueryHasFilterAndDeterministicOrder() = runBlocking {
        provider.rows=listOf(mapOf(Calls._ID to 8L,Calls.NUMBER to "123",Calls.CACHED_NAME to "Name",Calls.DATE to 100L,Calls.DURATION to 12L,Calls.TYPE to Calls.MISSED_TYPE,Calls.NUMBER_PRESENTATION to 1))
        val page=history.list(missed=true)
        assertEquals(1,page.items.size); assertEquals(12L,page.items[0].duration)
        assertEquals("${Calls.TYPE}=?",provider.selection)
        assertArrayEquals(arrayOf(Calls.MISSED_TYPE.toString()),provider.args)
        assertEquals("${Calls.DATE} DESC, ${Calls._ID} DESC",provider.sort)
    }
    @Test fun wireUsesPrimitiveVersionedPayloads() {
        val payload=Wire.snapshot(CallSnapshot())
        assertEquals("android_telecom",payload.getString("backend")); assertEquals(0,payload.getJSONArray("calls").length())
        val page=Wire.page(Page(emptyList<ContactSummary>(),null),Wire::contact)
        assertTrue(page.isNull("nextOffset"))
    }
    private suspend fun assertFailure(action: suspend ()->Any?) { var failed=false; try { action() } catch(e: IllegalStateException) { failed=true }; assertTrue(failed) }
}

class FixtureProvider : ContentProvider() {
    var rows: List<Map<String,Any?>> = emptyList()
    var readOnlyFailure: RuntimeException?=null
    val projections=mutableListOf<List<String>>()
    var sort: String?=null; var selection: String?=null; var args: Array<out String>?=null
    val sorts=mutableListOf<String>()
    val queries=mutableListOf<Triple<Uri,String?,String?>>()
    var updated: ContentValues?=null
    val inserted=mutableListOf<Pair<Uri,ContentValues>>()
    val deleted=mutableListOf<Triple<Uri,String?,Array<out String>?>>()
    override fun onCreate()=true
    override fun getType(uri: Uri)="vnd.android.cursor.dir/contact"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        sort=sortOrder; sortOrder?.let(sorts::add); this.selection=selection; args=selectionArgs
        queries+=Triple(uri,selection,sortOrder)
        val cols=projection ?: emptyArray()
        projections+=cols.toList()
        if(CC.RawContacts.RAW_CONTACT_IS_READ_ONLY in cols) readOnlyFailure?.let { throw it }
        val cursor=MatrixCursor(cols)
        if(uri.path?.contains("raw_contacts/")==true && cols.contentEquals(arrayOf(CC.RawContacts.CONTACT_ID))) cursor.addRow(arrayOf(7L))
        else rows.forEach { row -> cursor.addRow(cols.map { row[it] }.toTypedArray()) }
        return cursor
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri { inserted+=uri to ContentValues(values); return ContentUris.withAppendedId(uri,7) }
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int { updated=ContentValues(values); return 1 }
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int { deleted+=Triple(uri,selection,selectionArgs); return 1 }
}
