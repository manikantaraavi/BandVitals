package com.repvitals

import android.content.Context
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.annotation.Config

/** The README's pictures, at the size of a phone. All readings are made up. */
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class ReadmeDarkTest : ReadmeShots("DARK", "")
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class ReadmeLightTest : ReadmeShots("LIGHT", "light-")
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class ReadmeSunsetTest : ReadmeShots("DARK", "sunset-", "SUNSET")
abstract class ReadmeShots(private val mode: String, private val prefix: String, private val colours: String = "CLASSIC") : ScreenTest() {
    @Test fun pictures() {
        val c = ApplicationProvider.getApplicationContext<Context>(); c.getSharedPreferences("look", 0).edit().putString("mode", mode).putString("colours", colours).putBoolean("toured", true).commit(); fillDays(c); RepRaw(c).saveBattery(RepProtocol.Battery(82, 0)); lateinit var vm: MainViewModel
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[MainViewModel::class.java] }; rule.waitForIdle()
            rule.onNodeWithText("No backup yet").assertExists(); rule.onNodeWithText("Not now").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.waitForIdle(); rule.onNodeWithText("No backup yet").assertDoesNotExist()
            rule.waitUntil(20_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); vm.battery != null }
            listOf("today", "sleep", "activity", "trends").forEachIndexed { i, n -> s.onActivity { vm.goTo = i }; s.shot("${prefix}r-$n") }
            s.onActivity { vm.goTo = 4; vm.page = BandPage.BACKUP }; rule.onNodeWithText("Set a password").performScrollTo(); s.shot("${prefix}r-backup")
            rule.onNodeWithText("Set a password").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.onNodeWithText("Lock it").assertIsNotEnabled(); rule.onNode(hasSetTextAction() and hasText("Password")).performTextInput("a long one"); rule.onNodeWithText("Lock it").assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            rule.waitUntil(20_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); vm.backup.locked }; rule.onNodeWithText("Change password").assertExists()
        }
    }
}
