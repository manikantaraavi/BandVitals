package com.repvitals

import android.provider.AlarmClock
import com.repvitals.RepProtocol.sub
import androidx.compose.ui.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DayLogTest {
    private val t = LocalDate.now().minusDays(2); private val p = Profile(LocalDate.of(1995, 5, 5), true, 178.0, 76.0, 8.0)
    @Test fun aRideMarkedNoWorkoutLeavesTheEffort() {
        // A quiet day at 60 with an hour at 140 from 9:00. One value every 30 seconds.
        val all = listOf(RepProtocol.Series(t, RepProtocol.M_HR, RepProtocol.parse(series(ByteArray(2880) { if (it in 1080 until 1200) 140.toByte() else 60 }))!!))
        fun load(vararg s: DayLog.Span) = RepProtocol.daily(all, p, skip = s.toList())[t]!![Metric.TRIMP]!!
        val full = load(); val none = load(DayLog.Span(t.atTime(9, 0), t.atTime(10, 0))); val half = load(DayLog.Span(t.atTime(9, 0), t.atTime(9, 30))); assertTrue("$full $half $none", full > 40 && none < 2 && half in full * .4..full * .6)
    }
    private fun series(b: ByteArray) = sub(3, b)
    @Test fun skippingCanBeTakenBackAndIsKept() {
        val f = File.createTempFile("daylog", ".json").apply { delete() }; val l = DayLog(f); val a = t.atTime(9, 0); val b = t.atTime(9, 40)
        l.skip(a, b); l.skip(a, b); assertEquals(1, l.data.skipped.size); assertTrue("the band's own time for it differs a little", l.isSkipped(a.minusMinutes(3), b.minusMinutes(5))); assertFalse(l.isSkipped(b, b.plusMinutes(40)))
        l.feel(t, 2); assertEquals(l.data, DayLog(f).data); l.count(a, b); l.feel(t, 2); assertEquals(DayLog.Data(), DayLog(f).data); l.feel(t, 9); assertTrue(l.data.feel.isEmpty()); f.writeText("{x"); assertEquals(DayLog.Data(), DayLog(f).data); f.delete()
    }
    @Test fun feelingIsComparedOnlyWithEnoughMornings() {
        val feel = (0L..7L).associate { t.minusDays(it) to if (it < 4) 5 else 1 }; fun score(d: LocalDate) = if (d > t.minusDays(4)) 80 else 40
        assertEquals(DayLog.Match(80.0, 40.0), DayLog.match(feel, ::score)); assertTrue(DayLog.match(feel, ::score)!!.fits); assertFalse(DayLog.match(feel) { 60 }!!.fits); assertNull(DayLog.match(feel - t, ::score)); assertNull(DayLog.match(feel) { null })
        assertNotNull(DayLog.clash(5, 20)); assertNotNull(DayLog.clash(1, 90)); assertNull(DayLog.clash(3, 20)); assertNull(DayLog.clash(5, 50)); assertNull(DayLog.clash(null, 20))
    }
    @Test fun updatesOpenOverTheApp() {
        val i = Update.sheet(Update.link("1.1.18", listOf("arm64-v8a"))); assertEquals(android.content.Intent.ACTION_VIEW, i.action); assertTrue("asks the browser for a sheet", i.extras!!.containsKey("android.support.customtabs.extra.SESSION")); assertEquals("manikantaraavi.github.io", i.data!!.host)
    }
    @Test fun theAlarmIsSilentAndOnTime() {
        fun at(w: Double) = SilentAlarm.intent(w).let { it.getIntExtra(AlarmClock.EXTRA_HOUR, -1) to it.getIntExtra(AlarmClock.EXTRA_MINUTES, -1) }
        assertEquals(6 to 55, at(6.0 + 55 / 60.0)); assertEquals(23 to 30, at(-.5)); assertEquals(0 to 0, at(24.0)); val i = SilentAlarm.intent(7.0); assertTrue(i.getBooleanExtra(AlarmClock.EXTRA_VIBRATE, false)); assertEquals("silent", i.getStringExtra(AlarmClock.EXTRA_RINGTONE))
    }
}

/** The new parts in the running app, in both looks. */
class DayDarkScreenTest : DayScreenTest("DARK", "")
class DayLightScreenTest : DayScreenTest("LIGHT", "light-")
abstract class DayScreenTest(private val mode: String, private val prefix: String) : ScreenTest() {
    @Test fun checkInAlarmAndRide() {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>(); val t = LocalDate.now()
        c.getSharedPreferences("look", 0).edit().putString("mode", mode).putBoolean("toured", true).commit(); fillDays(c)
        Store(c).let { s -> s.load().let { x -> s.save(x.copy(bandAddress = "00:11:22:33:44:55", history = x.history + (t to x.history.getValue(t) - Metric.TRIMP))) } }
        RepRaw(c).save(t, 2, replyBytes(t, 2, sub(3, ByteArray(1440) { m -> (if (m in 600 until 660) 140 else if (m < 400) 54 else 70).toByte() })))
        lateinit var vm: MainViewModel; fun SemanticsNodeInteraction.tap() { performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.waitForIdle() }
        fun load() = vm.days[t]?.get(Metric.TRIMP) ?: 0.0
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[MainViewModel::class.java] }
            rule.waitUntil(20_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); vm.pulse.containsKey(t) && load() > 40 }
            if (java.time.LocalTime.now().hour >= 4) { rule.onNodeWithText("Good").tap(); assertEquals(4, vm.dayLog.data.feel[t]) }
            rule.onNodeWithText("Silent alarm for", substring = true).tap(); s.shot("${prefix}d1-today")
            assertEquals(AlarmClock.ACTION_SET_ALARM, org.robolectric.Shadows.shadowOf(c).nextStartedActivity?.action)
            s.onActivity { vm.goTo = 2 }; rule.waitForIdle(); val full = load(); rule.onNodeWithText("Not a workout").tap()
            rule.waitUntil(20_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); load() < full / 2 }; rule.onNodeWithText("Not counted").assertExists(); s.shot("${prefix}d2-ride")
            rule.onNodeWithText("Count it again").tap(); rule.waitUntil(20_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); load() == full }
        }
    }
}
