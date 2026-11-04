package org.unityconnect.phone.telecom

import android.Manifest
import android.content.Context
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import org.unityconnect.phone.core.*

class SimManager(private val context: Context) {
    private val telecom get() = context.getSystemService(TelecomManager::class.java)
    fun id(handle: PhoneAccountHandle) = handle.componentName.flattenToString() + "|" + handle.id
    fun handles(): List<PhoneAccountHandle> {
        if(context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)!=android.content.pm.PackageManager.PERMISSION_GRANTED) return emptyList()
        return try { telecom.callCapablePhoneAccounts } catch(e: SecurityException) { emptyList() }
    }
    fun accounts(): List<SimAccount> = handles().mapNotNull { h -> runCatching {
        telecom.getPhoneAccount(h)?.let { SimAccount(id(h),it.label?.toString() ?: "Calling account",it.address?.schemeSpecificPart.orEmpty(),it.isEnabled) }
    }.getOrNull() }
    fun handle(id: String): PhoneAccountHandle = handles().firstOrNull { id(it)==id } ?: error("Calling account is unavailable. Check the SIM and Phone permission.")
    fun label(handle: PhoneAccountHandle?) = handle?.let { runCatching { telecom.getPhoneAccount(it)?.label?.toString() }.getOrNull() }.orEmpty()
}
