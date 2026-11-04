package org.unityconnect.phone.integration

import org.json.JSONArray
import org.json.JSONObject
import org.unityconnect.phone.core.*
import org.unityconnect.phone.telecom.CallPolicy

object Wire {
    const val VERSION=1
    fun contact(c: ContactSummary) = JSONObject().put("id",c.id.toString()).put("lookupKey",c.lookup).put("name",c.name.take(256)).put("photoUri",c.photo).put("starred",c.starred).put("number",c.number.take(128))
    fun detail(c: ContactDetail) = contact(c.summary).put("fields",JSONArray(c.fields.take(100).map { f -> JSONObject().put("mime",f.mime).put("value",f.value.take(1024)).put("label",f.label.take(128)).put("extra",f.extra.take(128)).put("type",f.type) }))
        .put("accounts",JSONArray(c.sources.map { JSONObject().put("rawId",it.id.toString()).put("account",it.account).put("type",it.type).put("writable",it.writable).put("writableKnown",it.writableKnown) })).put("groups",JSONArray(c.groups))
    fun endpoint(a: AudioEndpoint) = JSONObject().put("id",a.id).put("name",a.name).put("type",a.type)
    fun call(c: CallInfo) = JSONObject().put("id",c.id).put("state",c.state).put("status",CallPolicy.stateName(c.state)).put("number",c.number.take(128))
        .put("name",c.name.take(256)).put("photoUri",c.photo).put("direction",c.direction).put("capabilities",c.capabilities)
        .put("simId",c.accountId).put("simLabel",c.simLabel).put("connectedAt",c.connectedAt)
        .put("parentId",c.parent).put("children",JSONArray(c.children)).put("conferenceable",JSONArray(c.conferenceable)).put("conference",c.conference)
        .put("canHold",CallPolicy.can(c,"hold")).put("canResume",CallPolicy.can(c,"resume")).put("canMerge",CallPolicy.can(c,"merge")).put("canSplit",CallPolicy.can(c,"split"))
        .put("canAnswer",CallPolicy.can(c,"answer")).put("canEnd",CallPolicy.can(c,"end")).put("canSwap",CallPolicy.can(c,"swapConference")).put("accountChoices",JSONArray(c.accountChoices)).put("disconnectReason",c.disconnectReason)
    fun snapshot(s: CallSnapshot) = JSONObject().put("apiVersion",2).put("backend","android_telecom").put("calls",JSONArray(s.calls.map(::call))).put("muted",s.muted)
        .put("endpoints",JSONArray(s.endpoints.map(::endpoint))).put("currentEndpointId",s.endpoint).put("canAddCall",s.canAddCall).put("error",s.error)
    fun recent(c: RecentCall) = JSONObject().put("id",c.id.toString()).put("number",c.number.take(128)).put("name",c.name.take(256)).put("timestamp",c.date)
        .put("duration",c.duration).put("type",c.type).put("simId",c.accountComponent+"|"+c.accountId).put("presentation",c.presentation)
    fun <T> page(page: Page<T>, convert: (T)->JSONObject) = JSONObject().put("items",JSONArray(page.items.map(convert))).put("nextOffset",page.next ?: JSONObject.NULL)
}
