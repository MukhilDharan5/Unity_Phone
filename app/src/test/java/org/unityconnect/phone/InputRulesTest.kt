package org.unityconnect.phone

import org.junit.Assert.*
import org.junit.Test
import org.unityconnect.phone.core.InputRules

class InputRulesTest {
    @Test fun ipcEnvelopeRejectsDeepAndOversizedInputBeforeJsonParsing() {
        InputRules.envelope("{\"value\":\"escaped \\\" [ { \\\"\"}")
        assertThrows(IllegalArgumentException::class.java) { InputRules.envelope("{\"a\":"+"[".repeat(1000)+"0"+"]".repeat(1000)+"}") }
        assertThrows(IllegalArgumentException::class.java) { InputRules.envelope("{\"x\":\""+"a".repeat(16384)+"\"}") }
        assertThrows(IllegalArgumentException::class.java) { InputRules.envelope("[]") }
        assertThrows(IllegalArgumentException::class.java) { InputRules.envelope("{\"x\":{}}}") }
    }
    @Test fun internationalAndPostDialNumbers() {
        assertEquals("+919876543210",InputRules.number("+91 (98765) 43210"))
        assertEquals("1800,12;34#",InputRules.number("1 800,12;34#"))
        assertEquals("*123#",InputRules.number("*123#"))
    }
    @Test fun remoteAllowsNumbersButRejectsServiceCodes() {
        assertEquals("+441234",InputRules.number("+44 1234",true))
        listOf("*123#","123,4","123;4","#31#123").forEach { value -> assertThrows(IllegalArgumentException::class.java) { InputRules.number(value,true) } }
    }
    @Test fun malformedNumbersAreRejected() {
        listOf("","+","1+2","++123","tel:123","123\n456","12&34","abc","1".repeat(129)).forEach { value -> assertThrows(IllegalArgumentException::class.java) { InputRules.number(value) } }
    }
    @Test fun boundsAndDtmf() {
        InputRules.page(100000,100)
        listOf(-1 to 50,0 to 0,100001 to 1,0 to 101).forEach { (o,l) -> assertThrows(IllegalArgumentException::class.java) { InputRules.page(o,l) } }
        "0123456789*#ABCD".forEach { assertEquals(it,InputRules.digit(it.toString())) }
        listOf("","12","E","\u0000").forEach { assertThrows(IllegalArgumentException::class.java) { InputRules.digit(it) } }
        assertThrows(IllegalArgumentException::class.java) { InputRules.query("a\u0000b") }
        assertThrows(IllegalArgumentException::class.java) { InputRules.query("a".repeat(257)) }
    }
}
