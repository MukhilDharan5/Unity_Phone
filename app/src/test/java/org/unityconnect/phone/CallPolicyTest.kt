package org.unityconnect.phone

import android.telecom.Call
import org.junit.Assert.*
import org.junit.Test
import org.unityconnect.phone.core.CallInfo
import org.unityconnect.phone.telecom.CallPolicy

class CallPolicyTest {
    private fun call(state: Int, caps: Int=0, peers: List<String> = emptyList()) = CallInfo("id",state,"123","Caller",null,"sim","SIM",0,caps,null,emptyList(),peers,false,1,"")
    @Test fun answerOnlyRinging() {
        assertTrue(CallPolicy.can(call(Call.STATE_RINGING),"answer"))
        assertTrue(CallPolicy.can(call(Call.STATE_SIMULATED_RINGING),"reject"))
        listOf(Call.STATE_ACTIVE,Call.STATE_HOLDING,Call.STATE_DISCONNECTED,Call.STATE_DIALING).forEach { assertFalse(CallPolicy.can(call(it),"answer")) }
    }
    @Test fun holdAndResumeRequireStateAndCapability() {
        assertFalse(CallPolicy.can(call(Call.STATE_ACTIVE),"hold"))
        assertTrue(CallPolicy.can(call(Call.STATE_ACTIVE,Call.Details.CAPABILITY_HOLD),"hold"))
        assertFalse(CallPolicy.can(call(Call.STATE_HOLDING,Call.Details.CAPABILITY_HOLD),"hold"))
        assertTrue(CallPolicy.can(call(Call.STATE_HOLDING,Call.Details.CAPABILITY_HOLD),"resume"))
    }
    @Test fun conferencesUseActualCapabilitiesAndPeers() {
        assertFalse(CallPolicy.can(call(Call.STATE_ACTIVE),"merge"))
        assertTrue(CallPolicy.can(call(Call.STATE_ACTIVE,peers=listOf("other")),"merge"))
        assertTrue(CallPolicy.can(call(Call.STATE_ACTIVE,Call.Details.CAPABILITY_MERGE_CONFERENCE),"merge"))
        assertFalse(CallPolicy.can(call(Call.STATE_ACTIVE),"split"))
        assertTrue(CallPolicy.can(call(Call.STATE_ACTIVE,Call.Details.CAPABILITY_SEPARATE_FROM_CONFERENCE),"split"))
    }
    @Test fun disconnectedCallsCannotBeControlled() {
        assertFalse(CallPolicy.can(call(Call.STATE_DISCONNECTED),"end"))
        assertFalse(CallPolicy.can(call(Call.STATE_DISCONNECTING),"end"))
        assertFalse(CallPolicy.can(call(Call.STATE_HOLDING),"dtmf"))
        assertTrue(CallPolicy.can(call(Call.STATE_ACTIVE),"dtmf"))
    }
}
