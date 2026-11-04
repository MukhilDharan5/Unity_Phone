package org.unityconnect.phone.ui

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.net.toUri
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@Composable
fun Avatar(name: String, photo: String?, large: Boolean=false, diameter: Dp?=null) {
    val context=LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null,photo) {
        value=withContext(Dispatchers.IO) {
            runCatching { photo?.let { uri ->
                val parsed=uri.toUri()
                if(parsed.scheme!="content") return@let null
                val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                context.contentResolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it,null,bounds) }
                var sample=1; val max=if(large) 512 else 128
                while(maxOf(bounds.outWidth,bounds.outHeight)/sample>max) sample*=2
                context.contentResolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply { inSampleSize=sample })?.asImageBitmap() }
            } }.getOrNull()
        }
    }
    Surface(modifier=Modifier.size(diameter ?: if(large) 96.dp else 42.dp),shape=CircleShape,color=MaterialTheme.colorScheme.secondaryContainer) {
        Box(contentAlignment=Alignment.Center) {
            if(bitmap!=null) Image(bitmap!!,null,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
            else Text(name.trim().firstOrNull()?.uppercase() ?: "?",fontSize=if(large) 36.sp else 18.sp,fontWeight=FontWeight.Medium)
        }
    }
}
@Composable
fun ActionRow(title: String, subtitle: String="", action: (() -> Unit)?=null, trailing: @Composable (() -> Unit)?=null) {
    Row(Modifier.fillMaxWidth().then(if(action!=null) Modifier.clickable(onClick=action) else Modifier).padding(horizontal=16.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { Text(title,style=MaterialTheme.typography.titleMedium); if(subtitle.isNotBlank()) Text(subtitle,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant) }
        trailing?.invoke()
    }
}
@Composable
fun GroupCard(content: @Composable ColumnScope.()->Unit) { Surface(shape=MaterialTheme.shapes.medium,tonalElevation=0.dp,modifier=Modifier.fillMaxWidth()) { Column(content=content) } }
@Composable
fun EmptyState(title: String, subtitle: String="") { Column(Modifier.fillMaxWidth().padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally) { Text(title,style=MaterialTheme.typography.titleLarge); if(subtitle.isNotBlank()) Text(subtitle,Modifier.padding(top=8.dp),color=MaterialTheme.colorScheme.onSurfaceVariant) } }
@Composable
fun RoundAction(label: String, symbol: String, enabled: Boolean=true, selected: Boolean=false,
    color: Color=MaterialTheme.colorScheme.surfaceVariant, size: Dp=72.dp, showLabel: Boolean=true, action: ()->Unit) {
    val foreground=if(selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface
    Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(7.dp)) {
        Surface(onClick=action,enabled=enabled,shape=CircleShape,
            color=if(selected) MaterialTheme.colorScheme.onSurface else color,
            contentColor=foreground.copy(alpha=if(enabled) 1f else .3f),
            modifier=Modifier.size(size).semantics { contentDescription=label; if(selected) stateDescription="On" }) {
            Box(contentAlignment=Alignment.Center) { PhoneIcon(symbol,modifier=Modifier.size(if(size>=70.dp) 29.dp else 24.dp),tint=foreground.copy(alpha=if(enabled) 1f else .3f)) }
        }
        if(showLabel) Text(label,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurface.copy(alpha=if(enabled) .9f else .35f))
    }
}

@Composable
fun DialKeys(onDigit: (String)->Unit, onLong: (String)->Unit = {}, onTone: ((Char?)->Unit)?=null, keyDiameter: Dp?=null, rowGap: Dp=16.dp) {
    val scope=rememberCoroutineScope()
    val input by rememberUpdatedState(onDigit)
    val longAction by rememberUpdatedState(onLong)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val keySize=minOf(keyDiameter ?: 104.dp,(maxWidth-32.dp)/3)
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(rowGap),horizontalAlignment=Alignment.CenterHorizontally) {
            listOf(listOf("1","2","3"),listOf("4","5","6"),listOf("7","8","9"),listOf("*","0","#")).forEach { row ->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) { row.forEach { digit ->
                    val letters=mapOf("2" to "ABC","3" to "DEF","4" to "GHI","5" to "JKL","6" to "MNO","7" to "PQRS","8" to "TUV","9" to "WXYZ","0" to "+")[digit].orEmpty()
                    val tone by rememberUpdatedState(onTone)
                    val press=Modifier.pointerInput(digit,onTone!=null) {
                        detectTapGestures(onLongPress={ if(tone==null) longAction(digit) },onPress={
                            if(tone!=null) {
                                try { tone?.invoke(digit[0]); input(digit); tryAwaitRelease() } finally { tone?.invoke(null) }
                            }
                        },onTap={ if(tone==null) input(digit) })
                    }
                    Surface(shape=CircleShape,color=MaterialTheme.colorScheme.surfaceVariant,contentColor=MaterialTheme.colorScheme.onSurface,modifier=Modifier.size(keySize).semantics {
                        role=Role.Button
                        contentDescription=if(letters.isEmpty()) digit else "$digit $letters"
                        onClick { if(tone==null) input(digit) else scope.launch { try { tone?.invoke(digit[0]); input(digit); delay(180) } finally { tone?.invoke(null) } }; true }
                        if(tone==null) onLongClick(label=if(digit=="0") "Enter plus" else "Speed dial") { longAction(digit); true }
                    }.then(press)) {
                        Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                            Text(digit,fontSize=(keySize.value*.43f).sp,lineHeight=(keySize.value*.48f).sp,fontWeight=FontWeight.Normal)
                            if(letters.isNotEmpty()) Text(letters,fontSize=10.sp,lineHeight=13.sp,letterSpacing=1.5.sp,fontWeight=FontWeight.Medium)
                        }
                    }
                } }
            }
        }
    }
}
