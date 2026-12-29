package com.repvitals

import android.content.Context
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.annotation.Config

@Config(sdk = [35], qualifiers = "w400dp-h1100dp-xhdpi")
class SunsetDarkTest : SunsetTest("DARK", "dark")
@Config(sdk = [35], qualifiers = "w400dp-h1100dp-xhdpi")
class SunsetLightTest : SunsetTest("LIGHT", "light")
/** The second set of colours, and the band on top of Today. All readings are made up. */
abstract class SunsetTest(private val mode: String, private val name: String) : ScreenTest() {
    @Test fun sunset() {
        val c = ApplicationProvider.getApplicationContext<Context>(); c.getSharedPreferences("look", 0).edit().putString("mode", mode).putBoolean("toured", true).commit(); fillDays(c); RepRaw(c).saveBattery(RepProtocol.Battery(82, 0)); lateinit var vm: MainViewModel
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[MainViewModel::class.java] }; rule.waitForIdle()
            rule.waitUntil(20_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); vm.battery != null }
            rule.onNodeWithText("Band battery").assertExists(); s.onActivity { vm.goTo = 0 }; s.shot("s-dots-$name")
            s.onActivity { vm.goTo = 4; vm.page = BandPage.LOOK }; rule.waitForIdle(); assertSame("the new look is the first one", if (mode == "DARK") Lamp else Sheet, skin); s.shot("s-style-$name")
            rule.onNodeWithText("Classic").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.waitForIdle(); assertSame(if (mode == "DARK") Night else Dawn, skin); s.onActivity { vm.page = null; vm.goTo = 0 }; s.shot("s-classic-$name"); s.onActivity { vm.goTo = 4; vm.page = BandPage.LOOK }; rule.waitForIdle()
            rule.onNodeWithText("Sunset").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.waitForIdle()
            assertSame(if (mode == "DARK") Dusk else Peach, skin); assertEquals("SUNSET", c.getSharedPreferences("look", 0).getString("colours", null)); rule.onNodeWithText("Orange").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.waitForIdle(); assertEquals("ORANGE", c.getSharedPreferences("look", 0).getString("band", null)); s.shot("s-look-$name")
            s.onActivity { vm.page = null; vm.goTo = 0 }; s.shot("s-today-$name"); s.onActivity { vm.goTo = 1 }; s.shot("s-sleep-$name")
        }
    }
}
