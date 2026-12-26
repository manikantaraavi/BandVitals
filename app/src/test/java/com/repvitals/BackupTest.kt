package com.repvitals

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.repvitals.RepProtocol.int
import com.repvitals.RepProtocol.sub
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A backup must bring back everything, and a bad one must change nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupTest {
    @Test fun undoingARestoreCanItselfBeUndone() {
        fill(); val old = Backup.make(c); Water(c).add(t, 500); Backup.restore(c, old); Water(c).add(t, 250) // recorded after the restore: 500
        Backup.undo(c); assertEquals(750, Water(c).total(t)); assertTrue("what came after the restore is kept", Backup.canUndo(c)); Backup.undo(c); assertEquals(500, Water(c).total(t))
    }
    @Test fun restoringTwiceStillLeadsBackToMyOwnData() {
        fill(); val old = Backup.make(c); Water(c).add(t, 500); Backup.restore(c, old); Backup.restore(c, old); Backup.undo(c); assertEquals(750, Water(c).total(t))
        Backup.restore(c, old); Backup.undo(c); assertEquals("a restore right after an undo", 750, Water(c).total(t))
    }
    @Test fun aLostFileIsNotTriedAgainAtOnceAndAWrongClockStopsNothing() {
        fill(); val p = c.getSharedPreferences("backup", 0); val u = Uri.fromFile(File(c.cacheDir, "gone/x.zip")); p.edit().putString("uri", u.toString()).commit()
        assertTrue(Backup.due(c)); try { Backup.write(c, u); fail() } catch (e: Exception) { }
        assertTrue(Backup.failed(c)); assertFalse("not again at once", Backup.due(c)); assertTrue(Backup.due(c, System.currentTimeMillis() + 7 * 3_600_000L))
        p.edit().putBoolean("failed", false).putLong("at", System.currentTimeMillis() + 365 * 86_400_000L).commit(); assertTrue(Backup.due(c))
    }
    @Test fun aGoodBackupIsNotReplacedByOneThatCannotBeRestored() {
        fill(); val f = File(c.cacheDir, "good.zip").apply { writeText("") }; val u = Uri.fromFile(f); Backup.write(c, u); val good = f.readBytes()
        val v = File(c.filesDir, "vitals.json"); v.writeText(org.json.JSONObject(v.readText()).apply { getJSONObject("manual").put("x", org.json.JSONObject()) }.toString())
        try { Backup.write(c, u); fail() } catch (e: BackupException) { }; assertArrayEquals(good, f.readBytes())
    }
    private val c = ApplicationProvider.getApplicationContext<Context>(); private val t = LocalDate.now()
    @Before fun clean() = wipe()
    private fun wipe() { c.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }; for (p in listOf("goals", "calibration", "look", "backup", "cards", "nudges", "ai")) c.getSharedPreferences(p, 0).edit().clear().commit() }
    private fun sample(rhr: Double = 55.0) = Saved(profile = Profile(LocalDate.of(2000, 1, 2), true, 180.0, 79.0, 7.5), manual = mapOf(t to mapOf(Metric.RHR to rhr)), history = mapOf(t.minusDays(40) to mapOf(Metric.HRV to 80.0, Metric.SLEEP to 7.25)),
        band = mapOf(t to mapOf(Metric.STEPS to 900.0)), phone = mapOf(t to mapOf(Metric.STEPS to 50.0)), check = mapOf(t to mapOf(Metric.HRV to 60.0)), live = mapOf(t to mapOf(Metric.TRIMP to 12.0)), bandAddress = "AA:BB:CC:DD:EE:FF")
    private fun fill() { Store(c).save(sample()); RepRaw(c).save(t.minusDays(2), 2, replyBytes(t.minusDays(2), 2, sub(3, ByteArray(2880) { 60 }))); File(c.filesDir, "rep_raw/${t.minusDays(2)}_2.bin").setLastModified(1_700_000_000_000)
        RepRaw(c).saveBattery(RepProtocol.Battery(64, 0)); Water(c).add(t, 250); Journal(c).toggle(t, Habit.COFFEE); DayLog(c).let { it.feel(t, 4); it.skip(t.atTime(9, 0), t.atTime(9, 30)) }; Cards.load(c); Cards.move(c, Card.WATER, -2); Nudge.set(c, Nudge.Kind.CHARGE, false); Goals.pickSteps(c, 9000); c.getSharedPreferences("calibration", 0).edit().putFloat("rhr", -2.5f).putInt("hrv", 27).commit() }
    private fun zip(m: Map<String, ByteArray>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> m.forEach { (k, v) -> z.putNextEntry(ZipEntry(k)); z.write(v); z.closeEntry() } } }.toByteArray()
    private fun files(b: ByteArray) = buildMap { ZipInputStream(b.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; put(e.name, z.readBytes()) } } }

    @Test fun everythingComesBackOnANewPhone() {
        fill(); val b = Backup.make(c); assertEquals(2, Backup.check(b).days); assertEquals(t, Backup.check(b).made)
        wipe(); Backup.restore(c, b); assertFalse("nothing was here before", Backup.canUndo(c)); assertEquals(sample(), Store(c).load())
        assertEquals(2880, RepProtocol.slots(RepRaw(c).load(t.minusDays(5)).single()).size); assertEquals("the day of saving matters", 1_700_000_000_000, File(c.filesDir, "rep_raw/${t.minusDays(2)}_2.bin").lastModified())
        assertEquals(64, RepRaw(c).batteryLog().single().second.percent); assertEquals(250, Water(c).total(t)); assertEquals(setOf(Habit.COFFEE), Journal(c).days[t]); assertEquals(4, DayLog(c).data.feel[t]); assertTrue(DayLog(c).isSkipped(t.atTime(9, 0), t.atTime(9, 30))); Cards.load(c); assertEquals(Card.entries.indexOf(Card.WATER) - 2, Cards.order.indexOf(Card.WATER)); assertFalse(Nudge.on(c, Nudge.Kind.CHARGE)); assertTrue(Nudge.on(c, Nudge.Kind.WIND)); Goals.load(c); assertEquals(9000, Goals.steps); assertEquals(-2.5f, c.getSharedPreferences("calibration", 0).getFloat("rhr", 0f))
    }
    @Test fun aDamagedJournalLeavesTheGoodOne() {
        fill(); val m = files(Backup.make(c)); Backup.restore(c, zip(m + ("journal.json" to "{broken".toByteArray()))); assertEquals(setOf(Habit.COFFEE), Journal(c).days[t])
        Backup.restore(c, zip(m + ("daylog.json" to "{broken".toByteArray()))); assertEquals(4, DayLog(c).data.feel[t])
        // Set aside under its own number, whatever else was left out.
        val aside = File(c.filesDir, "restore_old").apply { mkdirs() }; assertTrue(File(c.filesDir, "user/daylog.json").renameTo(File(aside, "4"))); Backup.repair(c); assertEquals(4, DayLog(c).data.feel[t]); assertEquals(setOf(Habit.COFFEE), Journal(c).days[t])
    }
    @Test fun coloursAlarmStrengthAndUpdateChoiceAreKept() {
        fill(); val look = c.getSharedPreferences("look", 0); look.edit().putString("colours", "SUNSET").commit(); val s = Wake.Strength.entries.first { it != Wake.Strength.STRONG }; Wake.keep(c, s); Updater.setAuto(c, false); val b = Backup.make(c)
        look.edit().remove("colours").commit(); Wake.keep(c, Wake.Strength.STRONG); Updater.setAuto(c, true); Backup.restore(c, b)
        assertEquals("SUNSET", look.getString("colours", null)); assertEquals(s, Wake.strength); assertFalse(Updater.auto(c)); Updater.setAuto(c, true); Wake.keep(c, Wake.Strength.STRONG)
    }
    @Test fun whoWritesTheNoteIsKept() {
        fill(); LocalAi.pick(c, LocalAi.Writer.RULES); val b = Backup.make(c); LocalAi.pick(c, LocalAi.Writer.FILE); val f = Backup.make(c)
        Backup.restore(c, b); assertEquals(LocalAi.Writer.RULES, LocalAi.writer(c)); Backup.restore(c, f); assertEquals("its model isn't here", LocalAi.Writer.BEST, LocalAi.writer(c))
    }
    @Test fun aRestoreCanBeUndone() {
        fill(); val old = Backup.make(c); Store(c).save(sample(70.0)); Water(c).add(t, 500); File(c.filesDir, "rep_raw/${t}_4.bin").writeBytes(byteArrayOf(1))
        Backup.restore(c, old); assertEquals(55.0, Store(c).load().manual[t]!![Metric.RHR]!!, 0.0); assertEquals(250, Water(c).total(t)); assertFalse(File(c.filesDir, "rep_raw/${t}_4.bin").exists())
        assertTrue(Backup.canUndo(c)); Backup.undo(c); assertEquals(70.0, Store(c).load().manual[t]!![Metric.RHR]!!, 0.0); assertEquals(750, Water(c).total(t)); assertTrue(File(c.filesDir, "rep_raw/${t}_4.bin").exists()); assertTrue("and back again", Backup.canUndo(c))
    }
    @Test fun aBadFileChangesNothing() {
        fill(); val good = Backup.make(c); val m = files(good); val before = File(c.filesDir, "vitals.json").readText()
        val bad = listOf(ByteArray(0), "hello".toByteArray(), good.copyOf(good.size / 3), zip(m - "backup.json"), zip(m - "vitals.json"), zip(m + ("vitals.json" to "{broken".toByteArray())),
            zip(m + ("vitals.json" to """{"manual":{"$t":{"RHR":55},"x":{"RHR":1}}}""".toByteArray())), zip(m + ("backup.json" to """{"app":"rep-vitals","version":99}""".toByteArray())))
        bad.forEachIndexed { i, b -> try { Backup.restore(c, b); fail("$i was accepted") } catch (e: BackupException) { assertFalse(e.message.isNullOrBlank()) } }
        assertEquals(before, File(c.filesDir, "vitals.json").readText()); assertEquals(1, RepRaw(c).load(t.minusDays(5)).size); assertFalse(Backup.canUndo(c))
        // A name may not lead out of the app's own folder.
        Backup.restore(c, zip(m + mapOf("rep_raw/../../evil.bin" to byteArrayOf(1), "../evil" to byteArrayOf(1), "log/evil.txt" to byteArrayOf(1)))); assertTrue(c.filesDir.parentFile!!.walk().none { "evil" in it.name })
    }
    @Test fun aLockedBackupOpensOnlyWithItsPassword() {
        fill(); val plain = Backup.make(c); val k = Lock.key("correct horse"); val b = Lock.close(plain, k); assertTrue(Lock.locked(b)); assertFalse(Lock.locked(plain)); assertFalse("no readable name inside", "vitals" in String(b, Charsets.ISO_8859_1))
        assertArrayEquals(plain, Lock.open(b, Lock.key("correct horse", Lock.salt(b)))); assertFalse("the same data never looks the same", b.contentEquals(Lock.close(plain, k)))
        try { Lock.open(b, Lock.key("Correct horse", Lock.salt(b))); fail() } catch (e: BackupException) { assertTrue("password" in e.message!!) }
        listOf(9, 30, 60, b.size - 1).forEach { i -> val bad = b.copyOf().also { it[i] = (it[i] + 1).toByte() }; try { Lock.open(bad, Lock.key("correct horse", Lock.salt(bad))); fail("$i") } catch (e: BackupException) { } }
        try { Backup.check(b); fail() } catch (e: BackupException) { }
    }
    @Test fun aPasswordLocksTheDailyFileToo() {
        fill(); val f = File(c.cacheDir, "locked.zip").apply { writeText("") }; val u = Uri.fromFile(f); val k = Lock.key("long enough"); Backup.lock(c, k); Backup.write(c, u); assertTrue(Lock.locked(f.readBytes()))
        assertEquals(2, Backup.check(Lock.open(f.readBytes(), Lock.key("long enough", Lock.salt(f.readBytes())))).days)
        Backup.lock(c, null); Backup.write(c, u); assertFalse(Lock.locked(f.readBytes())); assertEquals(2, Backup.check(f.readBytes()).days)
    }
    @Test fun youAreRemindedOnlyWhenThereIsSomethingToLose() {
        val now = System.currentTimeMillis(); assertFalse(Backup.missing(c, 3)); assertTrue(Backup.missing(c, 7)); Backup.later(c, now); assertFalse(Backup.missing(c, 20, now + 86_400_000L)); assertTrue(Backup.missing(c, 20, now + 31 * 86_400_000L))
        fill(); Backup.write(c, Uri.fromFile(File(c.cacheDir, "r.zip").apply { writeText("") })); assertFalse(Backup.missing(c, 90, now + 90 * 86_400_000L))
    }
    @Test fun aBackupIsAcceptedByImportToo() {
        fill(); val plain = Backup.make(c); val shut = Lock.close(plain, Lock.key("long enough")); assertTrue(Backup.looksLike(plain)); assertTrue(Backup.looksLike(shut)); assertFalse(Backup.looksLike("{}".toByteArray())); assertFalse(Backup.looksLike(ByteArray(0)))
        fun wait(done: () -> Boolean) { val end = System.currentTimeMillis() + 20_000; while (!done() && System.currentTimeMillis() < end) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20) }; assertTrue(done()) }
        val vm = MainViewModel(c as android.app.Application); val f = File(c.cacheDir, "in.zip").apply { writeBytes(plain) }; vm.importFile(Uri.fromFile(f)); wait { vm.waiting != null }; assertEquals(2, vm.waiting!!.info.days); vm.waiting = null
        f.writeBytes(shut); vm.importFile(Uri.fromFile(f)); wait { vm.closed != null }; vm.unlock("wrong one"); wait { vm.wrong != null }; vm.unlock("long enough"); wait { vm.waiting != null }; assertNull(vm.closed); assertEquals(2, vm.waiting!!.info.days)
    }
    @Test fun aStopHalfwayKeepsTheOldData() {
        fill(); val aside = File(c.filesDir, "restore_old").apply { mkdirs() }
        // The phone went off after the readings were swapped, before the scores were.
        assertTrue(File(c.filesDir, "rep_raw").renameTo(File(aside, "0"))); File(c.filesDir, "rep_raw").mkdirs()
        Backup.repair(c); assertEquals(1, RepRaw(c).load(t.minusDays(5)).size); assertEquals(sample(), Store(c).load()); assertEquals(250, Water(c).total(t)); assertFalse(aside.exists())
        Backup.repair(c); assertEquals(sample(), Store(c).load())
    }
    @Test fun aFailureHalfwayPutsEverythingBack() {
        fill(); val b = Backup.make(c); Store(c).save(sample(70.0)); val user = File(c.filesDir, "user"); user.deleteRecursively(); user.writeText("a file where the folder should be")
        try { Backup.restore(c, b); fail() } catch (e: Exception) { }
        assertEquals(70.0, Store(c).load().manual[t]!![Metric.RHR]!!, 0.0); assertEquals(1, RepRaw(c).load(t.minusDays(5)).size)
    }
    @Test fun anUnfinishedLiveStreamIsRemembered() {
        LiveMark.set(c, false); assertFalse(LiveMark.left(c)); LiveMark.set(c, true); assertTrue(LiveMark.left(ApplicationProvider.getApplicationContext())); LiveMark.set(c, false); assertFalse(LiveMark.left(c))
    }
    @Test fun theChosenFileIsWrittenAndRefreshed() {
        fill(); val f = File(c.cacheDir, "mine.zip"); f.writeBytes(ByteArray(500_000)); val u = Uri.fromFile(f); Backup.write(c, u); assertEquals("a longer old file leaves no tail", 2, Backup.check(Backup.read(c, u)).days)
        assertNotNull(Backup.savedAt(c)); assertFalse(Backup.failed(c)); assertFalse("no file kept, nothing to refresh", Backup.due(c))
        c.getSharedPreferences("backup", 0).edit().putString("uri", u.toString()).commit(); assertFalse(Backup.due(c)); assertTrue(Backup.due(c, System.currentTimeMillis() + 21 * 3_600_000L))
        try { Backup.write(c, Uri.fromFile(File(c.cacheDir, "gone/x.zip"))); fail() } catch (e: Exception) { assertTrue(Backup.failed(c)) }
        Backup.clear(c); assertNull(Backup.file(c)); assertTrue("your own file stays", f.exists())
    }
}
