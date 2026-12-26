package com.repvitals

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.LocalDate

data class Saved(
    val profile: Profile? = null,
    val synced: Days = emptyMap(),
    val manual: Days = emptyMap(),
    /** Training load recorded in this app's own live sessions. */
    val live: Days = emptyMap(),
    /** Read directly from the Noise REP. */
    val band: Days = emptyMap(),
    val bandAddress: String? = null,
    /** Past days imported from a file. */
    val history: Days = emptyMap(),
    /** Phone steps taken while the band wasn't worn. */
    val phone: Days = emptyMap(),
    /** Every step the phone counted, worn or not. */
    val phoneAll: Days = emptyMap(),
    /** Two-minute morning checks. Any reading of the night itself is better, whenever it arrives. */
    val check: Days = emptyMap(),
) {
    private fun Days.steps(d: LocalDate) = this[d]?.get(Metric.STEPS) ?: 0.0
    private fun bandSteps(d: LocalDate) = maxOf(band.steps(d), history.steps(d))
    private fun allSteps(d: LocalDate) = maxOf(bandSteps(d) + phone.steps(d), phoneAll.steps(d), synced.steps(d))
    /**
     * Adds what the band and phone reported. [final] is false while Health Connect hasn't answered: the phone's earlier extra is
     * then kept, minus whatever the band has since caught up on, so a walk is never counted twice.
     */
    fun with(read: Days, steps: PhoneDays, final: Boolean): Saved {
        val next = copy(band = band + read.mapValues { (d, v) ->
            // Older versions could file a lone afternoon nap as the night.
            val old = band[d].orEmpty().let { o -> if (Metric.NAP in v && Metric.SLEEP !in v && Metric.AWAKE !in v && (o[Metric.SLEEP] ?: 9.0) < 3 && o[Metric.BED]?.let { it >= 9 && it < 21 } == true) o - SLEEP_SET else o }
            val new = if (isNap(old, v)) v - SLEEP_SET - NIGHT_SET.filter { it in old }.toSet() + (Metric.NAP to maxOf(v.getValue(Metric.SLEEP), v[Metric.NAP] ?: 0.0)) else if (Metric.AWAKE in old && Metric.AWAKE !in v) v - SLEEP_SET else v // keep the full record over an estimate
            // A full reading that no longer has a load, HRV, nap or enough blood oxygen for the day replaces the older one that did.
            (if (v.size > 1) (if (Metric.SLEEP in new) old - SLEEP_SET else old) - (setOf(Metric.TRIMP, Metric.HRV, Metric.NAP) + (if (Metric.SLEEP in new) setOf(Metric.SPO2) else emptySet()) - v.keys - (if (isNap(old, v)) setOf(Metric.HRV) else emptySet())) else old) + new.mapValues { (m, x) -> if (m == Metric.STEPS) maxOf(x, old[m] ?: 0.0) else x }
        })
        // An early sleep read before midnight was filed under that evening. Once the whole night is known it belongs to the next day only.
        val moved = read.filter { (d, v) -> v[Metric.SLEEP] != null && v[Metric.BED]?.let { b -> next.band[d.minusDays(1)]?.get(Metric.BED)?.let { kotlin.math.abs(it - 24 - b) < .1 } } == true && Metric.SLEEP !in read[d.minusDays(1)].orEmpty() }.keys.map { it.minusDays(1) }
        val kept = phone.mapValues { (d, m) -> m + (Metric.STEPS to (bandSteps(d) + (m[Metric.STEPS] ?: 0.0) - next.bandSteps(d)).coerceAtLeast(0.0)) }
        // Until Health Connect has answered, the larger of the two: the afternoon's new steps are in one, a walk not yet matched in the other.
        return next.copy(phone = if (final) kept + steps.extra else (steps.extra.keys + kept.keys).associateWith { d -> kept[d].orEmpty() + (Metric.STEPS to maxOf(kept.steps(d), steps.extra.steps(d))) },
            band = next.band.mapValues { (d, v) -> if (d in moved) v - SLEEP_SET - NIGHT_SET else v },
            phoneAll = phoneAll + steps.total.mapValues { (d, m) -> if (final) m else mapOf(Metric.STEPS to maxOf(phoneAll.steps(d), m[Metric.STEPS] ?: 0.0)) })
    }
    /** The part of the day's steps that the band didn't count. */
    fun fromPhone(d: LocalDate) = if (Metric.STEPS in manual[d].orEmpty()) 0.0 else (maxOf(bandSteps(d) + phone.steps(d), phoneAll.steps(d)) - bandSteps(d))

    /** The band's own sleep record is best, then any other recorded sleep; a band value without awake time is only an estimate. */
    private fun sleepSource(d: LocalDate): Map<Metric, Double> {
        val b = band[d].orEmpty()
        val others = listOf(synced[d].orEmpty(), history[d].orEmpty())
        // Without stages for every part, the end of the band's night is an estimate. A shared night with stages that goes on for longer is better.
        if (Metric.SLEEP in b && Metric.DEEP !in b) others.firstOrNull { o -> Metric.DEEP in o && Metric.AWAKE in o && (o[Metric.WAKE] ?: -99.0) > (b[Metric.WAKE] ?: 99.0) + .05 && (o[Metric.BED] ?: 99.0) <= (b[Metric.BED] ?: -99.0) + .5 && o.getValue(Metric.SLEEP) > b.getValue(Metric.SLEEP) }?.let { return it }
        return if (Metric.SLEEP in b && Metric.AWAKE in b && others.none { isNap(it, b) }) b
            else (others + b).firstOrNull { Metric.SLEEP in it }.orEmpty()
    }
    fun sleepIsEstimate(d: LocalDate) = Metric.SLEEP !in manual[d].orEmpty() && Metric.SLEEP in band[d].orEmpty() &&
        sleepSource(d) === band[d] && Metric.AWAKE !in band[d].orEmpty()

    /** Manual entries win, then the band itself, then Health Connect, then imported history. Live load and synced load may cover the same workout, so take the larger. */
    fun merged(): Days = (synced.keys + band.keys + manual.keys + live.keys + history.keys + phone.keys + phoneAll.keys + check.keys).associateWith { d ->
        // Awake, the pulse is higher and HRV lower than asleep. Once your usual comes from nights, a morning check would only look like strain.
        val awake = check[d].orEmpty().filterKeys { m -> (1L..30L).count { n -> d.minusDays(n).let { x -> m in band[x].orEmpty() || m in synced[x].orEmpty() || m in history[x].orEmpty() } } < Scoring.MIN_BASELINE_DAYS }
        val s = (awake + history[d].orEmpty() + synced[d].orEmpty() + band[d].orEmpty()).toMutableMap()
        // The band's HRV only stands in where NoiseFit's own value is missing.
        (history[d]?.get(Metric.HRV) ?: synced[d]?.get(Metric.HRV))?.let { s[Metric.HRV] = it }
        // Never mix one source's sleep total with another's stages.
        s -= SLEEP_SET
        // The same nap may come from two places, so take the longer, never the sum.
        (listOf(synced, history, band).mapNotNull { it[d]?.get(Metric.NAP) } + listOfNotNull(band[d]?.takeIf { b -> isNap(sleepSource(d), b) }?.get(Metric.SLEEP))).maxOrNull()?.let { s[Metric.NAP] = it }
        s += sleepSource(d).filterKeys { it in SLEEP_SET }
        // Health Connect may already include the phone's steps, so the largest honest total wins and nothing is added twice.
        allSteps(d).let { if (it > 0) s[Metric.STEPS] = it }
        live[d].orEmpty().forEach { (m, v) -> s[m] = maxOf(v, s[m] ?: 0.0) }
        val m = manual[d].orEmpty()
        // A hand-entered sleep time makes the synced stage breakdown inconsistent, so drop it.
        if (Metric.SLEEP in m) s -= setOf(Metric.DEEP, Metric.REM, Metric.AWAKE)
        // More hours than the recorded times can hold: those times were wrong too.
        m[Metric.SLEEP]?.let { h -> val a = s[Metric.BED]; val b = s[Metric.WAKE]; if (a != null && b != null && h > b - a + .25) s -= setOf(Metric.BED, Metric.WAKE) }
        s + m
    }
}

