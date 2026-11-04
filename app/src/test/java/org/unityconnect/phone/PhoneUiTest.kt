package org.unityconnect.phone

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.GraphicsMode
import org.unityconnect.phone.ui.MainActivity
import androidx.activity.compose.setContent
import org.unityconnect.phone.ui.DialKeys
import org.unityconnect.phone.ui.PhoneTheme
import org.unityconnect.phone.core.PhoneSettings
import androidx.compose.ui.graphics.asAndroidBitmap

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=PhoneApplication::class,qualifiers="w411dp-h891dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PhoneUiTest {
    @get:Rule val compose=createEmptyComposeRule()
    private lateinit var host: ActivityController<MainActivity>
    @Before fun launch() {
        val app=org.robolectric.RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.READ_CONTACTS,android.Manifest.permission.READ_CALL_LOG)
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.role.RoleManager::class.java)).addHeldRole(android.app.role.RoleManager.ROLE_DIALER)
        val names=listOf("Alex Morgan","Amelia Chen","Daniel Kim","Emma Wilson","Jamie Parker","Noah Taylor","Olivia Garcia")
        val contacts=FixtureProvider().apply {
            attachInfo(app,android.content.pm.ProviderInfo().apply { authority=android.provider.ContactsContract.AUTHORITY })
            rows=names.mapIndexed { index,name -> mapOf(android.provider.ContactsContract.Contacts._ID to (index+1).toLong(),android.provider.ContactsContract.Contacts.LOOKUP_KEY to "person$index",android.provider.ContactsContract.Contacts.DISPLAY_NAME_PRIMARY to name,android.provider.ContactsContract.Contacts.STARRED to 1,android.provider.ContactsContract.CommonDataKinds.Phone.CONTACT_ID to (index+1).toLong(),android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER to "1555010$index") }
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(android.provider.ContactsContract.AUTHORITY,contacts)
        val history=FixtureProvider().apply {
            attachInfo(app,android.content.pm.ProviderInfo().apply { authority=android.provider.CallLog.Calls.CONTENT_URI.authority })
            rows=names.reversed().mapIndexed { index,name -> mapOf(android.provider.CallLog.Calls._ID to (index+1).toLong(),android.provider.CallLog.Calls.CACHED_NAME to name,android.provider.CallLog.Calls.NUMBER to "1555010$index",android.provider.CallLog.Calls.DATE to System.currentTimeMillis()-index*3600000L,android.provider.CallLog.Calls.DURATION to 83L,android.provider.CallLog.Calls.TYPE to if(index%3==0) 3 else 2,android.provider.CallLog.Calls.NUMBER_PRESENTATION to android.telecom.TelecomManager.PRESENTATION_ALLOWED) }
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(android.provider.CallLog.Calls.CONTENT_URI.authority!!,history)
        host=Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        kotlinx.coroutines.runBlocking { host.get().phone.settings.theme("light"); host.get().phone.settings.dynamic(false) }
        awaitPreferences { it.theme=="light" && !it.dynamic }
    }
    @After fun close() { host.pause().stop().destroy() }
    @Test fun mainNavigationAndSettingsAreReachable() {
        compose.waitUntil(5000) { compose.onAllNodesWithText("Olivia Garcia").fetchSemanticsNodes().isNotEmpty() }
        screenshot("recents-light.png")
        compose.onNodeWithText("Contacts",useUnmergedTree=true).performClick()
        compose.onNodeWithContentDescription("Search contacts").assertExists()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Alex Morgan").fetchSemanticsNodes().isNotEmpty() }
        screenshot("contacts-light.png")
        compose.onNodeWithText("Keypad",useUnmergedTree=true).performClick()
        compose.onNodeWithContentDescription("Phone number").assertExists()
        screenshot("keypad-light.png")
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Appearance").assertExists()
        compose.onNodeWithText("Dark").performClick()
        awaitPreferences { it.theme=="dark" }
        Assert.assertTrue("Activity must remain resumed",host.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
        val owner=androidx.lifecycle.ViewModelProvider(host.get())[org.unityconnect.phone.ui.PhoneViewModel::class.java]
        Assert.assertSame("UI and activity must use the same application",host.get().phone,owner.phone)
        compose.waitUntil(5000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(16))
            kotlinx.coroutines.test.StandardTestDispatcher().scheduler.runCurrent()
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodesWithText("Dark").fetchSemanticsNodes().any { it.config[androidx.compose.ui.semantics.SemanticsProperties.Selected] }
        }
        compose.onNodeWithText("Dark").assertIsSelected()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Phone number").assertExists()
        screenshot("keypad-dark.png")
    }
    @Test @Config(qualifiers="w384dp-h832dp") fun keypadUsesTheSamsungSizedViewport() {
        compose.onNodeWithText("Keypad",useUnmergedTree=true).performClick()
        compose.onNodeWithContentDescription("Call").assertIsDisplayed()
        val screen=compose.onRoot().fetchSemanticsNode().boundsInRoot
        val first=compose.onNodeWithContentDescription("1").fetchSemanticsNode().boundsInRoot
        val last=compose.onNodeWithContentDescription("#").fetchSemanticsNode().boundsInRoot
        val call=compose.onNodeWithContentDescription("Call").fetchSemanticsNode().boundsInRoot
        Assert.assertTrue("Keys must scale to the phone width",first.width>screen.width*.21f)
        Assert.assertTrue("Keypad must fill the content width",last.right>screen.width*.82f && first.left<screen.width*.18f)
        Assert.assertTrue("Call control must use the lower screen",call.bottom>screen.height*.8f)
        Assert.assertTrue("Dialing controls must spread down the viewport",call.bottom-first.top>screen.height*.6f)
        screenshot("keypad-m35-light.png")
    }
    @Test fun dialIntentPopulatesKeypadWithoutCalling() {
        host.get().onNewIntent(android.content.Intent(android.content.Intent.ACTION_DIAL,android.net.Uri.parse("tel:%2B441234")))
        compose.onNodeWithText("+441234").assertExists()
        Assert.assertTrue(host.get().phone.calls.state.value.calls.isEmpty())
    }
    @Test fun keypadEntrySurvivesActivityRecreation() {
        compose.onNodeWithText("Keypad",useUnmergedTree=true).performClick()
        compose.onNodeWithContentDescription("Phone number").performTextInput("+441234")
        host.recreate()
        compose.onNodeWithText("+441234").assertExists()
    }
    @Test fun touchAndCanceledDtmfGesturesReleaseTheTone() {
        val tones=mutableListOf<Char?>()
        host.get().setContent { PhoneTheme(PhoneSettings(dynamic=false)) { DialKeys(onDigit={},onTone={ tones+=it }) } }
        compose.onNodeWithContentDescription("2 ABC").performTouchInput { down(center); advanceEventTime(80); up() }
        compose.runOnIdle { Assert.assertEquals(listOf('2',null),tones.toList()); tones.clear() }
        compose.onNodeWithContentDescription("3 DEF").performTouchInput { down(center); advanceEventTime(80); cancel() }
        compose.runOnIdle { Assert.assertEquals(listOf('3',null),tones.toList()) }
    }
    @Test @Config(qualifiers="w360dp-h640dp") fun endCallRemainsVisibleWithAnExpandedKeypadOnACompactScreen() {
        val actions=mutableListOf<Pair<String,String>>()
        showCall(android.telecom.Call.STATE_ACTIVE,true) { id,action -> actions+=id to action }
        screenshot("call-keypad-compact-dark.png")
        compose.onNodeWithContentDescription("End call").assertIsDisplayed().performClick()
        compose.runOnIdle { Assert.assertEquals(listOf("test-call" to "end"),actions) }
    }
    @Test @Config(qualifiers="w360dp-h640dp") fun incomingPrimaryActionsRemainVisibleOnACompactScreen() {
        val actions=mutableListOf<Pair<String,String>>()
        showCall(android.telecom.Call.STATE_RINGING,false) { id,action -> actions+=id to action }
        screenshot("incoming-compact-dark.png")
        compose.onNodeWithContentDescription("Decline").assertIsDisplayed()
        compose.onNodeWithContentDescription("Answer").assertIsDisplayed().performClick()
        compose.runOnIdle { Assert.assertEquals(listOf("test-call" to "answer"),actions) }
    }
    @Test fun solidCallControlsExposeAudioChoiceAndReleaseKeypadTones() {
        val routes=mutableListOf<String>();val mutes=mutableListOf<Boolean>();val tones=mutableListOf<Char?>()
        showCall(android.telecom.Call.STATE_ACTIVE,false,mute={ mutes+=it },audio={ routes+=it },tone={ _,digit -> tones+=digit }) { _,_-> }
        screenshot("active-call-dark.png")
        compose.onNodeWithContentDescription("Mute").performClick()
        compose.runOnIdle { Assert.assertEquals(listOf(true),mutes) }
        compose.onNodeWithContentDescription("Audio").performClick()
        compose.onNodeWithText("Speaker").performClick()
        compose.runOnIdle { Assert.assertEquals(listOf("speaker"),routes) }
        compose.onNodeWithContentDescription("Keypad").performClick()
        compose.onNodeWithContentDescription("2 ABC").performTouchInput { down(center); advanceEventTime(80); cancel() }
        compose.runOnIdle { Assert.assertEquals(listOf('2',null),tones) }
        compose.onNodeWithText("Hide").performClick()
        compose.onNodeWithContentDescription("Audio").assertIsDisplayed()
        compose.onNodeWithContentDescription("End call").assertIsDisplayed()
    }
    private fun showCall(state: Int, keypad: Boolean, mute: (Boolean)->Unit={}, audio: (String)->Unit={}, tone: (String,Char?)->Unit={ _,_-> }, action: (String,String)->Unit) {
        val capabilities=android.telecom.Call.Details.CAPABILITY_MUTE or android.telecom.Call.Details.CAPABILITY_HOLD
        val call=org.unityconnect.phone.core.CallInfo("test-call",state,"15550199","Alex Morgan",null,"sim","Personal",System.currentTimeMillis()-83000,capabilities,null,emptyList(),emptyList(),false,1,"")
        val endpoints=listOf(org.unityconnect.phone.core.AudioEndpoint("ear","Phone",1),org.unityconnect.phone.core.AudioEndpoint("speaker","Speaker",4))
        host.get().setContent { PhoneTheme(PhoneSettings(dynamic=false)) {
            org.unityconnect.phone.ui.CallScreen(org.unityconnect.phone.core.CallSnapshot(calls=listOf(call),endpoints=endpoints,endpoint="ear",canAddCall=true),true,keypad,null,
                action=action,mute=mute,audio=audio,tone=tone,swap={},selectSim={ _,_-> },sims=emptyList(),add={},close={})
        } }
    }
    private fun screenshot(name: String) {
        val folder=java.io.File(requireNotNull(System.getProperty("unity.phone.screenshots"))); folder.mkdirs()
        repeat(3) {
            kotlinx.coroutines.test.StandardTestDispatcher().scheduler.runCurrent()
            compose.mainClock.advanceTimeByFrame()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(32))
            compose.waitForIdle()
        }
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        val background=android.graphics.Color.red(bitmap.getPixel(2,170))
        if(name.contains("dark")) Assert.assertTrue("Dark theme must render a dark background",background<100)
        else Assert.assertTrue("Light theme must render a light background",background>200)
        java.io.File(folder,name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun awaitPreferences(condition: (PhoneSettings)->Boolean) {
        compose.waitUntil(5000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.test.StandardTestDispatcher().scheduler.runCurrent()
            compose.mainClock.advanceTimeByFrame()
            condition(host.get().phone.preferences.value)
        }
        kotlinx.coroutines.test.StandardTestDispatcher().scheduler.runCurrent()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }
}
