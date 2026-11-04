package org.unityconnect.phone

import org.junit.Assert.*
import org.junit.Test
import org.unityconnect.phone.integration.CompanionTrust

class CompanionTrustTest {
    @Test fun onlyPinnedPackageAndCertificatePairsPass() {
        CompanionTrust.pins.forEach { (pkg,pin) -> assertTrue(CompanionTrust.matches(listOf(pkg),mapOf(pkg to setOf(pin)))) }
    }
    @Test fun namesAloneCannotGrantAccess() {
        val pkg=CompanionTrust.pins.keys.first()
        assertFalse(CompanionTrust.matches(listOf(pkg),mapOf(pkg to setOf("a".repeat(64)))))
        assertFalse(CompanionTrust.matches(listOf("rogue.app"),mapOf("rogue.app" to setOf(CompanionTrust.pins.getValue(pkg)))))
        assertFalse(CompanionTrust.matches(emptyList(),emptyMap()))
    }
    @Test fun originalPackageAcceptsTheExplicitlyApprovedPersistentKeyAndKeepsItsLegacyPin() {
        val pkg="org.unityconnect.companion"
        val retained=CompanionTrust.pins.getValue("org.unityconnect.companion.preview.next")
        assertTrue(CompanionTrust.matches(listOf(pkg),mapOf(pkg to setOf(retained))))
        assertTrue(CompanionTrust.matches(listOf(pkg),mapOf(pkg to setOf(CompanionTrust.pins.getValue(pkg)))))
        assertFalse(CompanionTrust.matches(listOf(pkg),mapOf(pkg to setOf(retained,CompanionTrust.pins.getValue(pkg)))))
    }
    @Test fun sharedUidAndAdditionalSignersCannotBroadenTrust() {
        val pkg=CompanionTrust.pins.keys.first(); val pin=CompanionTrust.pins.getValue(pkg)
        assertFalse(CompanionTrust.matches(listOf(pkg,"rogue.app"),mapOf(pkg to setOf(pin))))
        assertFalse(CompanionTrust.matches(listOf(pkg),mapOf(pkg to setOf(pin,"b".repeat(64)))))
    }
}