/** One private JSON file. App data is excluded from cloud backup and from phone-to-phone copying. */
class Store(context: Context) {
    private val file = File(context.filesDir, "vitals.json")

    private val spare = File(context.filesDir, "vitals.bak")
    /** [failed]: nothing could be read. [skipped]: parts that couldn't. */
    class Opened(val saved: Saved, val skipped: Int, val failed: Boolean)

    fun load(): Saved = open().saved
    fun open(): Opened = if (file.exists()) read(file) else Opened(Saved(), 0, false)
    private fun read(f: File) = parse(runCatching { f.readText() }.getOrDefault(""))
    /** Keeps a damaged file for later instead of writing over it, and returns yesterday's copy if the file was lost completely. */
    fun setAside(lost: Boolean): Saved? {
        val dir = file.parentFile!!; val to = File(dir, "vitals.bad-${System.currentTimeMillis()}")
        if (lost) Files.move(file.toPath(), to.toPath(), REPLACE_EXISTING) else file.copyTo(to, overwrite = true)
        dir.listFiles { f -> f.name.startsWith("vitals.bad-") }.orEmpty().sortedByDescending { it.name }.drop(3).forEach { it.delete() }
        return if (lost && spare.exists()) read(spare).takeIf { !it.failed }?.saved else null
    }
    /** For "Delete all data": no copy may stay behind. */
    fun deleteCopies() { spare.delete(); file.parentFile!!.listFiles { f -> f.name.startsWith("vitals.bad-") }.orEmpty().forEach { it.delete() } }


