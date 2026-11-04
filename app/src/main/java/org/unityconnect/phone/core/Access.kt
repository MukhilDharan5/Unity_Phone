package org.unityconnect.phone.core

import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager

fun Context.granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
fun Context.isDialer() = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)

/** Content permissions are checked at query time, including after revocation. */
class PermissionFailure(message: String) : IllegalStateException(message)
