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
import java.time.LocalDateTime
import java.time.ZoneId

/** Nothing the band sent, and nothing you typed, may get lost or counted twice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SafetyTest {
    private val c = ApplicationProvider.getApplicationContext<Context>(); private val t = LocalDate.now(); private val z = ZoneId.systemDefault()
    private val dir get() = File(c.filesDir, "rep_raw")
    @Before fun clean() { c.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() } }
    private fun at(h: Int, m: Int, d: LocalDate = t) = d.atTime(h, m).atZone(z).toEpochSecond()
    private fun pulse(r: IntRange, v: Int) = replyBytes(t, 2, sub(3, ByteArray(2880) { if (it in r) v.toByte() else 0 }))
    private fun walk(h: Int, m: Int, min: Int) = sub(1, int(1, 1) + int(3, at(h, m)) + int(4, min * 60L) + int(5, 900))
    private fun nap(h: Int, m: Int, min: Int) = sub(1, int(1, 1) + int(2, at(h, m)) + int(3, at(h, m) + min * 60) + int(4, min * 60L))

    @Test fun aBandClearedAtNoonKeepsBothHalves() {
        val raw = RepRaw(c); raw.save(t, 2, pulse(0..100, 60)); assertEquals(RepRaw.Saved.MERGED, raw.save(t, 2, pulse(150..200, 80)))
        val s = raw.load(t).single(); val v = RepProtocol.slots(s).map { it.second }
        assertEquals(101, v.count { it == 60 }); assertEquals(51, v.count { it == 80 }); assertEquals(1, dir.listFiles()!!.count { it.name.endsWith(".pre") })
        assertEquals("an older, emptier reply changes nothing", RepRaw.Saved.KEPT_OLD, raw.save(t, 2, pulse(0..10, 60))); assertEquals(152, RepProtocol.slots(raw.load(t).single()).size)
        // Two bytes per slot.
        fun temp(r: IntRange) = replyBytes(t, 8, sub(3, ByteArray(576) { if (it / 2 in r) (if (it % 2 == 0) 0x0D else 0x48).toByte() else 0 }))
        raw.save(t, 8, temp(0..20)); raw.save(t, 8, temp(40..50)); assertEquals(32, RepProtocol.slots(raw.load(t).single { it.metric == 8 }, 2).size)
    }
    @Test fun walksAndNapsAddUp() {
        val raw = RepRaw(c); fun walks() = RepProtocol.sports(raw.load(t)).map { it.start.hour to it.minutes }
        raw.save(t, 20, replyBytes(t, 20, sub(2, walk(8, 0, 20) + walk(12, 0, 15)))); raw.save(t, 20, replyBytes(t, 20, sub(2, walk(18, 0, 30))))
        assertEquals(listOf(8 to 20, 12 to 15, 18 to 30), walks())
        raw.save(t, 20, replyBytes(t, 20, sub(2, walk(18, 0, 45)))); assertEquals("a longer version replaces the short one", listOf(8 to 20, 12 to 15, 18 to 45), walks())
        raw.save(t, 16, replyBytes(t, 16, sub(2, nap(11, 0, 30) + nap(13, 0, 40)))); raw.save(t, 16, replyBytes(t, 16, sub(2, nap(16, 0, 60))))
        assertEquals(130 / 60.0, RepProtocol.daily(raw.load(t), null).getValue(t).getValue(Metric.NAP), 1e-6)
    }
    @Test fun aNapIsNotPartOfTheNightToo() {
        val breath = replyBytes(t, 19, sub(3, ByteArray(288) { if (it in 12..72 || it in 120..131) 15 else 0 })) // 1:00 to 6:05, and 10:00 to 11:00
        val raw = RepRaw(c); raw.save(t, 19, breath); raw.save(t, 16, replyBytes(t, 16, sub(2, nap(10, 0, 60))))
        val d = RepProtocol.daily(raw.load(t), null).getValue(t); assertEquals(61 * 5 / 60.0, d.getValue(Metric.SLEEP), 1e-6); assertEquals(1.0, d.getValue(Metric.NAP), 1e-6)
    }
    @Test fun damagedRecordsHideNothingElse() {
        val raw = RepRaw(c); raw.save(t, 2, pulse(0..100, 60)); File(dir, "${t}_4.bin").writeBytes(ByteArray(300) { (it * 37).toByte() })
        raw.save(t, 15, replyBytes(t, 15, int(2, 1) + int(3, at(1, 0)) + int(4, Long.MAX_VALUE / 2) + int(5, 20000)))
        val all = raw.load(t); assertTrue(all.any { it.metric == 2 }); RepProtocol.daily(all, null); RepProtocol.nights(all); all.forEach { RepProtocol.outline(it) }
        assertEquals(RepRaw.Saved.UNREADABLE, raw.save(t, 2, byteArrayOf(1, 2, 3)))
    }
    @Test fun aDamagedFileIsKeptAndTheSpareUsed() {
        val f = File(c.filesDir, "vitals.json"); val s = Store(c); val good = Saved(manual = mapOf(t to mapOf(Metric.RHR to 55.0)))
        s.save(good); s.save(good) // the second save keeps the first as the spare
        f.writeText("{broken"); val o = s.open(); assertTrue(o.failed); assertEquals(good.manual, s.setAside(lost = true)!!.manual)
        assertEquals("{broken", c.filesDir.listFiles()!!.single { it.name.startsWith("vitals.bad-") }.readText())
        f.writeText("""{"manual":{"$t":{"RHR":55},"not a day":{"RHR":60}}}"""); s.open().let { assertFalse(it.failed); assertEquals(1, it.skipped); assertEquals(55.0, it.saved.manual[t]!![Metric.RHR]!!, 0.0) }
        s.deleteCopies(); assertTrue(c.filesDir.listFiles()!!.none { it.name.startsWith("vitals.ba") })
    }
    @Test fun theLogHoldsNoPersonalWords() {
        RepLog.add(c, RepLog.What.READ_END, "why" to RepLog.Why.BUSY, "got" to 7, "address" to "AA:BB:CC:DD:EE:FF"); RepLog.fault(c, RepLog.What.DECODE_FAILED, IllegalStateException("pulse 61 from AA:BB"))
        val l = RepLog.lines(c); assertEquals(2, l.size); assertTrue(l[0].endsWith("read_end why=busy got=7 address=?")); assertTrue(l[1].contains("IllegalStateException")); assertTrue(l.none { "AA:BB" in it || "61" in it.substringAfter("decode") })
        repeat(6000) { RepLog.add(c, RepLog.What.JOB, "alarm" to true, "padding" to 1234567890123456789) }; assertTrue(File(c.filesDir, "log").listFiles()!!.sumOf { it.length() } < 600_000); RepLog.clear(c); assertTrue(RepLog.lines(c).isEmpty())
    }
    @Test fun goalsAndWater() {
        fun d(vararg s: Int) = s.mapIndexed { i, v -> t.minusDays(i.toLong()) to mapOf(Metric.STEPS to v.toDouble()) }.toMap()
        assertEquals("today isn't over", 2, Goals.streak(d(100, 7000, 9000, 10), t, 7000)); assertEquals(3, Goals.streak(d(7100, 7000, 9000, 10), t, 7000)); assertEquals(0, Goals.streak(emptyMap(), t, 7000))
        val w = Water(c); w.add(t, 250); w.add(t, 500); w.undo(t); w.add(t, -5); assertEquals(250, w.total(t)); assertEquals(250, Water(c).total(t))
        assertEquals(listOf(10, 5, 5), Findings.stressLevels(listOf(12, 29, 30, 60)).map { it.second })
    }
}
