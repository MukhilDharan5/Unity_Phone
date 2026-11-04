package org.unityconnect.phone

import android.app.Application
import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.unityconnect.phone.contacts.ContactsRepository
import org.unityconnect.phone.history.CallLogRepository
import org.unityconnect.phone.core.SettingsStore
import org.unityconnect.phone.integration.EventHub
import org.unityconnect.phone.telecom.CallRepository
import org.unityconnect.phone.telecom.SimManager

class PhoneApplication : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val events = EventHub()
    val integrationClients = MutableStateFlow(0)
    val settings by lazy { SettingsStore(this) }
    val preferences by lazy { settings.flow.stateIn(scope, SharingStarted.Eagerly, org.unityconnect.phone.core.PhoneSettings(loaded=false)) }
    val contacts by lazy { ContactsRepository(this, events) }
    val history by lazy { CallLogRepository(this, events) }
    val sims by lazy { SimManager(this) }
    val calls by lazy { CallRepository(this) }
    override fun onCreate() { super.onCreate(); preferences }
    override fun onTerminate() { scope.cancel(); super.onTerminate() }
}
val Context.phone get() = applicationContext as PhoneApplication
