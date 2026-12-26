package com.repvitals

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.repvitals.RepProtocol.sub
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Everyday situations on screen. One test per class, see ScreenTest. */
private val app get() = ApplicationProvider.getApplicationContext<android.content.Context>()
private fun toured() = app.getSharedPreferences("look", 0).edit().putBoolean("toured", true).commit()
private val me = Profile(LocalDate.of(1990, 3, 5), true, 175.0, 74.0)
private fun SemanticsNodeInteraction.tap() = performSemanticsAction(SemanticsActions.OnClick)

class DeletedMeansGoneTest : ScreenTest() {
    @Test fun theFormIsEmptyAfterDeletingAndTakesAnyDigits() { toured(); lateinit var vm: MainViewModel
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[MainViewModel::class.java] }
            rule.onNodeWithText("Birth date (DD/MM/YYYY)").performTextInput("٠٥/٠٣/١٩٩٠"); rule.onNodeWithText("Male").tap()
            rule.onNodeWithText("Height (cm)").performTextInput("१७५"); rule.onNodeWithText("Weight (kg)").performTextInput("٧٤")
            rule.onNodeWithText("Save").assertIsEnabled().tap(); rule.waitForIdle(); assertEquals(LocalDate.of(1990, 3, 5), vm.saved.profile!!.birth); assertEquals(175.0, vm.saved.profile!!.heightCm, 0.0)
            s.onActivity { vm.goTo = 4 }; rule.waitForIdle(); s.onActivity { vm.deleteAll() }; rule.waitForIdle()
            rule.onNodeWithText("Birth date (DD/MM/YYYY)").assertExists(); rule.onAllNodesWithText("٠٥/٠٣/١٩٩٠").assertCountEquals(0); rule.onAllNodesWithText("٧٤").assertCountEquals(0)
        }
    }
}
class TurnWhileTypingTest : ScreenTest() {
    @Test fun readingsSurviveATurn() { toured(); Store(app).save(Saved(me))
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            rule.onNodeWithText("Enter by hand").performScrollTo().tap(); rule.waitForIdle(); rule.onNodeWithText("Resting heart rate (bpm)").performTextInput("58")
            s.recreate(); rule.waitForIdle(); rule.onNodeWithText("58").assertExists()
        }
    }
}
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class KeepsPlaceTest : ScreenTest() {
    private fun at() = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
    @Test fun todayKeepsItsPlace() { toured(); fillDays(app); lateinit var vm: MainViewModel
        ActivityScenario.launch(MainActivity::class.java).use { s -> s.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[MainViewModel::class.java] }
            rule.onNodeWithText("Arrange this page").performScrollTo(); rule.waitForIdle(); assertTrue(at() > 0f)
            for (i in listOf(1, 0)) { s.onActivity { vm.goTo = i }; rule.waitForIdle() }; assertTrue("back at the top", at() > 0f)
            rule.onNodeWithText("Arrange this page").tap(); rule.waitForIdle(); assertEquals("a form starts at its top", 0f, at())
        }
    }
}
@Config(sdk = [32], qualifiers = "w360dp-h2300dp-xhdpi")
class NarrowBigTextTest : ScreenTest() {
    @Test fun allDigitsOfTheStepsShow() { toured(); org.robolectric.RuntimeEnvironment.setFontScale(1.15f); fillDays(app); val t = LocalDate.now()
        Store(app).let { s -> s.load().let { x -> s.save(x.copy(history = x.history + (t to x.history.getValue(t) + (Metric.STEPS to 12345.0)))) } }
        ActivityScenario.launch(MainActivity::class.java).use {
            val l = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            rule.onAllNodesWithText("12,345", useUnmergedTree = true).onFirst().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(l) }; l.single().let { x -> assertEquals(1, x.lineCount); assertTrue("cut off: ${x.getLineRight(0)} in ${x.size.width}", x.getLineRight(0) <= x.size.width + 1) }
        }
    }
}
class Clock24Test : ScreenTest() {
    @Test fun theAlarmFollowsThePhone() { toured(); android.provider.Settings.System.putString(app.contentResolver, android.provider.Settings.System.TIME_12_24, "24"); Store(app).save(Saved(me)); lateinit var vm: MainViewModel
        ActivityScenario.launch(MainActivity::class.java).use { s -> s.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[MainViewModel::class.java]; vm.goTo = 1 }; rule.waitForIdle()
            rule.onNodeWithText("Set an alarm").performScrollTo().tap(); rule.waitForIdle(); rule.onNodeWithText("Wake me at").assertExists(); rule.onAllNodesWithText("AM").assertCountEquals(0)
        }
    }
}
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class StrapSpeaksTest {
    @get:org.junit.Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @Test fun theDayCanBeStepped() {
        rule.setContent { Look(false) { DayStrap(LocalDate.now(), null, List(288) { 70.0 }, -1.0, 6.5, 185.0, null) } }
        rule.onNodeWithContentDescription("Your heart rate since 6 pm", substring = true).assert(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
    }
}
class TypedValuesTest : ScreenTest() {
    @Test fun typedValuesStayExact() { toured(); val d = LocalDate.now(); Store(app).save(Saved(me, manual = mapOf(d to mapOf(Metric.SLEEP to 7.25))))
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.onNodeWithText("Add or edit readings").performScrollTo().tap(); rule.waitForIdle(); rule.onNodeWithText("Steps").performScrollTo().performTextInput("8,500"); rule.onNodeWithText("Save").performScrollTo().tap(); rule.waitForIdle() }
        val m = Store(app).load().manual.getValue(d); assertEquals(8500.0, m[Metric.STEPS]!!, 0.0); assertEquals(7.25, m[Metric.SLEEP]!!, 0.0)
    }
}
class UnfinishedDayTest : ScreenTest() {
    @Test fun todayIsNotOverYet() { toured(); val d = LocalDate.now(); lateinit var vm: MainViewModel
        Store(app).save(Saved(me, synced = (0L..6L).associate { d.minusDays(it) to mapOf(Metric.STEPS to if (it == 0L) 300.0 else if (it % 2 == 0L) 6000.0 else 10000.0) }))
        ActivityScenario.launch(MainActivity::class.java).use { s -> s.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[MainViewModel::class.java]; vm.goTo = 3 }; rule.waitForIdle()
            rule.onNodeWithText("7 days").tap(); rule.onAllNodes(hasText("Steps") and hasClickAction()).onFirst().tap(); rule.waitForIdle(); rule.onNodeWithText("8,000").assertExists() }
    }
}
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class NightPulseTest {
    @get:org.junit.Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @Test fun theLowestPointIsNamed() {
        val v = List(96) { i -> if (i in 40..44) null else 60.0 - 12 * kotlin.math.sin(i / 96.0 * Math.PI) + i % 3 }
        rule.setContent { Look(false) { androidx.compose.foundation.layout.Column { NightPulse(-1.0, v) } } }
        rule.onNodeWithText("Lowest", substring = true).assertExists(); rule.onNodeWithContentDescription("Heart rate while asleep", substring = true).assertExists()
    }
}
class ArabicPhoneTest {
    @Test fun oneKindOfDigits() { val old = java.util.Locale.getDefault()
        try { java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG")); assertEquals("7 h 05", hm(7 + 5 / 60.0)); assertEquals("11:30 pm", clock(-.5)); assertEquals("1:05", Gym.time(65)) } finally { java.util.Locale.setDefault(old) }
        assertEquals("5.7", plain("٥٫٧")); assertEquals("a12", plain("a१२"))
    }
}
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FlightBatteryTest {
    @Test fun aFlightDoesNotChangeBatteryUse() { val z = java.util.TimeZone.getDefault()
        try { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Kolkata")); val first = LocalDate.now().minusDays(4)
            val all = (0..3).map { d -> reply(first.plusDays(d.toLong()), RepProtocol.M_BATTERY, sub(3, ByteArray(24) { h -> (100 - (d * 24 + h) / 2).toByte() })).also { it.zone = ZoneId.of("Asia/Kolkata") } }
            File(app.filesDir, "rep_raw").mkdirs(); File(app.filesDir, "rep_raw/battery.txt").writeText((0..95).joinToString("\n") { h -> "${first.atStartOfDay().plusHours(h.toLong()).plusMinutes(20).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()},${100 - h / 2},2" })
            val home = Power.of(all, RepRaw(app)).perDay!!; for (id in listOf("Asia/Tokyo", "America/New_York")) { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(id)); assertEquals(id, home, Power.of(all, RepRaw(app)).perDay!!, 3.0) }
        } finally { java.util.TimeZone.setDefault(z) }
    }
}
