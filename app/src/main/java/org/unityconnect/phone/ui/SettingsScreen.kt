package org.unityconnect.phone.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.unityconnect.phone.BuildConfig
import org.unityconnect.phone.core.*
import org.unityconnect.phone.notifications.CallNotifications

@Composable
fun SettingsScreen(vm: PhoneViewModel, role: ()->Unit, permissions: ()->Unit, dial: (String)->Unit) {
    val context=LocalContext.current
    val settings by vm.phone.preferences.collectAsStateWithLifecycle()
    val clients by vm.phone.integrationClients.collectAsStateWithLifecycle()
    var licensesOpen by remember { mutableStateOf(false) }
    var speedOpen by remember { mutableStateOf(false) }
    fun launch(intent: Intent) { runCatching { context.startActivity(intent) }.onFailure { vm.message.value=it.message ?: "Settings unavailable" } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("Appearance",style=MaterialTheme.typography.titleMedium)
        GroupCard {
            Row(Modifier.padding(12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) { listOf("system","light","dark").forEach { theme -> FilterChip(selected=settings.theme==theme,onClick={ vm.action { vm.phone.settings.theme(theme) } },label={ Text(theme.replaceFirstChar { it.uppercase() }) }) } }
            ActionRow("System accent",trailing={ Switch(settings.dynamic,{ vm.action { vm.phone.settings.dynamic(it) } }) })
            ActionRow("Caller numbers",trailing={ Switch(settings.showNumbers,{ vm.action { vm.phone.settings.numbers(it) } }) })
        }
        Text("Calling",style=MaterialTheme.typography.titleMedium)
        GroupCard {
            ActionRow("Default Phone app",if(context.isDialer()) "Unity Phone" else "Choose app",role)
            ActionRow("SIM")
            RadioRow("Default",settings.defaultSim.isBlank()) { vm.action { vm.phone.settings.sim("") } }
            vm.phone.sims.accounts().forEach { account -> RadioRow(account.label,settings.defaultSim==account.id) { vm.action { vm.phone.settings.sim(account.id) } } }
            if(settings.defaultSim.isNotBlank() && vm.phone.sims.accounts().none { it.id==settings.defaultSim }) ActionRow("Saved SIM unavailable","Select another account or Android default")
        }
        Text("Permissions",style=MaterialTheme.typography.titleMedium)
        GroupCard {
            ActionRow("Allow access","Calls, contacts, history, notifications and Bluetooth",permissions)
            ActionRow("App permissions",action={ launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,"package:${context.packageName}".toUri())) })
            listOf("incoming" to "Incoming calls","active" to "Active calls","missed" to "Missed calls").forEach { (id,title) -> ActionRow(title,action={ CallNotifications(context); launch(CallNotifications.settings(context,id)) }) }
            if(Build.VERSION.SDK_INT>=34) ActionRow("Lock-screen alerts",action={ launch(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,"package:${context.packageName}".toUri())) })
        }
        GroupCard { ActionRow("Speed dial",action={ speedOpen=!speedOpen },trailing={ PhoneIcon(if(speedOpen) "down" else "outgoing",tint=MaterialTheme.colorScheme.primary) }) }
        if(speedOpen) SpeedDialSettings(vm,settings.speedDials,dial)
        Text("Unity",style=MaterialTheme.typography.titleMedium)
        GroupCard {
            ActionRow("Share with Unity","Calls, contacts and history",trailing={ Switch(settings.integration,{ vm.action { vm.phone.settings.integration(it) } }) })
            ActionRow(if(!settings.integration) "Sharing off" else if(clients>0) "Connected" else "Waiting for Unity")
        }
        Text("About",style=MaterialTheme.typography.titleMedium)
        GroupCard {
            ActionRow("On-device data","Shared only when you allow Unity access")
            ActionRow("Unity Phone",BuildConfig.VERSION_NAME)
            ActionRow("Open-source notices",action={ licensesOpen=true })
            ActionRow("Emergency calls","Handled by Android’s emergency dialer")
            
        }
        Spacer(Modifier.height(24.dp))
    }
    if(licensesOpen) {
        val text by produceState("Loading notices…") {
            value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { listOf("NOTICE.txt","runtime-licenses.csv","APACHE-2.0.txt","Protobuf-BSD-3-Clause.txt").joinToString("\n\n") { name ->
                    context.assets.open("licenses/$name").bufferedReader().use { it.readText() }
                } }.getOrElse { "Notices are unavailable. See docs/DEPENDENCIES.md in the project source." }
            }
        }
        AlertDialog(onDismissRequest={ licensesOpen=false },title={ Text("Open-source notices") },text={ androidx.compose.foundation.text.selection.SelectionContainer { Text(text,modifier=Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),style=MaterialTheme.typography.bodySmall) } },confirmButton={ TextButton(onClick={ licensesOpen=false }) { Text("Close") } })
    }
}
@Composable
private fun RadioRow(title: String, selected: Boolean, action: ()->Unit) { ActionRow(title,action=action,trailing={ RadioButton(selected,onClick=action) }) }

@Composable
fun SpeedDialSettings(vm: PhoneViewModel, speed: Map<String,String>, dial: (String)->Unit) {
    var editing by remember { mutableStateOf<String?>(null) }
    var value by remember { mutableStateOf("") }
    GroupCard {
        ActionRow("Speed dial")
        ('2'..'9').forEach { digit -> val key=digit.toString(); ActionRow("$key · ${speed[key] ?: "Add number"}",action={ editing=key; value=speed[key].orEmpty() },trailing={ if(speed[key]!=null) TextButton(onClick={ dial(speed.getValue(key)) }) { Text("Call") } }) }
    }
    editing?.let { key -> AlertDialog(onDismissRequest={ editing=null },title={ Text("Speed dial $key") },text={ OutlinedTextField(value,{ value=it },label={ Text("Phone number (empty to remove)") }) },confirmButton={ TextButton(onClick={ vm.action { vm.phone.settings.speed(key,value.takeIf { it.isNotBlank() }); editing=null } }) { Text("Save") } },dismissButton={ TextButton(onClick={ editing=null }) { Text("Cancel") } }) }
}
