package org.unityconnect.phone.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.unityconnect.phone.core.PhoneSettings

val PhoneGreen = Color(0xff30c759)
val PhoneRed = Color(0xffff453a)
val PhoneBlue = Color(0xff007aff)

internal val CallColors = darkColorScheme(primary=Color.White,onPrimary=Color.Black,
    background=Color(0xff161618),surface=Color(0xff242426),surfaceVariant=Color(0xff343436),
    onBackground=Color.White,onSurface=Color.White,onSurfaceVariant=Color(0xffaaaab0),
    secondaryContainer=Color(0xff3a3a3c),onSecondaryContainer=Color.White,error=PhoneRed)

@Composable
fun PhoneTheme(settings: PhoneSettings, content: @Composable ()->Unit) {
    val dark=when(settings.theme) { "dark"->true; "light"->false; else->isSystemInDarkTheme() }
    val activity=androidx.activity.compose.LocalActivity.current
    SideEffect {
        val mask=android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        activity?.window?.insetsController?.setSystemBarsAppearance(if(dark) 0 else mask,mask)
    }
    val accent=if(settings.dynamic) { if(dark) dynamicDarkColorScheme(LocalContext.current).primary else dynamicLightColorScheme(LocalContext.current).primary } else if(dark) Color(0xff409cff) else PhoneBlue
    val colors=if(dark) darkColorScheme(primary=accent,onPrimary=Color.White,
        background=Color.Black,surface=Color(0xff1c1c1e),surfaceVariant=Color(0xff2c2c2e),
        onBackground=Color.White,onSurface=Color.White,onSurfaceVariant=Color(0xff98989f),
        secondaryContainer=Color(0xff3a3a3c),onSecondaryContainer=Color.White,
        outlineVariant=Color(0xff303033),error=PhoneRed)
    else lightColorScheme(primary=accent,onPrimary=Color.White,
        background=Color(0xfff2f2f7),surface=Color.White,surfaceVariant=Color(0xffe9e9ed),
        onBackground=Color(0xff111113),onSurface=Color(0xff111113),onSurfaceVariant=Color(0xff7c7c83),
        secondaryContainer=Color(0xffe5e5ea),onSecondaryContainer=Color(0xff64646b),
        outlineVariant=Color(0xffdedee3),error=Color(0xffe9342b))
    val typography=Typography(
        headlineLarge=TextStyle(fontFamily=FontFamily.SansSerif,fontSize=34.sp,lineHeight=40.sp,fontWeight=FontWeight.Bold,letterSpacing=(-.7).sp),
        headlineMedium=TextStyle(fontFamily=FontFamily.SansSerif,fontSize=28.sp,lineHeight=34.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.4).sp),
        titleLarge=TextStyle(fontSize=22.sp,lineHeight=28.sp,fontWeight=FontWeight.SemiBold),
        titleMedium=TextStyle(fontSize=17.sp,lineHeight=23.sp,fontWeight=FontWeight.Medium),
        bodyLarge=TextStyle(fontSize=17.sp,lineHeight=24.sp),bodyMedium=TextStyle(fontSize=15.sp,lineHeight=21.sp),
        bodySmall=TextStyle(fontSize=13.sp,lineHeight=18.sp),labelSmall=TextStyle(fontSize=11.sp,lineHeight=15.sp,fontWeight=FontWeight.Medium))
    MaterialTheme(colorScheme=colors,typography=typography,
        shapes=Shapes(small=RoundedCornerShape(12.dp),medium=RoundedCornerShape(20.dp),large=RoundedCornerShape(28.dp)),content=content)
}
