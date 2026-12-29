package com.repvitals

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Its message is shown to the user as it is. */
class BackupException(message: String) : Exception(message)

/** Everything the app knows in one file you keep, so changing phones or removing the app loses nothing. Written only where you choose. */
object Backup {
    private const val LIMIT = 80 * 1024 * 1024
    private const val VERSION = 1
    private val RAW = Regex("rep_raw/[A-Za-z0-9_-]+(\\.[a-z]+)?")
    private val FIXED = setOf("backup.json", "vitals.json", "water.json", "journal.json", "daylog.json", "settings.json")
    /** What a restore replaces. The place in this list names the file set aside, also for [repair], so only add at the end. */
    private val PLACES = listOf("rep_raw", "user/water.json", "vitals.json", "user/journal.json", "user/daylog.json")
    class Info(val made: LocalDate?, val days: Int)

    /** The phone's own step counter is left out: it means nothing on another phone, and the steps it gave are already saved. */
    fun make(c: Context): ByteArray {
        val vitals = File(c.filesDir, "vitals.json"); if (!vitals.exists()) throw BackupException("There is nothing to back up yet")
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, b: ByteArray, at: Long = System.currentTimeMillis()) { z.putNextEntry(ZipEntry(name).apply { comment = null; time = at; extra = null }); z.write(b); z.closeEntry() }
            val times = JSONObject(); val raw = File(c.filesDir, "rep_raw").listFiles().orEmpty().filter { it.isFile && RAW.matches("rep_raw/${it.name}") && it.name != "tmp" }
            // When a reply was saved tells whether its day was over, so the exact times are kept too.
            val held = raw.mapNotNull { f -> runCatching { Triple(f.name, f.readBytes(), f.lastModified()) }.getOrNull() }; held.forEach { times.put(it.first, it.third) }
            put("backup.json", JSONObject().put("app", "rep-vitals").put("version", VERSION).put("made", LocalDate.now().toString()).put("times", times).toString().toByteArray())
            put("vitals.json", vitals.readBytes()); put("settings.json", settings(c).toString().toByteArray())
            File(c.filesDir, "user/water.json").takeIf { it.exists() }?.let { put("water.json", it.readBytes()) }
            File(c.filesDir, "user/journal.json").takeIf { it.exists() }?.let { put("journal.json", it.readBytes()) }
            File(c.filesDir, "user/daylog.json").takeIf { it.exists() }?.let { put("daylog.json", it.readBytes()) }
            held.forEach { put("rep_raw/${it.first}", it.second, it.third) }
        }
        return out.toByteArray()
    }

    private fun settings(c: Context) = JSONObject().apply {
        c.getSharedPreferences("goals", 0).let { p -> for (k in listOf("steps", "water")) if (p.contains(k)) put(k, p.getInt(k, 0)) }
        c.getSharedPreferences("calibration", 0).let { p -> if (p.contains("rhr")) put("rhr", p.getFloat("rhr", 0f).toDouble()); if (p.contains("hrv")) put("hrv", p.getInt("hrv", -1)) }
        c.getSharedPreferences("look", 0).getString("mode", null)?.let { put("mode", it) }
        c.getSharedPreferences("look", 0).getString("colours", null)?.let { put("colours", it) }; c.getSharedPreferences("look", 0).getString("band", null)?.let { put("band", it) }; put("buzz", Wake.strength.name); put("update_auto", Updater.auto(c))
        c.getSharedPreferences("cards", 0).let { p -> for (k in listOf("order", "folded")) p.getString(k, null)?.let { put("cards_$k", it) } }
        c.getSharedPreferences("nudges", 0).let { p -> for (k in Nudge.Kind.entries) if (p.contains(k.name)) put("nudge_${k.name}", p.getBoolean(k.name, true)) }
        put("writer", LocalAi.writer(c).name); put("toured", c.getSharedPreferences("look", 0).getBoolean("toured", false))
    }

    private fun InputStream.upTo(n: Int): ByteArray { val o = ByteArrayOutputStream(); val b = ByteArray(64 * 1024)
        while (true) { val r = read(b); if (r < 0) return o.toByteArray(); if (o.size() + r > n) throw BackupException("That file is too large to be a BandVitals backup"); o.write(b, 0, r) } }
    private fun unpack(b: ByteArray): Map<String, ByteArray> { val m = mutableMapOf<String, ByteArray>(); var left = LIMIT
        try { ZipInputStream(ByteArrayInputStream(b)).use { z -> while (true) { val e = z.nextEntry ?: break
            // Only names this app writes: nothing in a file may choose where it lands.
            if (e.name !in FIXED && !RAW.matches(e.name)) continue
            m[e.name] = z.upTo(left).also { left -= it.size } } } }
        catch (e: BackupException) { throw e } catch (e: Exception) { throw BackupException("That backup is damaged or incomplete") }
        return m }

    /** True for a backup, locked or not, by its first bytes. */
    fun looksLike(b: ByteArray) = Lock.locked(b) || b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte()
    /** Looks at a backup without changing anything. */
    fun check(b: ByteArray): Info = look(unpack(b)).first
    private fun look(m: Map<String, ByteArray>): Pair<Info, JSONObject> {
        val head = runCatching { JSONObject(m.getValue("backup.json").decodeToString()) }.getOrNull()?.takeIf { it.optString("app") == "rep-vitals" } ?: throw BackupException("That isn't a BandVitals backup")
        if (head.optInt("version") > VERSION) throw BackupException("That backup is from a newer BandVitals. Update the app first.")
        val o = m["vitals.json"]?.let { Store.parse(it.decodeToString()) }
        if (o == null || o.failed || o.skipped > 0) throw BackupException("That backup is damaged or incomplete")
        return Info(runCatching { LocalDate.parse(head.getString("made")) }.getOrNull(), o.saved.merged().count { it.value.isNotEmpty() }) to head
    }

    private fun previous(c: Context) = File(c.filesDir, "before_restore.zip")
    fun canUndo(c: Context) = previous(c).exists()
    /** Swaps the two, so what came after the restore isn't lost either and undoing can be undone. */
    fun undo(c: Context) { val f = previous(c); val b = f.readBytes(); val now = make(c); replace(c, b); setAside(c, now); prefs(c).edit().remove("restored").apply() }
    private fun setAside(c: Context, b: ByteArray) { val f = previous(c); val t = File(f.path + ".tmp"); t.writeBytes(b); Files.move(t.toPath(), f.toPath(), REPLACE_EXISTING) }
    /** Puts a backup in place of what is here, after keeping that for "Undo". */
    fun restore(c: Context, b: ByteArray) {
        look(unpack(b)); val old = if (File(c.filesDir, "vitals.json").exists()) make(c) else null; val now = System.currentTimeMillis()
        // Restoring again within the hour is another try: "Undo" must still lead back to your own data, not to the first try.
        if (old == null) previous(c).delete() else if (!(canUndo(c) && now - prefs(c).getLong("restored", 0) in 0..3_600_000L)) setAside(c, old)
        replace(c, b); prefs(c).edit().putLong("restored", now).apply()
    }
    /** If the phone went off in the middle of a restore, puts the old files back. Runs before anything is read. */
    fun repair(c: Context) { val aside = File(c.filesDir, "restore_old"); if (!aside.exists()) return
        runCatching { PLACES.forEachIndexed { i, n -> val old = File(aside, "$i"); val live = File(c.filesDir, n)
            if (old.exists()) { live.deleteRecursively(); Files.move(old.toPath(), live.toPath()) } }; aside.deleteRecursively(); File(c.filesDir, "restore_tmp").deleteRecursively() } }
    private fun replace(c: Context, b: ByteArray) = try { swap(c, b) } finally { File(c.filesDir, "restore_tmp").deleteRecursively() }
    private fun swap(c: Context, b: ByteArray) {
        val m = unpack(b); val (_, head) = look(m); val times = head.optJSONObject("times") ?: JSONObject(); val now = System.currentTimeMillis()
        // Everything is written beside the old files first, so a full disk changes nothing.
        val stage = File(c.filesDir, "restore_tmp"); stage.deleteRecursively(); val raw = File(stage, "rep_raw").apply { mkdirs() }
        m.filterKeys(RAW::matches).forEach { (n, v) -> val f = File(raw, n.substringAfter('/')); f.writeBytes(v); times.optLong(f.name).takeIf { it in 1..now }?.let(f::setLastModified) }
        val vitals = File(stage, "vitals.json").apply { writeBytes(m.getValue("vitals.json")) }; val water = m["water.json"]?.let { w -> File(stage, "water.json").apply { writeBytes(w) } }
        // A journal that can't be read must not take the place of a good one.
        val journal = m["journal.json"]?.takeIf { runCatching { Journal.parse(it.decodeToString()) }.isSuccess }?.let { w -> File(stage, "journal.json").apply { writeBytes(w) } }
        val log = m["daylog.json"]?.takeIf { runCatching { DayLog.parse(it.decodeToString()) }.isSuccess }?.let { w -> File(stage, "daylog.json").apply { writeBytes(w) } }
        // The old files are moved aside, not deleted, until all the new ones are in place. Any failure puts them back.
        val aside = File(c.filesDir, "restore_old"); aside.deleteRecursively(); aside.mkdirs(); val moved = mutableListOf<Pair<File, File>>()
        val swaps = listOf(raw to File(c.filesDir, "rep_raw"), water to File(c.filesDir, "user/water.json"), vitals to File(c.filesDir, "vitals.json")) +
            (if (journal == null && "journal.json" in m) emptyList() else listOf(journal to File(c.filesDir, "user/journal.json"))) +
            (if (log == null && "daylog.json" in m) emptyList() else listOf(log to File(c.filesDir, "user/daylog.json")))
        try {
            swaps.forEach { (new, live) ->
                live.parentFile!!.mkdirs(); val old = File(aside, "${PLACES.indexOf(live.relativeTo(c.filesDir).invariantSeparatorsPath)}"); if (live.exists()) Files.move(live.toPath(), old.toPath()); moved += old to live
                if (new != null) Files.move(new.toPath(), live.toPath())
            }
        } catch (e: Exception) {
            moved.asReversed().forEach { (old, live) -> live.deleteRecursively(); if (old.exists()) Files.move(old.toPath(), live.toPath()) }
            throw e
        }
        aside.deleteRecursively()
        val s = m["settings.json"]?.let { runCatching { JSONObject(it.decodeToString()) }.getOrNull() } ?: JSONObject()
        c.getSharedPreferences("goals", 0).edit().clear().apply { for (k in listOf("steps", "water")) if (s.has(k)) putInt(k, s.optInt(k).coerceIn(500, 50_000)) }.apply()
        c.getSharedPreferences("calibration", 0).edit().clear().apply { if (s.has("rhr")) putFloat("rhr", s.optDouble("rhr", 0.0).toFloat()); if (s.has("hrv")) putInt("hrv", s.optInt("hrv", -1)) }.apply()
        s.optString("mode").takeIf { x -> Mode.entries.any { it.name == x } }?.let { c.getSharedPreferences("look", 0).edit().putString("mode", it).apply() }
        s.optString("band").takeIf { x -> BandColour.entries.any { it.name == x } }?.let { c.getSharedPreferences("look", 0).edit().putString("band", it).apply() }
        s.optString("colours").takeIf { x -> Colours.entries.any { it.name == x } }?.let { c.getSharedPreferences("look", 0).edit().putString("colours", it).apply() }
        Wake.Strength.entries.firstOrNull { it.name == s.optString("buzz") }?.let { Wake.keep(c, it) }; if (s.has("update_auto")) Updater.setAuto(c, s.optBoolean("update_auto", true))
        c.getSharedPreferences("cards", 0).edit().clear().apply { for (k in listOf("order", "folded")) if (s.has("cards_$k")) putString(k, s.optString("cards_$k").take(400)) }.apply()
        c.getSharedPreferences("nudges", 0).edit().apply { for (k in Nudge.Kind.entries) if (s.has("nudge_${k.name}")) putBoolean(k.name, s.optBoolean("nudge_${k.name}", true)) else remove(k.name) }.apply()
        if (s.optBoolean("toured")) c.getSharedPreferences("look", 0).edit().putBoolean("toured", true).apply()
        // The model file itself isn't in a backup.
        LocalAi.Writer.entries.firstOrNull { it.name == s.optString("writer") }?.let { LocalAi.pick(c, if (it == LocalAi.Writer.FILE && LocalAi.name(c) == null) LocalAi.Writer.BEST else it) }
    }

    // ---- The file you chose --------------------------------------------------------------
    private fun prefs(c: Context) = c.getSharedPreferences("backup", 0)
    fun file(c: Context): Uri? = prefs(c).getString("uri", null)?.let(Uri::parse)
    fun savedAt(c: Context): Long? = prefs(c).getLong("at", 0).takeIf { it > 0 }
    fun failed(c: Context) = prefs(c).getBoolean("failed", false)
    fun read(c: Context, u: Uri): ByteArray = (c.contentResolver.openInputStream(u) ?: throw BackupException("Couldn't open that file")).use { it.upTo(LIMIT) }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    /** The key made from your password, kept in the app's own storage so the daily backup can be locked without asking you. */
    fun key(c: Context): Lock.Key? = prefs(c).let { p -> val s = p.getString("salt", null); val k = p.getString("key", null); if (s == null || k == null) null else runCatching { Lock.Key(unhex(s), unhex(k)) }.getOrNull() }
    fun lock(c: Context, k: Lock.Key?) = prefs(c).edit().apply { if (k == null) { remove("salt"); remove("key") } else { putString("salt", hex(k.salt)); putString("key", hex(k.bytes)) } }.apply()
    /** No backup although there is something to lose. "Not now" is good for a month. */
    fun missing(c: Context, days: Int, now: Long = System.currentTimeMillis()) = savedAt(c) == null && days >= 7 && now - prefs(c).getLong("later", 0) > 30 * 86_400_000L
    fun later(c: Context, now: Long = System.currentTimeMillis()) = prefs(c).edit().putLong("later", now).apply()

    /** Writes the backup and reads it back, so "saved" means it can really be restored. */
    @Synchronized fun write(c: Context, u: Uri) {
        try {
            // A good backup must not be replaced by one that can't be restored.
            val b = make(c).also { try { look(unpack(it)) } catch (e: BackupException) { throw BackupException("Part of your saved data couldn't be read, so the last backup was left as it is. Open the app again and try once more.") } }.let { plain -> key(c)?.let { Lock.close(plain, it) } ?: plain }; (c.contentResolver.openOutputStream(u, "wt") ?: throw BackupException("Couldn't write to that file")).use { it.write(b) }
            if (!read(c, u).contentEquals(b)) throw BackupException("The backup didn't save completely. Try another place.")
            prefs(c).edit().putLong("at", System.currentTimeMillis()).putBoolean("failed", false).apply()
        } catch (e: Exception) { prefs(c).edit().putBoolean("failed", true).putLong("tried", System.currentTimeMillis()).apply(); throw e }
    }
    /** Keeps using the same file, so the app can refresh it by itself. Some places don't allow that; then it stays a single copy. */
    fun choose(c: Context, u: Uri) {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val keep = runCatching { c.contentResolver.takePersistableUriPermission(u, flags) }.isSuccess; val old = file(c)
        if (old != null && old != u) runCatching { c.contentResolver.releasePersistableUriPermission(old, flags) }
        prefs(c).edit().apply { if (keep) putString("uri", u.toString()) else remove("uri") }.apply()
    }
    /** Not again right after a failure, and not in the day after a restore, when the file may still be the only copy of newer data. A time in the future comes from a wrong clock. */
    fun due(c: Context, now: Long = System.currentTimeMillis()): Boolean { fun since(k: String) = now - prefs(c).getLong(k, 0)
        return file(c) != null && since("at") !in 0..20 * 3_600_000L && !(failed(c) && since("tried") in 0..6 * 3_600_000L) && since("restored") !in 0..24 * 3_600_000L }
    /** For "Delete all data". The file you saved yourself is yours and stays, but the app no longer touches it. */
    fun clear(c: Context) { previous(c).delete(); for (n in listOf("restore_tmp", "restore_old")) File(c.filesDir, n).deleteRecursively(); prefs(c).edit().clear().apply() }
}
