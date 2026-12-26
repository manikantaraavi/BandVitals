package com.repvitals

import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime

/** What the app says and advises must fit the day, and one page must never say two things. */
class AdviceTest {
    private val t = LocalDate.of(2026, 12, 24); private val p = Profile(LocalDate.of(1990, 3, 5), true, 175.0, 74.0)
    private val night = mapOf(Metric.RESP to 14.0, Metric.SLEEP to 7.6, Metric.BED to -1.0, Metric.WAKE to 7.0, Metric.AWAKE to .4)
    private val fit: Days = (1L..30L).associate { t.minusDays(it) to night + mapOf(Metric.HRV to 79.0 + it % 3, Metric.RHR to 53.0 + it % 3, Metric.TRIMP to 60.0 + it % 5 * 10) }
    private fun morning(d: Days, unwell: Boolean = false, cut: Boolean = false) = Coach.facts(d, p, t, Coach.Slot.MORNING, unwell = unwell, cut = cut)

    @Test fun aLightDayNeverAsksForAWorkout() {
        val low = fit + (t to night + mapOf(Metric.HRV to 60.0, Metric.RHR to 54.0, Metric.TRIMP to 5.0, Metric.STEPS to 3000.0)); val am = morning(low); val pm = Coach.facts(low, p, t, Coach.Slot.EVENING, LocalTime.of(20, 15))
        assertTrue("$am", am.any { "take it easier" in it }); assertTrue("$am", am.none { it.startsWith("Aim for") }); assertTrue("$pm", pm.none { "under today's target" in it })
    }
    @Test fun threeHoursOfSleepIsNoHardDay() { val am = morning(fit + (t to night + mapOf(Metric.HRV to 92.0, Metric.RHR to 52.0, Metric.SLEEP to 3.0, Metric.BED to 3.8))); assertTrue("$am", am.none { "harder day" in it || it.startsWith("Aim for") }) }
    @Test fun feelingAwfulOutranksTheScore() { val good = fit + (t to night + mapOf(Metric.HRV to 92.0, Metric.RHR to 52.0, Metric.SLEEP to 8.0))
        assertTrue(morning(good).any { "harder day" in it }); morning(good, unwell = true).let { am -> assertTrue("$am", am.none { "harder day" in it || it.startsWith("Aim for") } && am.any { "don't feel well" in it }) } }
    @Test fun aCutNightIsNotCalledShort() {
        val bins = List(288) { if (it < 25) 52.0 else if (it < 96) null else 70.0 }; val day = night + mapOf(Metric.SLEEP to 3.0, Metric.WAKE to 2.1); assertTrue(Findings.cut(bins, day, 8.0, false)); assertFalse(Findings.cut(List(288) { 60.0 }, day, 8.0, false))
        val am = morning(fit + (t to day), cut = true); assertTrue("$am", am.none { "less than your need" in it || "slept very little" in it }); assertTrue("$am", am.any { "stopped recording" in it })
    }
    @Test fun aiMayNotTurnTheAdviceRound() {
        val ill = listOf("You slept 7 h 36, a sleep score of 96.", "Your resting heart rate is on the high side and HRV is on the low side, so today is a good day to go easy.", "Recovery is 6.")
        assertTrue(Coach.acceptable("You slept 7 h 36. Today is a good day to go easy, so take a gentle walk.", ill)); assertFalse(Coach.acceptable("Good morning! You are fully charged, so go for a hard workout today.", ill)); assertFalse(Coach.acceptable("You may be getting sick, maybe a cold or the flu, so stay in bed.", ill))
    }
    @Test fun theMorningNoteWaitsUntilYouAreUp() {
        assertTrue(Coach.stillNight(6.9, LocalTime.of(7, 0))); assertFalse(Coach.stillNight(6.9, LocalTime.of(7, 30))); assertTrue(Coach.stillNight(5.5, LocalTime.of(6, 15))); assertTrue(Coach.stillNight(null, LocalTime.of(6, 0))); assertFalse(Coach.stillNight(null, LocalTime.of(9, 0)))
    }
    @Test fun aFeverPulseIsNotNormalWithoutHrv() {
        fun s(now: Double) = Scoring.recovery((1L..30L).associate { t.minusDays(it) to mapOf(Metric.RHR to 55.0, Metric.SLEEP to 7.5) } + (t to mapOf(Metric.RHR to now, Metric.SLEEP to 7.5)), t, 8.0)!!.value
        assertTrue("${s(75.0)}", s(75.0) < 34); assertTrue("${s(55.0)}", s(55.0) in 50..80); assertTrue(s(75.0) <= s(58.0) && s(58.0) < s(55.0))
    }
    @Test fun oneCrazyDayDoesNotHideAnIllness() {
        val good = (1L..30L).associate { t.minusDays(it) to mapOf(Metric.HRV to 47.0 + 3 * (it % 3), Metric.RHR to 54.0 + it % 3) }; val ill = t to mapOf(Metric.HRV to 38.0, Metric.RHR to 62.0, Metric.SLEEP to 7.0)
        assertEquals(Scoring.recovery(good + ill, t, 8.0)!!.value.toDouble(), Scoring.recovery(good + (t.minusDays(11) to mapOf(Metric.HRV to 150.0, Metric.RHR to 95.0)) + ill, t, 8.0)!!.value.toDouble(), 5.0)
    }
    @Test fun aZeroPulseIsNoReading() { val past = (1L..30L).associate { t.minusDays(it) to mapOf(Metric.HRV to 50.0, Metric.RHR to 55.0) }; val now = mapOf(Metric.HRV to 50.0, Metric.SLEEP to 7.5)
        assertEquals(Scoring.recovery(past + (t to now), t, 8.0)!!.value, Scoring.recovery(past + (t to now + (Metric.RHR to 0.0)), t, 8.0)!!.value) }
    @Test fun thePointsAddUpToTheScore() { for (v in 40..110 step 3) { val s = Scoring.recovery(fit + (t to night + mapOf(Metric.HRV to v.toDouble(), Metric.RHR to 54.0)), t, 8.0)!!; val sum = Scoring.points(s).sumOf { it.second }; assertTrue("$v: 60 and $sum is not ${s.value}", kotlin.math.abs(60 + sum - s.value) <= 2) } }
    @Test fun aMorningCheckIsNotComparedWithNights() {
        val nights = (1L..30L).associate { t.minusDays(it) to mapOf(Metric.RHR to 52.0) }; assertNull(Scoring.recovery(Saved(band = nights, check = mapOf(t to mapOf(Metric.RHR to 60.0))).merged(), t, 8.0))
        assertNotNull("only checks, compared with checks", Scoring.recovery(Saved(check = nights + (t to mapOf(Metric.RHR to 53.0))).merged(), t, 8.0))
    }
    @Test fun effortUsesTheKnownRestingPulse() {
        val d = LocalDate.of(2026, 12, 23); val q = Profile(LocalDate.of(1986, 12, 23), true, 178.0, 72.0); val b = ByteArray(1440) { m -> (if (m !in 480 until 1320) 0 else if (m in 540 until 600) 140 else if (m in 900 until 1020) 95 else 65).toByte() }
        fun load(known: Days) = RepProtocol.daily(listOf(reply(d, RepProtocol.M_HR, RepProtocol.sub(3, b))), q, java.time.ZoneId.of("Asia/Kolkata"), known = known).getValue(d).getValue(Metric.TRIMP)
        val real = Scoring.trimp(List(840) { it * 60_000L to (b[480 + it].toInt() and 0xff).toDouble() }, 42.0, q.maxHr(d), q.male, capMin = 2.0)
        assertEquals(real, load(mapOf(d to mapOf(Metric.RHR to 42.0))), 1.0); assertTrue(load(emptyMap()) < real * .7)
    }
    @Test fun oneAnswerAboutTheUsualRange() {
        val d = (0L..30L).associate { t.minusDays(it) to mapOf(Metric.RHR to if (it == 0L) 61.0 else 53.0 + 2 * (it % 3), Metric.SLEEP to 7.5) }
        assertEquals(morning(d).any { "above your usual range" in it }, "above" in Findings.questions(d, p, t, null).first { it.first == "Is my heart rate usual?" }.second)
        assertEquals(0, Insights.side(Metric.RHR, 61.0, 49.07..60.93)); assertEquals(1, Insights.side(Metric.RHR, 62.0, 49.07..60.93)); assertEquals(0, Insights.side(Metric.SPO2, 100.0, 94.0..98.0))
    }
    @Test fun birthdays() {
        val d = LocalDate.of(2026, 12, 26)
        fun q(b: LocalDate) = Profile(b, true, 175.0, 70.0)
        assertEquals(26, q(LocalDate.of(2000, 12, 26)).age(d).toInt()); assertEquals(25, q(LocalDate.of(2000, 12, 27)).age(d).toInt()); assertTrue(q(LocalDate.of(2008, 12, 26)).age(d) >= 18)
        val days = (0L..50L).associate { d.minusDays(it) to mapOf(Metric.STEPS to 10000.0, Metric.RHR to 55.0, Metric.SLEEP to 7.5) }; assertTrue(kotlin.math.abs(Insights.ageDirection(days, q(d.minusYears(60).minusDays(5)), d)!!) < .3)
    }
    @Test fun typedNumbers() { assertEquals(8500.0, typed("8,500", Metric.STEPS)!!, 0.0); assertEquals(8500.0, typed("8.500", Metric.STEPS)!!, 0.0); assertEquals(7.5, typed("7,5", Metric.SLEEP)!!, 0.0); assertEquals(7.25, typed("7.25", Metric.SLEEP)!!, 0.0); assertNull(typed("x", Metric.STEPS)) }
    @Test fun twoWatchesAreNotAveraged() { assertEquals(listOf(60.0), oneApp(listOf("com.noisefit" to 60.0, "other" to 40.0, "other" to 42.0))); assertEquals(listOf(40.0, 42.0), oneApp(listOf("x" to 90.0, "other" to 40.0, "other" to 42.0))) }
    @Test fun zonesStartWhereTheySay() { assertEquals(listOf(0, 1, 2, 3, 4, 5, 5), listOf(119.0, 120.0, 134.0, 148.0, 162.0, 176.0, 230.0).map { zoneOf(it, 50.0, 190.0) }); assertEquals(6, ZONES.size) }
    @Test fun activeMinutesNeedAStretch() {
        val rest = 53.0; val top = p.maxHr(t)
        fun at(x: Double) = rest + x * (top - rest)
        val days = (0L..6L).associate { t.minusDays(it) to mapOf(Metric.RHR to rest, Metric.WAKE to 7.0) }
        fun week(b: List<Double?>) = Insights.activeWeek(days.keys.associateWith { if (it == t) b else List<Double?>(288) { 60.0 } }, days, p, t)
        assertEquals(30, week(List(288) { if (it in 120 until 126) at(.5) else 60.0 })); assertEquals(60, week(List(288) { if (it in 120 until 126) at(.7) else 60.0 })); assertEquals("one moment, or asleep", 0, week(List(288) { if (it == 120 || it in 20..30) at(.7) else 60.0 })); assertNull(Insights.activeWeek(mapOf(t to List(288) { 60.0 }), days, p, t))
    }
    @Test fun theTableHoldsEveryDay() { val l = Findings.table(fit, 8.0).trim().lines(); assertEquals(31, l.size); assertTrue(l[1].startsWith("2026-11-24,")); assertEquals(l[0].count { it == ',' }, l[5].count { it == ',' }); assertFalse("NaN" in l.joinToString()) }
    @Test fun aWorkoutBelongsToTheDayItBegan() { val z = java.time.ZoneId.systemDefault(); assertEquals(t, Live.day(listOf(t.atTime(23, 10).atZone(z).toInstant().toEpochMilli() to 150.0, t.plusDays(1).atTime(0, 5).atZone(z).toInstant().toEpochMilli() to 120.0), t.plusDays(1))); assertEquals(t, Live.day(emptyList(), t)) }
    @Test fun aForgottenGymSessionEnds() { val g = Gym(90, 0L).setDone(600_000L, 120); assertFalse(g.forgotten(3_600_000L)); assertTrue(g.forgotten(4_300_000L)); assertFalse(g.startSet(4_000_000L).forgotten(4_300_000L)); assertFalse(g.finish(g.touched).forgotten(9_000_000L)) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class BackgroundTest {
    private val c = ApplicationProvider.getApplicationContext<android.app.Application>(); private val t = LocalDate.now(); private val p = Profile(LocalDate.of(1995, 5, 5), true, 178.0, 76.0, 8.0)
    private val nm = c.getSystemService(NotificationManager::class.java)
    @Before fun fresh() { nm.cancelAll(); shadowOf(nm).setNotificationsEnabled(true) }
    @Test fun restEndsWithABuzzEvenWithoutNotifications() { shadowOf(nm).setNotificationsEnabled(false); assertFalse("switched off in settings", Coach.allowed(c)); LiveService.ready(c, 2)
        assertTrue(shadowOf(c.getSystemService(android.os.VibratorManager::class.java).defaultVibrator).isVibrating); assertEquals(0, shadowOf(nm).allNotifications.size) }
    @Test fun aRecordingKeepsThePhoneAwake() { val s = org.robolectric.Robolectric.buildService(LiveService::class.java).create().startCommand(0, 1); val w = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock(); assertTrue(w != null && w.isHeld); s.destroy(); assertFalse(w!!.isHeld) }
    @Test fun deletingClearsTheShadeAndTheLook() {
        fillDays(c); c.getSharedPreferences("look", 0).edit().putBoolean("toured", true).putString("mode", "DARK").commit(); LocalAi.pick(c, LocalAi.Writer.RULES); val vm = MainViewModel(c)
        Coach.notify(c, Store(c).load().merged(), p, Coach.Slot.MORNING); assertEquals(1, shadowOf(nm).allNotifications.size)
        vm.deleteAll(); shadowOf(android.os.Looper.getMainLooper()).idle(); assertEquals(0, shadowOf(nm).allNotifications.size); assertFalse(vm.toured); assertEquals(Mode.PHONE, vm.mode)
    }
    @Test fun savedReadingsShowWhenTheAppOpens() {
        val y = t.minusDays(1); val main = shadowOf(android.os.Looper.getMainLooper())
        Store(c).save(Saved(profile = p, bandAddress = "AA:BB:CC:DD:EE:FF")); RepRaw(c).save(y, 2, replyBytes(y, 2, RepProtocol.sub(3, ByteArray(2880) { 60 })))
        val vm = MainViewModel(c); val end = System.currentTimeMillis() + 20_000
        while (vm.pulse.isEmpty() && vm.message == null && System.currentTimeMillis() < end) { Thread.sleep(50); main.idle() }
        assertNull(vm.message); assertTrue(y in vm.pulse)
    }
    @Test fun nothingComesBackWhenDeletedWhileWorking() {
        val y = t.minusDays(1); val main = shadowOf(android.os.Looper.getMainLooper())
        Store(c).save(Saved(profile = p, bandAddress = "AA:BB:CC:DD:EE:FF")); (0L..20L).forEach { d -> RepRaw(c).save(y.minusDays(d), 2, replyBytes(y.minusDays(d), 2, RepProtocol.sub(3, ByteArray(2880) { 60 }))) }
        val vm = MainViewModel(c); vm.deleteAll(); repeat(30) { Thread.sleep(100); main.idle() }; assertTrue("old pulse came back", vm.pulse.isEmpty()); assertTrue(RepRaw(c).load(y).isEmpty())
    }
    @Test fun chargeSwitchedOffIsOffEverywhere() { fillDays(c); Nudge.set(c, Nudge.Kind.CHARGE, false); Coach.notify(c, Store(c).load().merged(), p, Coach.Slot.EVENING, battery = 20)
        assertFalse("Charge it" in shadowOf(nm).allNotifications.single().extras.getCharSequence("android.text").toString()) }
    @Test fun windDownSurvivesARestart() {
        val mine = c.getSystemService(android.app.AlarmManager::class.java); val am = shadowOf(mine); val day = t.plusDays(1); val days: Days = (0L..13L).associate { day.minusDays(it) to mapOf(Metric.SLEEP to 8.0, Metric.BED to -1.0, Metric.WAKE to 7.0, Metric.AWAKE to .5) }
        Nudge.plan(c, days, p, day.atTime(18, 0)); assertEquals(1, am.scheduledAlarms.size); am.scheduledAlarms.toList().forEach { mine.cancel(it.operation!!) }; assertEquals(0, am.scheduledAlarms.size)
        WakeAgain().onReceive(c, android.content.Intent(android.content.Intent.ACTION_BOOT_COMPLETED)); assertEquals(1, am.scheduledAlarms.size)
    }
    @Test fun aWidgetSaysWhichDayItShows() { RepRaw(c).markRead(); assertTrue(Glance.read(c).read!!.contains(t.format(java.time.format.DateTimeFormatter.ofPattern("EEE")))) }
    @Test fun aHalfDownloadKeepsTheOldModel() {
        fun f(n: String, k: Int) = java.io.File(c.cacheDir, n).apply { writeBytes("LITERTLM".toByteArray() + ByteArray(k)) }
        fun uri(f: java.io.File) = android.net.Uri.fromFile(f)
        val old = f("b.litertlm", 5000); val half = f("gemma-4-E2B-it.litertlm", 9000); LocalAi.take(c, uri(old), "b", old.length()) {}
        try { LocalAi.take(c, uri(half), "gemma-4-E2B-it", half.length()) {}; fail() } catch (e: IllegalArgumentException) { }; assertEquals("b", LocalAi.name(c)); assertEquals(5008, LocalAi.file(c).length()); LocalAi.clear(c)
    }
    @Test fun aCorrectionReachesTheNoteAtOnce() {
        fillDays(c); LocalAi.pick(c, LocalAi.Writer.RULES); val vm = MainViewModel(c); vm.setManual(t, mapOf(Metric.SLEEP to 4.0, Metric.STEPS to 1234.0)); vm.refreshNote(); vm.startRepLive(auto = true); assertTrue(vm.repLive)
        vm.setManual(t, mapOf(Metric.SLEEP to 7.5, Metric.STEPS to 9876.0)); vm.refreshNote(); val s = vm.note!!.first; vm.stopRepLive(); assertTrue(s, "7 h 30" in s || "9,876" in s)
    }
}
