package org.unityconnect.phone.core

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.*
import org.json.JSONObject

private val Context.preferences by preferencesDataStore("phone_settings")
data class PhoneSettings(val theme: String = "system", val dynamic: Boolean = true, val defaultSim: String = "",
    val showNumbers: Boolean = true, val integration: Boolean = false, val speedDials: Map<String,String> = emptyMap(), val loaded: Boolean = true)
class SettingsStore(private val context: Context) {
    private val theme = stringPreferencesKey("theme")
    private val dynamic = booleanPreferencesKey("dynamic")
    private val sim = stringPreferencesKey("sim")
    private val numbers = booleanPreferencesKey("numbers")
    private val integration = booleanPreferencesKey("integration")
    private val speed = stringPreferencesKey("speed")
    val flow = context.preferences.data.catch { if (it is java.io.IOException) emit(emptyPreferences()) else throw it }.map { p ->
        val json = runCatching { JSONObject(p[speed] ?: "{}") }.getOrDefault(JSONObject())
        PhoneSettings(p[theme] ?: "system", p[dynamic] ?: true, p[sim] ?: "", p[numbers] ?: true, p[integration] ?: false,
            json.keys().asSequence().associateWith { json.getString(it) })
    }
    suspend fun theme(value: String) { require(value in listOf("system","light","dark")); context.preferences.edit { it[theme] = value } }
    suspend fun dynamic(value: Boolean) { context.preferences.edit { it[dynamic] = value } }
    suspend fun sim(value: String) { context.preferences.edit { it[sim] = value } }
    suspend fun numbers(value: Boolean) { context.preferences.edit { it[numbers] = value } }
    suspend fun integration(value: Boolean) { context.preferences.edit { it[integration] = value } }
    suspend fun speed(key: String, number: String?) {
        require(key in ('2'..'9').map { it.toString() })
        context.preferences.edit { p ->
            val json = JSONObject(p[speed] ?: "{}")
            if (number == null) json.remove(key) else json.put(key, InputRules.number(number))
            p[speed] = json.toString()
        }
    }
}
