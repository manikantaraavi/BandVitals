package com.repvitals

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.repvitals.RepProtocol.int
import com.repvitals.RepProtocol.sub
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Asleep 10 pm to 4 am, awake, asleep again 5 to 6 am, with syncs in between: one night of 7 hours, never a nap. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BrokenNightTest {
    @Test fun aShortDozeNeverWipesTheNight() = one(day(15 to sleep(-2.0, 6.0), 15 to sleep(14.0, 14.33)), 7.6)
    @Test fun aDozeOnTheSofaIsNotTheNight() {
        fun score(v: Map<Metric, Double>) = Scoring.sleep(v, 8.0, -1.5)!!.value
        val v = day(15 to sleep(-1.5, 6.5), 16 to nap(-3.75, -3.0)); val plain = day(15 to sleep(-1.5, 6.5))
        assertEquals(-1.5, v.getValue(Metric.BED), .01); assertEquals(.75, v[Metric.NAP] ?: 0.0, .01); assertTrue(score(v) >= score(plain))
    }
    @Test fun sleepByDayCountsWithoutANight() {
        fun d(a: Double, b: Double) = RepProtocol.daily(listOf(RepProtocol.decodeSeries(breath(t, a to b))!!), null)[t].orEmpty()
        assertEquals(1.5, d(14.0, 15.5)[Metric.NAP] ?: 0.0, .1); assertFalse(Metric.SLEEP in d(14.0, 15.5)); d(12.5, 19.5).let { assertEquals(7.0, it[Metric.SLEEP] ?: 0.0, .2); assertFalse("not twice", Metric.NAP in it) }
    }
    @Test fun anEveningNapSeenOnlyInBreathing() { val y = t.minusDays(1)
        assertEquals(1.0, day(15 to sleep(-25.0, -17.5), 15 to sleep(-1.0, 6.5), -19 to breath(y, 18.0 to 19.0))[Metric.NAP] ?: 0.0, .1)
        day(-19 to breath(y, 19.0 to 19.75, 23.0 to 24.0), 19 to breath(t, 0.0 to 6.5)).let { assertEquals(7.5, it.getValue(Metric.SLEEP), .1); assertEquals(-1.0, it[Metric.BED] ?: 99.0, .1) }
    }
    @Test fun anEarlyBedtimeCountsOnOneDay() { val y = t.minusDays(1)
        val s = Saved(band = mapOf(y to day(15 to sleep(-4.5, -1.0), on = y))).with(mapOf(y to mapOf(Metric.STEPS to 4000.0, Metric.TRIMP to 20.0), t to day(15 to sleep(-4.5, 5.0))), PhoneDays(emptyMap(), emptyMap()), false).merged()
        assertEquals(9.0, s.getValue(t).getValue(Metric.SLEEP), .1); assertFalse(Metric.SLEEP in s.getValue(y)); assertEquals(4000.0, s.getValue(y).getValue(Metric.STEPS), 0.0)
    }
    private val c = ApplicationProvider.getApplicationContext<Context>(); private val t = LocalDate.now(); private val z = ZoneId.systemDefault()
    @Before fun clean() { File(c.filesDir, "rep_raw").deleteRecursively() }
    private fun s(h: Double) = t.atStartOfDay(z).toEpochSecond() + (h * 3600).toLong()
    /** Half an hour of every ten hours awake, a fifth deep, a fifth REM. */
    private fun sleep(a: Double, b: Double, staged: Boolean = true): ByteArray { val n = ((b - a) * 3600).toLong()
        return replyBytes(t, 15, int(2, 1) + int(3, s(a)) + int(4, s(b)) + int(5, n) + if (staged) int(10, n / 20) + int(11, n - n / 20 - n / 5 * 2) + int(12, n / 5) + int(13, n / 5) else ByteArray(0)) }
    private fun nap(a: Double, b: Double) = replyBytes(t, 16, sub(2, sub(1, int(1, 1) + int(2, s(a)) + int(3, s(b)) + int(4, ((b - a) * 3600).toLong()))))
    private fun breath(d: LocalDate, vararg r: Pair<Double, Double>) = replyBytes(d, 19, sub(3, ByteArray(288) { i -> if (r.any { i / 12.0 >= it.first && i / 12.0 < it.second }) 14 else 0 }))
    private fun day(vararg m: Pair<Int, ByteArray>, on: LocalDate = t): Map<Metric, Double> { clean(); val raw = RepRaw(c); m.forEach { raw.save(if (it.first == -19) t.minusDays(1) else t, kotlin.math.abs(it.first), it.second) }; return RepProtocol.daily(raw.load(t.minusDays(1)), null).getValue(on) }
    private fun one(v: Map<Metric, Double>, hours: Double = 7.0, bed: Double = -2.0, wake: Double = 6.0) { assertEquals(hours, v.getValue(Metric.SLEEP), .1); assertEquals(bed, v.getValue(Metric.BED), .1); assertEquals(wake, v.getValue(Metric.WAKE), .1); assertFalse("not a nap", Metric.NAP in v) }

    @Test fun twoRecordsAreOneNight() {
        for (l in listOf(listOf(sleep(-2.0, 4.0), sleep(5.0, 6.0)), listOf(sleep(5.0, 6.0), sleep(-2.0, 4.0)))) { // whichever arrives first
            val v = day(15 to l[0], 15 to l[1]); one(v, 6.65); assertEquals("the hour up counts as awake", 1.35, v.getValue(Metric.AWAKE), .01); assertEquals(1.4, v.getValue(Metric.DEEP), .01) }
        val n = RepProtocol.nights(RepRaw(c).load(t)).getValue(t); assertEquals(2, n.parts.size); assertNull(n.inBed)
    }
    @Test fun aSecondPartListedAsANapIsStillTheNight() { val v = day(15 to sleep(-2.0, 4.0), 16 to nap(5.0, 6.0)); one(v, 6.7); assertEquals(1.3, v.getValue(Metric.AWAKE), .01); assertFalse("no stages for one part, so none shown", Metric.DEEP in v) }
    @Test fun aLongDaySleepListedAsANapIsTheNight() {
        one(day(16 to nap(9.5, 15.5)), 6.0, bed = 9.5, wake = 15.5)
        val short = day(16 to nap(13.0, 15.0)); assertEquals(2.0, short.getValue(Metric.NAP), .01); assertFalse(Metric.SLEEP in short)
        val both = day(15 to sleep(-2.0, 6.0), 16 to nap(12.0, 16.0)); assertEquals("with a night it stays a nap", 4.0, both.getValue(Metric.NAP), .01)
    }
    @Test fun aSecondPartSeenOnlyInBreathing() {
        one(day(15 to sleep(-2.0, 4.0), 19 to breath(t, 0.0 to 4.0, 5.0 to 6.0)), 6.7)
        one(day(15 to sleep(-2.0, 4.0), 19 to breath(t, 0.0 to 4.0, 4.5 to 6.0)), 7.2) // back asleep within the hour
        one(day(15 to sleep(-2.0, 4.0), 19 to breath(t, 0.0 to 6.0)), 7.7) // read at 4 while still asleep
        one(day(15 to sleep(-2.0, 4.0), 19 to breath(t, 0.0 to 4.3)), 5.7, wake = 4.0) // only an edge
        one(day(-19 to breath(t.minusDays(1), 22.0 to 24.0), 19 to breath(t, 0.0 to 4.0, 5.0 to 6.0))) // no sleep record at all
        one(day(-19 to breath(t.minusDays(1), 22.0 to 24.0), 19 to breath(t, 0.0 to 3.0, 4.75 to 6.0)), 6.25)
        one(day(-19 to breath(t.minusDays(1), 22.0 to 24.0), 19 to breath(t, 0.0 to 4.0), 16 to nap(5.0, 6.0)))
    }
    @Test fun thePulseShowsWhereItReallyEnds() {
        // Asleep 4:25 to 5:25, but the breathing readings stop at 5:05. The pulse rises on getting up.
        fun pulse(up: Double) = replyBytes(t, 2, sub(3, ByteArray(2880) { i -> val h = i / 120.0; (if (h < 4.0 || h >= 4.42 && h < up) 54 else 72).toByte() }))
        val rec = 15 to sleep(-2.0, 4.0); val b = 19 to breath(t, 0.0 to 4.0, 4.42 to 5.08)
        assertEquals(5.42, day(rec, b, 2 to pulse(5.42)).getValue(Metric.WAKE), .06); assertEquals("up at once", 5.08, day(rec, b, 2 to pulse(5.08)).getValue(Metric.WAKE), .09)
        assertEquals("never more than 20 minutes are added", 5.42, day(rec, b, 2 to pulse(9.0)).getValue(Metric.WAKE), .06)
        val v = day(15 to sleep(-2.0, 4.3), b, 2 to pulse(5.42)); assertEquals("never into the recorded part", 6.3 * .95 + 1.0, v.getValue(Metric.SLEEP), .1)
    }
    @Test fun aNapEntryThatRunsIntoTheRecordStillCounts() {
        val v = day(15 to sleep(-2.0, 4.08), 16 to nap(4.0, 5.42), 19 to breath(t, 0.0 to 4.0, 4.42 to 5.08)); assertEquals("the band's own end", 5.42, v.getValue(Metric.WAKE), .01); assertEquals(6.08 * .95 + 1.33, v.getValue(Metric.SLEEP), .03); assertFalse(Metric.NAP in v)
        assertEquals("the same nap twice still counts once", 1.0, day(15 to sleep(-2.0, 6.0), 15 to sleep(14.0, 15.05), 16 to nap(14.0, 15.1)).getValue(Metric.NAP), .06)
        assertTrue(RepProtocol.outline(RepProtocol.decodeSeries(nap(4.0, 5.42))!!).startsWith("entry (1: 1, 2: "))
    }
    @Test fun aFullerSharedNightWins() {
        val part = mapOf(Metric.SLEEP to 5.15, Metric.AWAKE to .6, Metric.BED to -.67, Metric.WAKE to 5.08); val shared = mapOf(Metric.SLEEP to 5.6, Metric.AWAKE to .5, Metric.DEEP to 1.0, Metric.REM to 1.0, Metric.BED to -.67, Metric.WAKE to 5.42)
        fun wake(b: Map<Metric, Double>, o: Map<Metric, Double>) = Saved(band = mapOf(t to b), synced = mapOf(t to o)).merged().getValue(t).getValue(Metric.WAKE)
        assertEquals(5.42, wake(part, shared), 0.0); assertEquals("a complete band night stays", 5.08, wake(part + mapOf(Metric.DEEP to 1.0, Metric.REM to 1.0), shared), 0.0); assertEquals("no stages, no proof", 5.08, wake(part, shared - Metric.DEEP), 0.0)
    }
    @Test fun aSyncInTheMiddleNeverShortensTheNight() {
        one(day(15 to sleep(-2.0, 4.0), 15 to sleep(-2.0, 6.0)), 7.6) // the band extends its record
        one(day(15 to sleep(-2.0, 6.0), 15 to sleep(3.0, 6.0)), 7.6) // and later sends only the end of it
        one(day(15 to sleep(-2.0, 6.0), 15 to sleep(-2.0, 2.0)), 7.6)
        one(day(15 to sleep(-2.0, -.5), 15 to sleep(1.0, 6.0)), 6.175) // the first part ends before midnight
        one(day(15 to sleep(-2.0, 0.0), 15 to sleep(1.0, 3.0), 15 to sleep(4.0, 6.0)), 5.7) // three parts
        val half = day(15 to sleep(-2.0, -.5)); one(half, 1.425, wake = -.5) // read at half past eleven
        val none = PhoneDays(emptyMap(), emptyMap()); val first = day(15 to sleep(-2.0, 4.0)); val broken = first + (Metric.NAP to 1.0) // what the old version stored
        one(Saved(band = mapOf(t to broken)).with(mapOf(t to day(15 to sleep(-2.0, 4.0), 16 to nap(5.0, 6.0))), none, false).merged().getValue(t).also { assertFalse("old stages don't stay beside new hours", Metric.DEEP in it) }, 6.7)
    }
    @Test fun realNapsStayNaps() {
        day(15 to sleep(-2.0, 6.0), 16 to nap(9.0, 10.0)).let { assertEquals(7.6, it.getValue(Metric.SLEEP), .01); assertEquals(1.0, it.getValue(Metric.NAP), .01); assertEquals(6.0, it.getValue(Metric.WAKE), .01) }
        day(15 to sleep(-2.0, 4.0), 16 to nap(7.0, 7.5)).let { assertEquals("three hours up", .5, it.getValue(Metric.NAP), .01) }
        day(15 to sleep(14.0, 15.0)).let { assertFalse("an afternoon nap is never the night", Metric.SLEEP in it); assertEquals(.95, it.getValue(Metric.NAP), .01) }
        // The nap's record must not hide a night that only the breathing shows.
        day(15 to sleep(14.0, 15.0), 19 to breath(t, 0.0 to 6.0)).let { assertEquals(6.0, it.getValue(Metric.SLEEP), .1); assertEquals(.95, it.getValue(Metric.NAP), .01) }
    }
}
