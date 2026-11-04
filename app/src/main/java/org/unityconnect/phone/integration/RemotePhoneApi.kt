package org.unityconnect.phone.integration

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.ContactsContract as CC
import android.util.Base64
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.unityconnect.phone.core.*
import org.unityconnect.phone.phone
import java.io.ByteArrayOutputStream

/** Provider operations stay in Phone. Unity only transports this bounded API. */
class RemotePhoneApi(private val context: android.content.Context) {
    companion object {
        val methods=setOf("getPhoneSettings","setPhoneSettings","getContactDraft","saveContact","setContactFavorite","deleteContact","linkContacts","getContactGroups","setContactGroup","createContactGroup","deleteRecentCall","clearRecentCalls","getContactPhoto","getCallPhoto","exportContact","editContactOnPhone","openPhoneSettings","composeSms")
    }
    private val app get()=context.phone
    private fun id(a: JSONObject, key: String)=a.getString(key).toLong().also { require(it>0) { "Invalid $key" } }
    private suspend fun source(a: JSONObject): RawSource {
        val contact=app.contacts.detail(id(a,"contactId")) ?: error("Contact no longer exists")
        return contact.sources.firstOrNull { it.id==id(a,"rawId") } ?: error("Contact source no longer exists")
    }
    private fun fields(a: JSONObject): List<ContactField> {
        val items=a.getJSONArray("fields"); require(items.length()<=50)
        return (0 until items.length()).map { items.getJSONObject(it).let { f -> ContactField(f.getString("mime"),f.getString("value"),f.optString("label"),f.optString("extra"),f.optInt("type")) } }
    }
    private fun field(f: ContactField)=JSONObject().put("mime",f.mime).put("value",f.value).put("label",f.label).put("extra",f.extra).put("type",f.type)
    private fun bounded(stream: java.io.InputStream, limit: Int): ByteArray {
        val output=ByteArrayOutputStream(); val buffer=ByteArray(8192)
        while(true) { val count=stream.read(buffer,0,minOf(buffer.size,limit+1-output.size())); if(count<0) break; output.write(buffer,0,count); require(output.size()<=limit) { "Contact data too large" } }
        return output.toByteArray()
    }
    private fun photo(bytes: ByteArray): String {
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }; BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        require(bounds.outWidth>0 && bounds.outHeight>0) { "Invalid contact photo" }
        var sample=1; while(maxOf(bounds.outWidth,bounds.outHeight)/sample>320) sample*=2
        val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply { inSampleSize=sample }) ?: error("Invalid photo")
        return try { ByteArrayOutputStream().use { output -> bitmap.compress(Bitmap.CompressFormat.JPEG,80,output); val result=output.toByteArray(); require(result.size<=96*1024) { "Photo too large" }; Base64.encodeToString(result,Base64.NO_WRAP) } } finally { bitmap.recycle() }
    }
    suspend fun execute(method: String,a: JSONObject): Any? = when(method) {
        "getPhoneSettings" -> app.preferences.value.let { s -> JSONObject().put("theme",s.theme).put("dynamic",s.dynamic).put("showNumbers",s.showNumbers).put("defaultSim",s.defaultSim).put("speedDials",JSONObject(s.speedDials)).put("integration",s.integration).put("defaultPhone",context.isDialer()).put("permissions",JSONObject().apply {
            mapOf("contacts" to Manifest.permission.READ_CONTACTS,"editContacts" to Manifest.permission.WRITE_CONTACTS,"history" to Manifest.permission.READ_CALL_LOG,"editHistory" to Manifest.permission.WRITE_CALL_LOG).forEach { (k,p) -> put(k,context.granted(p)) }
        }) }
        "setPhoneSettings" -> {
            require(a.keys().asSequence().all { it in setOf("theme","dynamic","showNumbers","defaultSim","speedDials") }) { "Unknown phone setting" }
            a.optString("theme").takeIf { it.isNotEmpty() }?.let { app.settings.theme(it) }
            if(a.has("dynamic")) app.settings.dynamic(a.getBoolean("dynamic"))
            if(a.has("showNumbers")) app.settings.numbers(a.getBoolean("showNumbers"))
            if(a.has("defaultSim")) { val sim=a.getString("defaultSim"); require(sim.isEmpty() || app.sims.accounts().any { it.id==sim }) { "SIM unavailable" }; app.settings.sim(sim) }
            a.optJSONObject("speedDials")?.let { speed -> speed.keys().asSequence().toList().forEach { key -> app.settings.speed(key,if(speed.isNull(key)) null else speed.getString(key)) } }
            JSONObject().put("submitted",true)
        }
        "getContactDraft" -> app.contacts.localDraft(id(a,"contactId")).let { d -> JSONObject().put("rawId",d.rawId.toString()).put("first",d.first).put("middle",d.middle).put("last",d.last).put("display",d.display).put("fields",JSONArray(d.fields.map(::field))).put("hasPhoto",d.photo!=null) }
        "saveContact" -> {
            val existing=if(a.has("contactId")) app.contacts.localDraft(id(a,"contactId")) else null
            val mode=a.optString("photoMode","keep"); require(mode in setOf("keep","replace","remove"))
            val bytes=when(mode) { "remove" -> null; "replace" -> Base64.decode(a.getString("photo"),Base64.DEFAULT).also { require(it.size<=96*1024); photo(it) }; else -> existing?.photo }
            val saved=if(existing==null) app.contacts.createLocal(a.optString("first"),a.optString("middle"),a.optString("last"),a.optString("display"),fields(a),bytes)
            else app.contacts.updateLocal(existing.rawId,a.optString("first"),a.optString("middle"),a.optString("last"),a.optString("display"),fields(a),bytes)
            JSONObject().put("contactId",saved.toString())
        }
        "setContactFavorite" -> { app.contacts.star(id(a,"contactId"),a.getBoolean("starred")); JSONObject().put("submitted",true) }
        "deleteContact" -> { app.contacts.delete(id(a,"contactId")); JSONObject().put("submitted",true) }
        "linkContacts" -> { val first=source(a); val target=app.contacts.detail(id(a,"otherContactId")) ?: error("Contact no longer exists"); val second=target.sources.firstOrNull { it.id==id(a,"otherRawId") } ?: error("Contact source unavailable"); app.contacts.aggregate(first.id,second.id,a.getBoolean("together")); JSONObject().put("submitted",true) }
        "getContactGroups" -> JSONArray(app.contacts.groups(source(a)).map { g -> JSONObject().put("id",g.id.toString()).put("title",g.title).put("readOnly",g.readOnly).put("member",g.member) })
        "setContactGroup" -> { app.contacts.membership(source(a),id(a,"groupId"),a.getBoolean("enabled")); JSONObject().put("submitted",true) }
        "createContactGroup" -> { val s=source(a); check(s.type==null && s.writable); val group=app.contacts.createLocalGroup(a.getString("title")); app.contacts.membership(s,group,true); JSONObject().put("groupId",group.toString()) }
        "deleteRecentCall" -> { app.history.delete(id(a,"recentId")); JSONObject().put("submitted",true) }
        "clearRecentCalls" -> { check(a.getBoolean("confirmed")); app.history.delete(null); JSONObject().put("submitted",true) }
        "getContactPhoto" -> withContext(Dispatchers.IO) {
            val c=app.contacts.detail(id(a,"contactId")) ?: error("Contact no longer exists")
            val uri=c.summary.photo
            if(uri==null) JSONObject() else context.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { stream ->
                val bytes=bounded(stream,512*1024); require(bytes.size<=512*1024); JSONObject().put("photo",photo(bytes))
            } ?: JSONObject()
        }
        "getCallPhoto" -> withContext(Dispatchers.IO) {
            val call=app.calls.state.value.calls.firstOrNull { it.id==a.getString("callId") } ?: error("Call no longer exists")
            val uri=call.photo
            if(uri==null) JSONObject() else context.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { stream -> JSONObject().put("photo",photo(bounded(stream,512*1024))) } ?: JSONObject()
        }
        "exportContact" -> withContext(Dispatchers.IO) {
            val c=app.contacts.detail(id(a,"contactId")) ?: error("Contact no longer exists")
            val uri=android.net.Uri.withAppendedPath(CC.Contacts.CONTENT_VCARD_URI,c.summary.lookup)
            context.contentResolver.openInputStream(uri)?.use { stream -> val bytes=bounded(stream,150*1024); require(bytes.size<=150*1024) { "Share this large contact on the phone" }; JSONObject().put("vcard",Base64.encodeToString(bytes,Base64.NO_WRAP)) } ?: error("Contact cannot be exported")
        }
        "editContactOnPhone" -> { val i=if(a.has("contactId")) app.contacts.editIntent(id(a,"contactId")) else app.contacts.insertIntent(a.optString("number")); context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); JSONObject().put("submitted",true) }
        "openPhoneSettings" -> { context.startActivity(Intent(context,org.unityconnect.phone.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); JSONObject().put("submitted",true) }
        "composeSms" -> { val number=InputRules.number(a.getString("number")); context.startActivity(Intent(Intent.ACTION_SENDTO,android.net.Uri.fromParts("smsto",number,null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); JSONObject().put("submitted",true) }
        else -> error("Unknown phone method")
    }
}
