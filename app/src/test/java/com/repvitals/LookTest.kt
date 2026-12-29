package com.repvitals

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.LocalTime

/** The glass has to stay readable, whatever light lies behind it. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [35])
class GlassWordsTest {
    private fun ratio(a: Color, b: Color) = listOf(a.luminance(), b.luminance()).sortedDescending().let { (x, y) -> (x + .05f) / (y + .05f) }
    private fun vivid(c: Color): Color {
        val g = .213f * c.red + .715f * c.green + .072f * c.blue
        fun f(v: Float) = (g + (v - g) * VIVID).coerceIn(0f, 1f)
        return Color(f(c.red), f(c.green), f(c.blue))
    }
    @Test fun smallWordsKeepTheirContrast() {
        for (k in Colours.entries.filter { !it.dark.dots }) for (light in listOf(false, true)) { val s = k.skin(light); for (t in Tone.entries) for (floating in listOf(false, true)) {
            val c = Color(t.shade(light)); val behind = vivid(c.copy(RIBBON * .6f).compositeOver(c.copy(WASH).compositeOver(Color(s.paper))))
            val glass = (if (light) Color.White else Color(s.panelLow)).copy(tintOf(light, floating)).compositeOver(behind)
            assertTrue("$k light=$light $t floating=$floating: ${ratio(Color(s.muted), glass)}", ratio(Color(s.muted), glass) >= 4.5f); assertTrue(ratio(Color(s.ink), glass) >= 7f)
        } }
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [35])
class DotWordsTest {
    private fun ratio(a: Long, b: Long) = listOf(Color(a).luminance(), Color(b).luminance()).sortedDescending().let { (x, y) -> (x + .05f) / (y + .05f) }
    @Test fun wordsAndMarksStandOut() { for (s in listOf(Lamp, Sheet)) {
        for (behind in listOf(s.paper, s.panelTop, s.sunk)) { for (word in listOf(s.muted, s.soft, s.ink, s.signal, s.bad)) assertTrue("light=${s.light} ${word.toString(16)} on ${behind.toString(16)}: ${ratio(word, behind)}", ratio(word, behind) >= 4.5f) }
        for (t in Tone.entries) assertTrue("light=${s.light} $t", ratio(t.shade(s.light, true), s.panelTop) >= 3f); assertTrue(ratio(s.signalInk, s.signal) >= 7f)
    } }
    @Test fun wordsStandOutOverTheLines() { for (s in listOf(Lamp, Sheet)) for (t in Tone.entries) {
        val line = Color(t.shade(s.light, true)).copy(DOT_LINES).compositeOver(Color(s.paper)); val card = Color(s.panelTop).copy(DOT_CARD).compositeOver(line)
        for (word in listOf(s.muted, s.soft, s.ink, s.bad)) assertTrue("light=${s.light} $t ${word.toString(16)}", ratio(word, card.toArgb().toLong() and 0xFFFFFFFFL) >= 4.5f)
    } }
}

class MoodTest {
    @Test fun theDayDecidesTheLight() {
        assertEquals(Mood.STEADY, DayMood.of(59, false, false)); assertEquals(Mood.STRONG, DayMood.of(67, false, false)); assertEquals(Mood.LOW, DayMood.of(33, false, false))
        assertEquals("a warning outranks a good number", Mood.LOW, DayMood.of(80, true, false)); assertEquals(Mood.STEADY, DayMood.of(null, false, false)); assertEquals(Mood.EVENING, DayMood.of(20, true, true))
        assertFalse(DayMood.evening(LocalTime.of(17, 59))); assertTrue(DayMood.evening(LocalTime.of(18, 0))); assertFalse(DayMood.evening(LocalTime.of(0, 30)))
    }
    @Test fun headlinesSayOnlyWhatIsKnown() {
        assertEquals("A steady day" to "You slept 7 h 55, close to your need.", DayMood.headline(Mood.STEADY, 7 + 55 / 60.0, 8.0)); assertEquals("Take it easy" to "You slept 5 h 40, 2 h 20 short of your need.", DayMood.headline(Mood.LOW, 5 + 40 / 60.0, 8.0))
        assertEquals("You slept 9 h 00, more than your need.", DayMood.headline(Mood.STRONG, 9.0, 8.0)!!.second); assertNull(DayMood.headline(Mood.STEADY, null, 8.0)); assertNull(DayMood.headline(Mood.EVENING, 8.0, 8.0))
        assertEquals("Take it easy", DayMood.headline(Mood.STRONG, 9.0, 8.0, unwell = true)!!.first)
    }
    @Test fun slowDownComesTwoHoursBeforeBed() {
        assertEquals("Your evening", DayMood.evening(-.5, LocalTime.of(18, 0))); assertEquals("Time to slow down", DayMood.evening(-.5, LocalTime.of(21, 30))); assertEquals("a bedtime after midnight", "Your evening", DayMood.evening(1.0, LocalTime.of(22, 30)))
        assertEquals("Your evening", DayMood.evening(null, LocalTime.of(23, 0)))
    }
}

@Config(sdk = [35], qualifiers = "w400dp-h1500dp-xhdpi")
class DayDarkTest : DayOfTest("DARK", "dark")
@Config(sdk = [35], qualifiers = "w400dp-h1500dp-xhdpi")
class DayLightTest : DayOfTest("LIGHT", "light")
/** Today in the morning and in the evening. All readings are made up. */
abstract class DayOfTest(private val mode: String, private val name: String) : ScreenTest() {
    @After fun clock() { DayMood.now = { LocalTime.now() } }
    private fun at(h: Int, change: (Context) -> Unit = {}, check: (ActivityScenario<MainActivity>) -> Unit) {
        DayMood.now = { LocalTime.of(h, 30) }
        val c = ApplicationProvider.getApplicationContext<Context>(); c.getSharedPreferences("look", 0).edit().putString("mode", mode).putBoolean("toured", true).commit(); fillDays(c); change(c); RepRaw(c).saveBattery(RepProtocol.Battery(82, 0)); lateinit var vm: MainViewModel
        ActivityScenario.launch(MainActivity::class.java).use { s -> s.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[MainViewModel::class.java] }; rule.waitForIdle()
            rule.waitUntil(20_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); vm.battery != null }; check(s) }
    }
    private fun top(vararg text: String) = text.flatMap { rule.onAllNodesWithText(it).fetchSemanticsNodes() }.minOf { it.positionInRoot.y }
    @Test fun morning() = at(9) { s -> assertTrue("recovery comes first", top("Recovery") < top("Effort")); s.shot("day-morning-$name") }
    /** A short night with a high resting pulse. */
    private fun worn(c: Context) { val t = java.time.LocalDate.now(); val s = Store(c).open().saved
        Store(c).save(s.copy(history = s.history + (t to s.history.getValue(t) + mapOf(Metric.SLEEP to 4.2, Metric.WAKE to s.history.getValue(t).getValue(Metric.BED) + 4.6, Metric.RHR to 74.0, Metric.HRV to 28.0, Metric.RESP to 17.5)))) }
    @Test fun lowDay() = at(9, ::worn) { s -> s.shot("day-low-$name"); rule.onNodeWithText("Take it easy").assertExists(); rule.onNodeWithText("Take it easier").assertExists() }
    @Test fun evening() = at(20) { s -> assertTrue("what is left comes first", top("Your evening", "Time to slow down").let { it < top("Effort") && it < top("Recovery") }); s.shot("day-evening-$name") }
}
