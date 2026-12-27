package com.repvitals

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.*
import java.io.File
import java.time.LocalDate

/**
 * Open the real activity and save pictures to app/build/screens. One test per class: AndroidX caches the
 * first Application per process, so each needs its own process (forkEvery = 1 in build.gradle.kts).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h2300dp-xhdpi")
abstract class ScreenTest {
    @get:Rule val rule = createEmptyComposeRule()

    /** The library keeps the first app it sees for as long as the process lives. On a phone there is only one; here every test has its own, and would read the files of the test before it. */
    @org.junit.Before fun ownApp() {
        val f = androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory::class.java
        val kept = f.declaredFields.filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == f }; check(kept.isNotEmpty()) { "The library changed: look for where it keeps the app now" }
        kept.forEach { it.isAccessible = true; it.set(null, null) }
    }

    /** The orb animates forever otherwise, and the test would never see an idle screen. */
    @org.junit.Before fun noAnimations() {
        android.provider.Settings.Global.putFloat(ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    protected fun ActivityScenario<MainActivity>.shot(name: String) {
        rule.waitForIdle()
        onActivity { a ->
            val v = a.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bmp))
            val f = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

}

class SetupScreenTest : ScreenTest() {
    @Test fun setupThenEmpty() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.shot("0-setup")
            rule.onNodeWithText("Birth date (DD/MM/YYYY)").performTextInput("05/03/1990")
            rule.onNodeWithText("Male").performClick()
            rule.onNodeWithText("Height (cm)").performTextInput("175")
            rule.onNodeWithText("Weight (kg)").performTextInput("74")
            rule.onNodeWithText("Save").performClick()
            rule.onNodeWithText("No readings yet").assertExists()
            s.shot("1-empty")
            rule.onNodeWithText("Enter by hand").performClick()
            rule.onNodeWithText("Resting heart rate (bpm)").performTextInput("58")
            s.shot("1b-manual")
            rule.onNodeWithText("Save").performClick()
            rule.onNodeWithText("58 bpm").assertExists()
            rule.onNodeWithText("Learning your baseline: 5 more days needed").assertExists()
        }
        val again = Store(ApplicationProvider.getApplicationContext()).load()
        assertEquals(LocalDate.of(1990, 3, 5), again.profile!!.birth)
        assertEquals(58.0, again.manual[LocalDate.now()]!![Metric.RHR]!!, 0.0)
    }

}

class TabsScreenTest : TabsTest("DARK", "")
class TabsLightScreenTest : TabsTest("LIGHT", "light-")

