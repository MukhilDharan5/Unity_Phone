package org.unityconnect.phone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Small, consistent phone symbols; no emoji or font-dependent icon glyphs. */
@Composable
fun PhoneIcon(symbol: String, description: String? = null, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface) {
    val data = when(symbol) {
        "phone" -> "M5 3L9 3L11 8L8.5 10C10 13 11 14 14 15.5L16 13L21 15L21 19C21 20.1 20 21 18.8 21C10.2 20.5 3.5 13.8 3 5.2C3 4 3.9 3 5 3Z"
        "end" -> "M3 14L3 10Q12 3 21 10L21 14L17 14L16 10.5Q12 9 8 10.5L7 14Z"
        "mute" -> "M9 4A3 3 0 0 1 15 4L15 10A3 3 0 0 1 9 10ZM6 9L6 10A6 6 0 0 0 18 10L18 9M12 16L12 21M8 21L16 21"
        "audio" -> "M3 9L7 9L12 5L12 19L7 15L3 15ZM16 8Q20 12 16 16M19 5Q25 12 19 19"
        "bluetooth" -> "M7 6L17 16L12 21L12 3L17 8L7 18"
        "hold" -> "M8 5L8 19M16 5L16 19"
        "resume" -> "M8 4L20 12L8 20Z"
        "add" -> "M12 4L12 20M4 12L20 12"
        "swap" -> "M4 7L20 7L16 3M20 17L4 17L8 21"
        "merge" -> "M6 20L6 16Q6 12 12 10Q18 12 18 16L18 20M12 10L12 3M8 7L12 3L16 7"
        "recents" -> "M12 3A9 9 0 1 0 12 21A9 9 0 1 0 12 3M12 7L12 12L16 14"
        "contacts" -> "M12 3A4 4 0 1 0 12 11A4 4 0 1 0 12 3M4 21L4 19Q4 14 12 14Q20 14 20 19L20 21"
        "star" -> "M12 2L15 8.3L22 9.2L17 14L18.2 21L12 17.7L5.8 21L7 14L2 9.2L9 8.3Z"
        "settings" -> "M4 7L20 7M4 17L20 17M8 4L8 10M16 14L16 20"
        "back" -> "M15 4L7 12L15 20"
        "down" -> "M5 9L12 16L19 9"
        "close" -> "M6 6L18 18M18 6L6 18"
        "delete" -> "M9 5L21 5L21 19L9 19L2 12ZM12 9L18 15M18 9L12 15"
        "search" -> "M10.5 3A7.5 7.5 0 1 0 10.5 18A7.5 7.5 0 1 0 10.5 3M16 16L21 21"
        "info" -> "M12 3A9 9 0 1 0 12 21A9 9 0 1 0 12 3M12 11L12 17M12 7L12 7.1"
        "message" -> "M4 4L20 4Q22 4 22 6L22 15Q22 17 20 17L10 17L5 21L5 17L4 17Q2 17 2 15L2 6Q2 4 4 4Z"
        "edit" -> "M4 16L15 5L19 9L8 20L3 21ZM14 6L18 10M17 3L21 7"
        "trash" -> "M4 6L20 6M9 3L15 3M6 6L7 21L17 21L18 6M10 10L10 17M14 10L14 17"
        "outgoing" -> "M6 18L18 6M7 6L18 6L18 17"
        "incoming" -> "M18 6L6 18M6 7L6 18L17 18"
        "check" -> "M4 12L9 17L20 6"
        else -> ""
    }
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    Canvas(modifier.size(24.dp).then(if(description != null) Modifier.semantics { contentDescription=description } else Modifier)) {
        scale(size.width/24f,size.height/24f,Offset.Zero) {
            when(symbol) {
                "keypad" -> for(y in listOf(5f,12f,19f)) for(x in listOf(5f,12f,19f)) drawCircle(tint,2f,Offset(x,y))
                "more" -> for(x in listOf(5f,12f,19f)) drawCircle(tint,1.8f,Offset(x,12f))
                else -> drawPath(path,tint,style=Stroke(1.8f,cap=StrokeCap.Round,join=StrokeJoin.Round))
            }
        }
    }
}
