package org.unityconnect.phone.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PhoneTabs(tab: String, select: (String)->Unit) {
    NavigationBar(containerColor=MaterialTheme.colorScheme.surface,tonalElevation=0.dp) {
        listOf("Favorites" to "star","Recents" to "recents","Contacts" to "contacts","Keypad" to "keypad").forEach { (name,symbol) ->
            NavigationBarItem(selected=tab==name,onClick={ select(name) },
                icon={ PhoneIcon(symbol,tint=if(tab==name) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
                label={ Text(name,fontSize=11.sp) },colors=NavigationBarItemDefaults.colors(indicatorColor=Color.Transparent))
        }
    }
}

@Composable
internal fun PhoneSearch(query: String, update: (String)->Unit, clear: ()->Unit) {
    TextField(value=query,onValueChange=update,placeholder={ Text("Search") },
        leadingIcon={ PhoneIcon("search",tint=MaterialTheme.colorScheme.onSurfaceVariant) },
        trailingIcon={ if(query.isNotEmpty()) IconButton(onClick=clear) { PhoneIcon("close","Clear search") } },
        singleLine=true,shape=MaterialTheme.shapes.small,
        colors=TextFieldDefaults.colors(focusedContainerColor=MaterialTheme.colorScheme.surfaceVariant,unfocusedContainerColor=MaterialTheme.colorScheme.surfaceVariant,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent),
        modifier=Modifier.fillMaxWidth().semantics { contentDescription="Search contacts" })
}

@Composable
internal fun PhoneKeypad(number: String, update: (String)->Unit, dial: ()->Unit, insert: ()->Unit, long: (String)->Unit) {
    var menu by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val numberHeight=(maxHeight*.18f).coerceIn(80.dp,120.dp)
        val callSize=(maxWidth*.22f).coerceIn(72.dp,88.dp)
        val keySize=minOf((maxWidth-32.dp)/3,(maxHeight-numberHeight-callSize-100.dp)/4).coerceIn(56.dp,120.dp)
        val rowGap=((maxHeight-numberHeight-callSize-64.dp-keySize*4)/3).coerceIn(10.dp,28.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min=maxHeight).padding(vertical=16.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.SpaceBetween) {
            Column(Modifier.fillMaxWidth().heightIn(min=numberHeight),horizontalAlignment=Alignment.CenterHorizontally) {
                BasicTextField(value=number,onValueChange={ if(it.length<=128) update(it) },singleLine=true,
                    textStyle=TextStyle(color=MaterialTheme.colorScheme.onSurface,fontSize=if(number.length>14) 28.sp else 36.sp,textAlign=TextAlign.Center),
                    cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone,showKeyboardOnFocus=false),
                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).semantics { contentDescription="Phone number" })
                if(number.isNotBlank()) TextButton(onClick=insert,contentPadding=PaddingValues(horizontal=12.dp,vertical=0.dp)) { Text("Add number",fontSize=14.sp) }
            }
            DialKeys(onDigit={ update((number+it).take(128)) },onLong=long,keyDiameter=keySize,rowGap=rowGap)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f),contentAlignment=Alignment.Center) {
                    if(number.isNotEmpty()) {
                        IconButton(onClick={ menu=true }) { PhoneIcon("more","More keypad options",tint=MaterialTheme.colorScheme.primary) }
                        DropdownMenu(expanded=menu,onDismissRequest={ menu=false }) {
                            DropdownMenuItem(text={ Text("Add pause") },onClick={ update((number+",").take(128)); menu=false })
                            DropdownMenuItem(text={ Text("Add wait") },onClick={ update((number+";").take(128)); menu=false })
                            DropdownMenuItem(text={ Text("Clear") },onClick={ update(""); menu=false })
                        }
                    }
                }
                Surface(onClick=dial,enabled=number.isNotBlank(),shape=CircleShape,color=PhoneGreen,
                    modifier=Modifier.size(callSize).semantics { contentDescription="Call" }) {
                    Box(contentAlignment=Alignment.Center) { PhoneIcon("phone",modifier=Modifier.size(32.dp),tint=Color.White) }
                }
                Box(Modifier.weight(1f),contentAlignment=Alignment.Center) {
                    if(number.isNotEmpty()) IconButton(onClick={ update(number.dropLast(1)) }) { PhoneIcon("delete","Delete digit") }
                }
            }
        }
    }
}