abstract class TabsTest(private val mode: String, private val prefix: String) : ScreenTest() {
    @Test fun allTabsWithData() {
        ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("look", 0).edit().putString("mode", mode).commit()
        val t = LocalDate.now()
        val r = java.util.Random(4)
        Store(ApplicationProvider.getApplicationContext()).save(Saved(
            Profile(LocalDate.of(1990, 3, 5), true, 175.0, 74.0),
            (0L..29L).filter { it != 11L }.associate { t.minusDays(it) to mapOf(
                Metric.RHR to 56 + r.nextGaussian() * 2, Metric.HRV to 52 + r.nextGaussian() * 6, Metric.SLEEP to 7.1 + r.nextGaussian() * .6,
                Metric.BED to -1.0 + r.nextGaussian() * .6, Metric.WAKE to 6.6 + r.nextGaussian() * .4, Metric.SKIN_TEMP to 34.4 + r.nextGaussian() * .2, Metric.DEEP to 1.3, Metric.REM to 1.6, Metric.AWAKE to .5, Metric.STEPS to 8200 + r.nextGaussian() * 1800,
                Metric.TRIMP to 60 + r.nextGaussian() * 20, Metric.RESP to 14.5 + r.nextGaussian() * .4, Metric.SPO2 to 97.0) },
            phone = mapOf(t.minusDays(3) to mapOf(Metric.STEPS to 2500.0)), band = mapOf(t to mapOf(Metric.NAP to 1.25), t.minusDays(3) to mapOf(Metric.STEPS to 7000.0)), bandAddress = "00:11:22:33:44:55"))
        // Stored band pulse for two days, so the strap and the day chart are drawn too.
        val raw = RepRaw(ApplicationProvider.getApplicationContext())
        fun hr(d: LocalDate, until: Int) = raw.save(d, 2, replyBytes(d, 2, com.repvitals.RepProtocol.sub(3, ByteArray(1440) { m ->
            val h = m / 60.0; (if (m >= until) 255 else if (h in 9.0..9.6) 0 else (if (h < 6.6 || h > 23) 54 + 3 * Math.sin(h * 3) else if (h in 18.2..19.0) 138 + 12 * Math.sin(h * 40) else 78 + 14 * Math.sin(h * 2.3) + 6 * r.nextGaussian()).toInt()).toByte() })))
        hr(t.minusDays(1), 1440); hr(t, 1200)
        fun P(n: Int, v: Long) = com.repvitals.RepProtocol.int(n, v)
        fun S(n: Int, b: ByteArray) = com.repvitals.RepProtocol.sub(n, b)
        for (d in listOf(t.minusDays(1), t)) {
            val start = d.atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond() - 51 * 60; var at = start; var list = ByteArray(0)
            for ((k, m) in listOf(1 to 20, 2 to 45, 1 to 40, 3 to 20, 0 to 6, 1 to 60, 2 to 33, 3 to 36, 1 to 50, 0 to 14, 1 to 42, 3 to 40, 1 to 30, 0 to 4, 1 to 22)) { list += S(1, P(1, at) + P(2, m * 60L) + P(3, k.toLong())); at += m * 60 }
            raw.save(d, 15, replyBytes(d, 15, P(2, 1) + P(3, start) + P(4, at) + P(5, 438 * 60) + P(6, 480 * 60) + P(7, 11 * 60) + P(10, 24 * 60) + P(11, 264 * 60) + P(12, 78 * 60) + P(13, 96 * 60) + S(14, list)))
            raw.save(d, 21, replyBytes(d, 21, S(3, ByteArray(96) { (if (it < 28) 45 + it * 2 else if (it > 78) 255 else 100 - (it - 28)).toByte() })))
            raw.save(d, 22, replyBytes(d, 22, S(3, ByteArray(288) { (if (it < 84 || it > 238) 0 else 35 + 20 * Math.sin(it / 13.0)).toInt().toByte() })))
            raw.save(d, 0, replyBytes(d, 0, S(3, ByteArray(48) { if (it % 2 == 0) 1 else (it * 3).toByte() }) + S(5, ByteArray(48) { if (it % 2 == 0) 0 else 120 }) + P(10, 1840)))
            raw.save(d, 23, replyBytes(d, 23, S(3, ByteArray(24) { (if (d == t) 74 - it / 2 else 88 - it / 2).toByte() })))
        }
        raw.save(t, 16, replyBytes(t, 16, S(2, S(1, P(1, 1) + P(2, t.atTime(15, 0).atZone(java.time.ZoneId.systemDefault()).toEpochSecond()) + P(3, t.atTime(16, 25).atZone(java.time.ZoneId.systemDefault()).toEpochSecond()) + P(4, 5100)))))
        for (i in 2L..6L) raw.save(t.minusDays(i), 23, replyBytes(t.minusDays(i), 23, S(3, ByteArray(24) { h -> (30 + i * 11 - h * (8 + i % 3) / 24).toByte() })))
        raw.saveBattery(com.repvitals.RepProtocol.Battery(64, 2))
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            rule.waitUntil(10_000) { rule.onAllNodesWithText("6 pm").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Show 4 more").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.waitForIdle()
            rule.onNodeWithText("Is my heart rate usual?").performScrollTo().performClick()
            rule.onAllNodes(hasText("HRV", substring = true) and hasClickAction()).onFirst().performClick()
            listOf("Today", "Sleep", "Activity", "Trends", "Band").forEachIndexed { i, tab ->
                rule.onAllNodesWithText(tab).onLast().performClick()
                s.shot("$prefix${i + 2}-$tab")
            }
            // Every page behind the Band menu opens, and Back returns to the menu.
            for (page in BandPage.entries) { rule.onAllNodes(hasText(page.title) and hasClickAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.waitForIdle(); rule.onNodeWithContentDescription("Back to Band").assertExists(); s.shot("${prefix}b-${page.name}")
                if (page.ordinal % 2 == 0) rule.onNodeWithContentDescription("Back to Band").performClick() else s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle(); rule.onNodeWithText("Read my band").assertExists() }
            // A wrong nap can be corrected, and the correction survives the next band read.
            rule.onAllNodesWithText("Sleep").onLast().performClick()
            rule.onNodeWithText("Correct the nap time").performScrollTo().performClick()
            rule.onNodeWithText("Hours").performScrollTo().performTextInput("2"); rule.onNodeWithText("Minutes").performTextInput("5")
            rule.onNodeWithText("Save nap").performScrollTo().performClick()
            rule.onNodeWithText("You entered this.", substring = true).assertExists()
            Store(ApplicationProvider.getApplicationContext()).load().let { x -> assertEquals(125 / 60.0, x.manual[t]!![Metric.NAP]!!, 1e-9)
                assertEquals(125 / 60.0, x.with(mapOf(t to mapOf(Metric.NAP to .67, Metric.RHR to 55.0)), PhoneDays(emptyMap(), emptyMap()), false).merged().getValue(t).getValue(Metric.NAP), 1e-9) }
            s.shot("${prefix}nap")
            // Sliding the bar picks another wake-up time, and the bedtime follows by the same amount.
            fun plan() = rule.onNodeWithContentDescription("Planned sleep", substring = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].single()
            rule.onNodeWithContentDescription("Planned sleep", substring = true).performScrollTo(); rule.onNodeWithText("Your schedule").performScrollTo(); rule.waitForIdle(); val first = plan()
            fun top() = rule.onNodeWithContentDescription("Planned sleep", substring = true).fetchSemanticsNode().positionInRoot.y
            val at = top()
            rule.onNodeWithContentDescription("Planned sleep", substring = true).performTouchInput { down(center); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(12f, 0f)) }; up() }
            rule.waitForIdle(); val later = plan(); org.junit.Assert.assertNotEquals(first, later); assertEquals("the bar stays under the finger", at, top(), .5f)
            fun mins(x: String) = x.removePrefix("Planned sleep, ").split(" to ").map { c -> java.time.LocalTime.parse(c.uppercase(), java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)).toSecondOfDay() / 60 }
            assertEquals(Math.floorMod(mins(first)[1] - mins(first)[0], 1440).toDouble(), Math.floorMod(mins(later)[1] - mins(later)[0], 1440).toDouble(), 5.0); assertTrue(Math.floorMod(mins(later)[1] - mins(first)[1], 1440) in 5..240)
            s.shot("${prefix}slide")
            rule.onNodeWithText("Back to my usual wake time").performScrollTo().performClick(); rule.waitForIdle(); assertEquals(first, plan())
            // One step back on Today, and every tab shows that same day.
            rule.onAllNodesWithText("Today").onLast().performClick()
            rule.onNodeWithContentDescription("Day before").performScrollTo().performClick()
            val y = t.minusDays(1).format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy"))
            listOf("Today", "Sleep", "Activity", "Trends").forEachIndexed { i, tab ->
                rule.onAllNodesWithText(tab).onLast().performClick()
                rule.waitForIdle()
                rule.onAllNodesWithText(y, substring = true).onFirst().assertExists()
                s.shot("${prefix}back-${i + 2}-$tab")
            }
            rule.onAllNodesWithText("Live heart rate").assertCountEquals(0)
            rule.onNodeWithText("Back to today").performScrollTo().performClick()
            rule.onNodeWithText("Today, " + t.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy"))).assertExists()
        }
    }
}
