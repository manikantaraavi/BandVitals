package com.repvitals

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
    @Test fun aRideMarkedHalfwayCanBeMarkedWhole() {
        val f = File.createTempFile("daylog", ".json").apply { delete() }; val l = DayLog(f); val a = t.atTime(9, 0); val b = t.atTime(10, 0)
        l.skip(a, a.plusMinutes(40)); assertFalse("20 minutes of it still count", l.isSkipped(a, b)); l.skip(a, b); assertTrue(l.isSkipped(a, b)); l.count(a, b); assertFalse(l.isSkipped(a, b)); f.delete()
    }
    @Test fun anAlarmPassedByAFlightDoesNotRingLater() {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>(); val am = org.robolectric.Shadows.shadowOf(c.getSystemService(android.app.AlarmManager::class.java)); val z = java.util.TimeZone.getDefault(); Wake.clear(c)
        try { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Kolkata")); assertTrue(Wake.set(c, java.time.LocalDateTime.now().plusHours(2)))
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Tokyo")); WakeAgain().onReceive(c, android.content.Intent(android.content.Intent.ACTION_TIMEZONE_CHANGED))
            assertNull(Wake.at); assertEquals(0, am.scheduledAlarms.size)
        } finally { java.util.TimeZone.setDefault(z); Wake.clear(c) }
    }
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
        l.feel(t, 2); assertEquals(l.data, DayLog(f).data); l.count(a, b); l.feel(t, 2); assertEquals(DayLog.Data(), DayLog(f).data); l.feel(t, 9); assertTrue(l.data.feel.isEmpty())
        // Marked while it was going on, then again when it was over: counting it again takes both back.
        l.skip(a, a.plusMinutes(30)); l.skip(a, a.plusHours(2)); assertEquals(2, l.data.skipped.size); l.skip(b.plusHours(5), b.plusHours(6)); l.count(a, a.plusHours(2)); assertEquals(listOf(DayLog.Span(b.plusHours(5), b.plusHours(6))), l.data.skipped); f.writeText("{x"); assertEquals(DayLog.Data(), DayLog(f).data); f.delete()
    }
    @Test fun feelingIsComparedOnlyWithEnoughMornings() {
        val feel = (0L..7L).associate { t.minusDays(it) to if (it < 4) 5 else 1 }; fun score(d: LocalDate) = if (d > t.minusDays(4)) 80 else 40
        assertEquals(DayLog.Match(80.0, 40.0), DayLog.match(feel, ::score)); assertTrue(DayLog.match(feel, ::score)!!.fits); assertFalse(DayLog.match(feel) { 60 }!!.fits); assertNull(DayLog.match(feel - t, ::score)); assertNull(DayLog.match(feel) { null })
        assertNotNull(DayLog.clash(5, 20)); assertNotNull(DayLog.clash(1, 90)); assertNull(DayLog.clash(3, 20)); assertNull(DayLog.clash(5, 50)); assertNull(DayLog.clash(null, 20))
    }
    @Test fun theAlarmIsKeptRingsOnceAndStops() {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>(); val am = org.robolectric.Shadows.shadowOf(c.getSystemService(android.app.AlarmManager::class.java)); Wake.clear(c)
        val now = t.atTime(22, 0); assertEquals(t.plusDays(1).atTime(6, 45), Wake.next(java.time.LocalTime.of(6, 45), now)); assertEquals(t.atTime(22, 30), Wake.next(java.time.LocalTime.of(22, 30), now)); assertEquals(t.plusDays(1).atTime(22, 0), Wake.next(java.time.LocalTime.of(22, 0), now))
        assertEquals("In 8 h 45 min", Wake.left(t.plusDays(1).atTime(6, 45), now)); assertEquals("In 5 min", Wake.left(now.plusMinutes(5), now)); assertEquals("In less than a minute", Wake.left(now, now))
        val at = java.time.LocalDateTime.now().plusHours(3).withNano(0); assertTrue(Wake.set(c, at)); assertEquals(at.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), am.nextScheduledAlarm!!.alarmClockInfo!!.triggerTime)
        Wake.set(c, at.plusHours(1)); assertEquals("changing the time leaves one alarm", 1, am.scheduledAlarms.size)
        // After a restart Android has forgotten it.
        c.getSystemService(android.app.AlarmManager::class.java).cancelAll(); assertEquals(0, am.scheduledAlarms.size); WakeAgain().onReceive(c, android.content.Intent(android.content.Intent.ACTION_BOOT_COMPLETED)); assertEquals(1, am.scheduledAlarms.size); assertEquals(at.plusHours(1), Wake.at)
        Wake.off(c); assertEquals(0, am.scheduledAlarms.size); assertNull(Wake.at); Wake.restore(c); assertNull(Wake.at)
        Wake.set(c, at); Wake.restore(c, at.plusHours(1)); assertNull("one that has gone by is dropped", Wake.at)
        val told = org.robolectric.Shadows.shadowOf(c.getSystemService(android.app.NotificationManager::class.java)); assertNotNull("and you are told", told.getNotification(84))
        Wake.set(c, at); Wake.restore(c, at.plusHours(1), tell = false); c.getSystemService(android.app.AlarmManager::class.java).cancelAll(); Wake.set(c, at); c.getSystemService(android.app.AlarmManager::class.java).cancelAll(); WakeAgain().onReceive(c, android.content.Intent(android.content.Intent.ACTION_LOCKED_BOOT_COMPLETED)); assertEquals("armed before the first unlock", 1, am.scheduledAlarms.size)
        assertTrue("nothing left in the locked place", c.getSharedPreferences("wake", 0).all.isEmpty())
        val v = org.robolectric.Shadows.shadowOf(c.getSystemService(android.os.Vibrator::class.java)); v.setHasVibrator(true); v.setHasAmplitudeControl(true)
        Wake.set(c, at); val s = org.robolectric.Robolectric.buildService(WakeService::class.java).create(); fun send(a: String) = s.get().onStartCommand(android.content.Intent(a), 0, 1)
        send(WakeService.RING); assertTrue(Wake.ringing); assertTrue(v.isVibrating); assertNull("it rings once", Wake.at); assertNotNull(org.robolectric.Shadows.shadowOf(s.get()).lastForegroundNotification)
        send(WakeService.LATER); assertNotNull(Wake.at); assertTrue(org.robolectric.Shadows.shadowOf(s.get()).isStoppedBySelf); s.destroy(); assertFalse(Wake.ringing); assertFalse(v.isVibrating); Wake.clear(c); assertEquals(0, am.scheduledAlarms.size)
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
            rule.onNodeWithText("Set an alarm").tap(); pop("${prefix}d0-time"); rule.onNodeWithText("Set alarm").tap(); assertNotNull(Wake.at); rule.onNodeWithText("Turn it off").assertExists(); s.shot("${prefix}d1-today")
            s.onActivity { vm.goTo = 1 }; rule.waitForIdle(); rule.onNodeWithText("Medium").tap(); assertEquals(Wake.Strength.MEDIUM, Wake.strength); s.onActivity { vm.goTo = 0 }; rule.waitForIdle()
            rule.onNodeWithText("Turn it off").tap(); assertNull(Wake.at); rule.onNodeWithText("Set an alarm").assertExists()
            s.onActivity { vm.goTo = 2 }; rule.waitForIdle(); val full = load(); rule.onNodeWithText("Not a workout").tap()
            rule.waitUntil(20_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); load() < full / 2 }; rule.onNodeWithText("Not counted").assertExists(); s.shot("${prefix}d2-ride")
            rule.onNodeWithText("Count it again").tap(); rule.waitUntil(20_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); load() == full }
        }
    }
    private fun pop(name: String) { val root = rule.onAllNodes(isRoot()).onLast().fetchSemanticsNode().root as androidx.compose.ui.node.RootForTest
        rule.runOnIdle { val v = (root as androidx.compose.ui.platform.ViewRootForTest).view; val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(b)); File("build/screens/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } } }
}
