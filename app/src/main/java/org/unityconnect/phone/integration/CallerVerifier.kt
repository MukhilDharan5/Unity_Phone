package org.unityconnect.phone.integration

import android.content.Context
import android.content.pm.PackageManager
import java.security.MessageDigest

/** Pins taken from the existing companion's public signing certificate inventory. */
object CompanionTrust {
    val pins = mapOf(
        "org.unityconnect.companion" to "7d8b0dd9e14b7b8949cc40f9bd6686c0d0cbb395fa4310d7c7b05ab28ce6e19c",
        "org.unityconnect.companion.preview" to "f53f3eb0f8e9f8c671a252211d3f8b2bc94c2467439a18c636162f89d66ae1d3",
        "org.unityconnect.companion.preview.next" to "cea4fb2b54c411ddacdd609b57ccb33207796fa5e104dce62628334d38bb7b57"
    )
    // Original package rebuilt with the user's retained persistent key. Keep its legacy
    // signer trusted as well; no Android signing-lineage/in-place-upgrade claim is made.
    val additionalPins = mapOf("org.unityconnect.companion" to setOf(pins.getValue("org.unityconnect.companion.preview.next")))
    val allCertificates get() = pins.values.toSet() + additionalPins.values.flatten()
    fun matches(packages: List<String>, certificates: Map<String,Set<String>>): Boolean = packages.isNotEmpty() && packages.all { pkg ->
        val expected=pins[pkg]?.let { setOf(it) + additionalPins[pkg].orEmpty() }
        expected!=null && certificates[pkg]?.let { it.size==1 && expected.contains(it.single()) }==true
    }
}
class CallerVerifier(private val context: Context) {
    fun verify(uid: Int) {
        val pm=context.packageManager
        val packages=pm.getPackagesForUid(uid)?.toList().orEmpty()
        val certificates=packages.associateWith { pkg ->
            runCatching { pm.getPackageInfo(pkg,PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners.orEmpty()
                .map { signature -> MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet() }.getOrDefault(emptySet())
        }
        if(!CompanionTrust.matches(packages,certificates)) throw SecurityException("Untrusted Unity Phone IPC caller")
    }
}
