package org.unityconnect.phone.core

data class ContactSummary(val id: Long, val lookup: String, val name: String, val photo: String?, val starred: Boolean, val number: String = "")
data class ContactField(val mime: String, val value: String, val label: String = "", val extra: String = "", val type: Int = 0)
data class LocalContactDraft(val rawId: Long, val first: String, val middle: String, val last: String, val display: String, val fields: List<ContactField>, val photo: ByteArray?)
data class RawSource(val id: Long, val account: String, val type: String?, val writable: Boolean, val writableKnown: Boolean = true)
data class ContactGroup(val id: Long, val title: String, val readOnly: Boolean, val member: Boolean)
data class ContactDetail(val summary: ContactSummary, val fields: List<ContactField>, val sources: List<RawSource>, val groups: List<String>) {
    val phones get() = fields.filter { it.mime == "vnd.android.cursor.item/phone_v2" }
}
data class RecentCall(val id: Long, val number: String, val name: String, val date: Long, val duration: Long, val type: Int, val accountId: String, val accountComponent: String, val presentation: Int)
data class Page<T>(val items: List<T>, val next: Int?)
data class AudioEndpoint(val id: String, val name: String, val type: Int)
data class SimAccount(val id: String, val label: String, val address: String, val enabled: Boolean)
data class CallInfo(
    val id: String, val state: Int, val number: String, val name: String, val photo: String?,
    val accountId: String, val simLabel: String, val connectedAt: Long, val capabilities: Int,
    val parent: String?, val children: List<String>, val conferenceable: List<String>,
    val conference: Boolean, val direction: Int, val disconnectReason: String,
    val accountChoices: List<String> = emptyList()
)
data class CallSnapshot(val calls: List<CallInfo> = emptyList(), val muted: Boolean = false,
    val endpoints: List<AudioEndpoint> = emptyList(), val endpoint: String? = null,
    val canAddCall: Boolean = false, val error: String? = null)

object InputRules {
    fun envelope(raw: String, maxBytes: Int = 16384) {
        require(raw.toByteArray(Charsets.UTF_8).size<=maxBytes) { "Request too large" }
        require(raw.trim().let { it.startsWith('{') && it.endsWith('}') }) { "Request must be a JSON object" }
        var depth=0; var quoted=false; var escaped=false
        raw.forEach { c ->
            if(quoted) { if(escaped) escaped=false else if(c=='\\') escaped=true else if(c=='"') quoted=false }
            else when(c) { '"'->quoted=true; '{','['->{ depth++; require(depth<=16) { "Request nesting is too deep" } }; '}',']'->{ depth--; require(depth>=0) { "Malformed request" } } }
        }
        require(depth==0 && !quoted) { "Malformed request" }
    }
    fun number(raw: String, remote: Boolean = false): String {
        require(raw.length in 1..128 && raw.none { it.isISOControl() }) { "Enter a phone number" }
        require(raw.all { it in "0123456789+*#,; -()." }) { "Unsupported phone number characters" }
        val value = raw.filterNot { it in " -()." }
        require(value.any { it.isDigit() } && value.count { it == '+' } <= 1 && ('+' !in value || value.startsWith('+'))) { "Invalid phone number" }
        if (remote) require(value.none { it in "*#,;" }) { "Remote service codes and post-dial sequences are disabled" }
        return value
    }
    fun page(offset: Int, limit: Int) { require(offset in 0..100000 && limit in 1..100) { "Invalid page (maximum 100)" } }
    fun query(query: String): String { require(query.length <= 256 && query.none { it.isISOControl() }) { "Invalid search" }; return query.trim() }
    fun digit(value: String): Char { require(value.length == 1 && value[0] in "0123456789*#ABCD") { "Invalid DTMF digit" }; return value[0] }
    fun fingerprint(value: String) = value.lowercase().replace(":", "").also { require(it.matches(Regex("[a-f0-9]{64}"))) }
}
