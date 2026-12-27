package com.repvitals
import android.bluetooth.*
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.repvitals.RepProtocol.int
import com.repvitals.RepProtocol.sub
import com.repvitals.RepProtocol.bytes
import com.repvitals.RepProtocol.msg
import com.repvitals.RepProtocol.num
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.*

private fun entry(d: LocalDate, m: Int) = sub(1, sub(1, int(1, d.year.toLong()) + int(2, d.monthValue.toLong()) + int(3, d.dayOfMonth.toLong())) + int(2, m.toLong()))

/** The app against a pretend band that answers late, oddly or not at all. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [FakeGatt::class])
class BandTalkTest {
    private val c = ApplicationProvider.getApplicationContext<Context>(); private val t = LocalDate.now(); private val z = ZoneId.systemDefault()
    private val dir get() = File(c.filesDir, "rep_raw")
    private val bt get() = c.getSystemService(BluetoothManager::class.java)
    private val MINE = "AA:BB:CC:00:00:01"; private val OTHER = "AA:BB:CC:00:00:02"
    @Before fun clean() { c.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }; shadowOf(bt.adapter).setEnabled(true); FakeGatt.asked.clear(); FakeGatt.raw.clear(); FakeGatt.answer = ::good }
    private fun at(h: Int, m: Int, d: LocalDate = t) = d.atTime(h, m).atZone(z).toEpochSecond()
    private fun night() = replyBytes(t, 15, int(2, 1) + int(3, at(0, 0)) + int(4, at(7, 0)) + int(10, 1800) + int(11, 14400) + int(12, 5400) + int(13, 3600))
    private fun info() = int(1, 32) + sub(4, sub(1, sub(1, "1.0".toByteArray()) + sub(4, "REP".toByteArray())))
    private fun kind(q: ByteArray) = RepProtocol.type(q)!!
    private fun metric(q: ByteArray) = (RepProtocol.parse(q)!!.msg(9)!!.msg(1)!!.num(2) ?: 0).toInt()
    private fun askedDay(q: ByteArray) = RepProtocol.parse(q)!!.msg(9)!!.msg(1)!!.msg(1)!!.let { LocalDate.of(it.num(1)!!.toInt(), it.num(2)!!.toInt(), it.num(3)!!.toInt()) }
    private fun listing(vararg p: Pair<LocalDate, Int>) = int(1, 112) + sub(9, sub(2, p.fold(ByteArray(0)) { a, (d, m) -> a + entry(d, m) }))
    private fun live() = int(1, 165) + sub(12, sub(4, int(1, 1234) + int(4, 70)))
    private fun good(q: ByteArray): List<ByteArray> = when (kind(q)) {
        32 -> listOf(info()); 33 -> listOf(int(1, 33) + sub(4, sub(2, int(1, 64) + int(2, 2)))); 112 -> listOf(listing(t to 2))
        113 -> listOf(if (metric(q) == 2 && askedDay(q) == t) replyBytes(t, 2, sub(3, ByteArray(2880) { 60 })) else int(1, 113) + int(2, 0)); 164 -> listOf(live()); else -> emptyList() }
    private fun sync(a: String? = MINE, all: Boolean = true, search: Boolean = false) = runBlocking(Dispatchers.Default) { RepBand(c).sync(a, RepRaw(c), search = search, all = all) {} }

    private fun RepBand.read(a: String? = MINE, all: Boolean = false, search: Boolean = false) = runBlocking(Dispatchers.Default) { sync(a, RepRaw(c), search = search, all = all) {} }
    private fun series() = FakeGatt.asked.filter { kind(it) == 113 }

    @Test fun onlyReadCommandsLeaveThePhone() { RepBand(c).read(all = true); assertEquals(setOf(32, 33, 112, 113, 164), FakeGatt.asked.map { kind(it) }.toSet()) }
    @Test fun anotherBandNearbyIsNeverRead() { val o = bt.adapter.getRemoteDevice(OTHER); shadowOf(o).setName("Luna Ring"); shadowOf(bt).addDevice(BluetoothProfile.GATT, BluetoothProfile.STATE_CONNECTED, o)
        assertEquals(MINE, RepBand(c).read().address) }
    @Test fun aBrokenSleepRecordKeepsTheNight() { val raw = RepRaw(c); raw.save(t, 15, night())
        assertEquals(RepRaw.Saved.KEPT_OLD, raw.save(t, 15, replyBytes(t, 15, int(2, 1) + int(3, at(0, 0))))); assertEquals(6.5, RepProtocol.daily(raw.load(t), null).getValue(t).getValue(Metric.SLEEP), .01) }
    @Test fun stepsFromBothHalvesAddUp() { val raw = RepRaw(c); fun s(vararg p: Pair<Int, Int>) = replyBytes(t, 0, sub(3, ByteArray(48).also { b -> p.forEach { (h, n) -> b[2 * h] = (n shr 8).toByte(); b[2 * h + 1] = n.toByte() } }) + int(9, p.sumOf { it.second }.toLong()))
        raw.save(t, 0, s(8 to 3000, 9 to 2000)); raw.save(t, 0, s(18 to 3000)); assertEquals(8000.0, RepProtocol.daily(raw.load(t), null).getValue(t).getValue(Metric.STEPS), 0.0)
        raw.save(t, 0, s(18 to 3000, 19 to 2500)); assertEquals(10500.0, RepProtocol.daily(raw.load(t), null).getValue(t).getValue(Metric.STEPS), 0.0) }
    @Test fun aTotalThatCarriesOnFromYesterdayIsNotToday() {
        fun walked(d: LocalDate, n: Int) = replyBytes(d, 0, sub(3, ByteArray(48).also { b -> b[16] = (n shr 8).toByte(); b[17] = n.toByte() }) + int(9, n.toLong()))
        val raw = RepRaw(c); val y = t.minusDays(1); RepRaw.behind = null; assertEquals("nothing to compare with", 1234, sync().stepsToday)
        raw.save(y, 0, walked(y, 1200)); val r = sync(); assertNull(r.stepsToday); assertTrue(r.clockBehind); assertTrue("still so as the total grows", raw.yesterdays(5000))
        raw.save(t, 0, walked(t, 1000)); val ok = sync(); assertEquals("today has its own record", 1234, ok.stepsToday); assertFalse(ok.clockBehind)
    }
    @Test fun aSilentBandIsGivenUpOn() { FakeGatt.answer = { q -> if (kind(q) == 113) emptyList() else good(q) }; assertTrue(runCatching { RepBand(c).read() }.exceptionOrNull() is RepException); assertEquals(4, series().size) }
    @Test fun aRecordInANewShapeIsNotNothing() { val odd = int(1, 113) + sub(9, sub(6, sub(1, sub(1, sub(1, "2026-12-26".toByteArray())) + int(2, 2)) + sub(3, ByteArray(2880) { 60 })))
        FakeGatt.answer = { q -> if (kind(q) == 113) listOf(odd) else good(q) }; assertTrue(runCatching { RepBand(c).read() }.exceptionOrNull() is RepException); assertTrue(RepLog.lines(c).last().contains("unreadable=7")); assertNull(RepRaw(c).lastRead()) }
    @Test fun aBandWithANewIntroductionIsStillRead() { FakeGatt.answer = { q -> if (kind(q) == 32) listOf(int(1, 32) + sub(4, sub(3, int(1, 7)))) else good(q) }; val r = RepBand(c).read(); assertNull(r.info); assertEquals(listOf(2), r.received[t]) }
    @Test fun aLateEmptyAnswerIsNotTakenForTheNext() { var asks = 0; val nap = sub(2, sub(1, int(1, 1) + int(2, at(13, 0)) + int(3, at(14, 0)) + int(4, 3600)))
        FakeGatt.answer = { q -> if (kind(q) != 113 || askedDay(q) != t || metric(q) !in 15..16) good(q) else if (metric(q) == 15) emptyList() else listOfNotNull((int(1, 113) + int(2, 0)).takeIf { asks++ == 0 }, replyBytes(t, 16, nap)) }
        assertEquals(listOf(16, 2), RepBand(c).read().received[t]) }
    @Test fun aPastDayIsDoneOnlyWhenItIsWhole() { val raw = RepRaw(c); val y = t.minusDays(1); fun day(until: Int) = replyBytes(y, 2, sub(3, ByteArray(1440) { if (it < until) 60 else -1 }))
        raw.save(y, 2, day(1260)); assertFalse(raw.complete(y, 2)); raw.save(y, 2, day(1440)); assertTrue(raw.complete(y, 2)); File(dir, "${y}_4.bin").writeBytes(ByteArray(0)); assertFalse(raw.complete(y, 4)) }
    @Test fun withoutAListYesterdayIsReadToo() { FakeGatt.answer = { q -> if (kind(q) == 112) listOf(int(1, 112)) else good(q) }; RepBand(c).read(); assertTrue(t.minusDays(1) in series().map { askedDay(it) }) }
}
