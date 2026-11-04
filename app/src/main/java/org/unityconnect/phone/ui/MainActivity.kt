package org.unityconnect.phone.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import org.unityconnect.phone.core.isDialer

class MainActivity : ComponentActivity() {
    private val vm by viewModels<PhoneViewModel> { androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(application) }
    private val dialIntent=mutableStateOf("")
    private val openRecents=mutableStateOf(false)
    private val openKeypad=mutableStateOf(false)
    private val intentVersion=mutableIntStateOf(0)
    private val role=registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.refresh() }
    private val permissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refresh() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge(); if(savedInstanceState==null) readIntent(intent)
        setContent { PhoneMain(vm,dialIntent.value,openRecents.value,openKeypad.value,intentVersion.intValue,::askRole,::askPermissions) }
    }
    public override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); readIntent(intent) }
    private fun readIntent(intent: Intent) {
        openKeypad.value=intent.action==Intent.ACTION_DIAL || intent.action==Intent.ACTION_VIEW
        if(intent.action in listOf(Intent.ACTION_DIAL,Intent.ACTION_VIEW)) dialIntent.value=intent.data?.takeIf { it.scheme=="tel" }?.schemeSpecificPart.orEmpty()
        openRecents.value=intent.getBooleanExtra("recents",false)
        intentVersion.intValue++
    }
    override fun onResume() { super.onResume(); vm.refresh() }
    override fun onStart() { super.onStart(); vm.visible.value=true }
    override fun onStop() { vm.visible.value=false; super.onStop() }
    private fun askRole() {
        val manager=getSystemService(RoleManager::class.java)
        if(manager.isRoleAvailable(RoleManager.ROLE_DIALER) && !isDialer()) role.launch(manager.createRequestRoleIntent(RoleManager.ROLE_DIALER))
    }
    private fun askPermissions() {
        val requested=mutableListOf(Manifest.permission.CALL_PHONE,Manifest.permission.READ_PHONE_STATE,Manifest.permission.READ_CONTACTS,Manifest.permission.WRITE_CONTACTS,Manifest.permission.BLUETOOTH_CONNECT)
        if(isDialer()) requested+=listOf(Manifest.permission.READ_CALL_LOG,Manifest.permission.WRITE_CALL_LOG)
        if(Build.VERSION.SDK_INT>=33) requested+=Manifest.permission.POST_NOTIFICATIONS
        permissions.launch(requested.toTypedArray())
    }
}