    /** Reads an import file: {"repVitals":1, "profile":{...optional}, "days":{"2026-12-01":{"RHR":53,...}}}. */
    fun parseImport(text: String): Pair<Profile?, Days> {
        val o = JSONObject(text)
        require(o.optInt("repVitals") == 1) { "This isn't a BandVitals data file" }
        val today = LocalDate.now()
        return profile(o) to days(o, "days").filterKeys { it <= today }.mapValues { (_, v) -> v.filter { (m, x) -> x in m.min..m.max } }.filterValues { it.isNotEmpty() }
    }

    @Synchronized
    fun save(s: Saved) {
        val o = JSONObject()
        s.profile?.let {
            o.put("profile", JSONObject().put("birth", it.birth.toString()).put("male", it.male)
                .put("height", it.heightCm).put("weight", it.weightKg).put("need", it.sleepNeedH))
        }
        o.put("synced", json(s.synced)).put("manual", json(s.manual)).put("live", json(s.live)).put("band", json(s.band)).put("history", json(s.history)).put("phone", json(s.phone)).put("phoneAll", json(s.phoneAll)).put("check", json(s.check))
        s.bandAddress?.let { o.put("bandAddress", it) }
        // Write a full copy, then swap it in, so a crash mid-save can't corrupt the existing data.
        val tmp = File(file.path + ".tmp")
        FileOutputStream(tmp).use { it.write(o.toString().toByteArray()); it.fd.sync() }
        // Once a day the last good file is kept as a spare.
        if (file.exists() && (!spare.exists() || java.time.Instant.ofEpochMilli(spare.lastModified()).atZone(java.time.ZoneId.systemDefault()).toLocalDate() < LocalDate.now()))
            runCatching { file.copyTo(spare, overwrite = true); spare.setLastModified(System.currentTimeMillis()) }
        Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private fun json(d: Days) = JSONObject().also { root ->
        d.forEach { (date, m) -> root.put(date.toString(), JSONObject().also { j -> m.forEach { (k, v) -> j.put(k.name, v) } }) }
    }

    companion object {
        fun parse(text: String): Opened {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return Opened(Saved(), 0, true)
            var skipped = 0
            fun layer(k: String): Days = days(o, k) { skipped++ }
            val p = runCatching { profile(o) }.getOrElse { skipped++; null }
            val s = Saved(profile = p, synced = layer("synced"), manual = layer("manual"), live = layer("live"), band = layer("band"),
                bandAddress = if (o.has("bandAddress")) o.optString("bandAddress") else null, history = layer("history"), phone = layer("phone"), phoneAll = layer("phoneAll"), check = layer("check"))
            return Opened(s, skipped, false)
        }
        private fun profile(o: JSONObject) = o.optJSONObject("profile")?.let {
            Profile(LocalDate.parse(it.getString("birth")), it.getBoolean("male"), it.getDouble("height"), it.getDouble("weight"), it.getDouble("need"))
        }

        private fun days(o: JSONObject, key: String, bad: (() -> Unit)? = null): Days {
            val root = o.optJSONObject(key) ?: return emptyMap()
            return root.keys().asSequence().mapNotNull { d ->
                try { val j = root.getJSONObject(d); LocalDate.parse(d) to Metric.entries.filter { j.has(it.name) }.associateWith { j.getDouble(it.name) } }
                catch (e: Exception) { if (bad == null) throw e; bad(); null }
            }.toMap()
        }
    }
}
