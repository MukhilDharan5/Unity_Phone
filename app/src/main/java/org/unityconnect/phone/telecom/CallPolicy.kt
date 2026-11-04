package org.unityconnect.phone.telecom

import android.telecom.Call
import org.unityconnect.phone.core.CallInfo

object CallPolicy {
    fun can(call: CallInfo, action: String): Boolean = when(action) {
        "answer", "reject" -> call.state == Call.STATE_RINGING || call.state == Call.STATE_SIMULATED_RINGING
        "end" -> call.state !in listOf(Call.STATE_DISCONNECTED,Call.STATE_DISCONNECTING) && (call.parent==null || call.capabilities and Call.Details.CAPABILITY_DISCONNECT_FROM_CONFERENCE!=0)
        "hold" -> call.state==Call.STATE_ACTIVE && call.capabilities and Call.Details.CAPABILITY_HOLD!=0
        "resume" -> call.state==Call.STATE_HOLDING && call.capabilities and Call.Details.CAPABILITY_HOLD!=0
        "dtmf" -> call.state==Call.STATE_ACTIVE
        "merge" -> call.state in listOf(Call.STATE_ACTIVE,Call.STATE_HOLDING) && (call.capabilities and Call.Details.CAPABILITY_MERGE_CONFERENCE!=0 || call.conferenceable.isNotEmpty())
        "split" -> call.state in listOf(Call.STATE_ACTIVE,Call.STATE_HOLDING) && call.capabilities and Call.Details.CAPABILITY_SEPARATE_FROM_CONFERENCE!=0
        "swapConference" -> call.capabilities and Call.Details.CAPABILITY_SWAP_CONFERENCE!=0
        else -> false
    }
    fun stateName(state: Int): String = when(state) {
        Call.STATE_RINGING, Call.STATE_SIMULATED_RINGING -> "Incoming call"
        Call.STATE_DIALING -> "Dialing"
        Call.STATE_CONNECTING, Call.STATE_NEW -> "Connecting"
        Call.STATE_SELECT_PHONE_ACCOUNT -> "Choose calling SIM"
        Call.STATE_ACTIVE -> "Active"
        Call.STATE_HOLDING -> "On hold"
        Call.STATE_DISCONNECTING -> "Ending call"
        Call.STATE_DISCONNECTED -> "Call ended"
        Call.STATE_PULLING_CALL -> "Transferring call"
        Call.STATE_AUDIO_PROCESSING -> "Processing call"
        else -> "Updating call"
    }
}
