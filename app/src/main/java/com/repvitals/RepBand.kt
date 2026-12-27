package com.repvitals

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Build
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.LocalDate
import java.util.UUID

/** A problem worth showing to the user as-is. */
open class RepException(message: String) : Exception(message)
/** Another read is running, or NoiseFit is: worth trying again shortly. */
class RepBusy(message: String, val wait: Long = 3_000) : RepException(message)

/** Latest raw reply per day and metric, so data survives NoiseFit clearing the band and can be re-decoded. */
class RepRaw(context: Context) {
    private val dir = File(context.filesDir, "rep_raw")
    /** Saved after that day ended, so there is nothing more to read. */
    fun complete(d: LocalDate, metric: Int) = File(dir, "${d}_$metric.bin").let { it.exists() && it.lastModified() <= System.currentTimeMillis() && java.time.Instant.ofEpochMilli(it.lastModified()).atZone(zone(d) ?: java.time.ZoneId.systemDefault()).toLocalDate() > d &&
        // An empty file after a power cut, or a day the band hadn't finished writing, is read again.
        runCatching { RepProtocol.decodeSeries(it.readBytes()) }.getOrNull()?.let { s -> metric !in RepProtocol.SLOTTED || RepProtocol.ended(s) } == true }
    /** Where the phone was when this day, or this kind of record, was first read. */
    private fun zone(d: LocalDate, metric: Int? = null): java.time.ZoneId? = listOfNotNull(metric?.let { "${d}_$it.zone" }, "$d.zone").firstNotNullOfOrNull { n -> File(dir, n).takeIf { it.exists() }?.let { f -> runCatching { java.time.ZoneId.of(f.readText()) }.getOrNull() } }
    enum class Saved { NEW, SAME, MERGED, KEPT_OLD, UNREADABLE }
    /** Adds a reply without ever losing what an earlier one held. */
    fun save(d: LocalDate, metric: Int, m: ByteArray): Saved {
        dir.mkdirs()
        // Sleep is stored as moments in time: the zone it was read in keeps past nights right after a flight. A nap after landing has its own.
        val here = java.time.ZoneId.systemDefault(); File(dir, "$d.zone").let { if (!it.exists()) it.writeText(here.id) }
        if (metric in MOMENTS) File(dir, "${d}_$metric.zone").let { if (!it.exists()) it.writeText(((if (File(dir, "${d}_$metric.bin").exists()) zone(d) else null) ?: here).id) }
        val file = File(dir, "${d}_$metric.bin"); val z = java.time.ZoneId.systemDefault()
        val new = runCatching { RepProtocol.decodeSeries(m) }.getOrNull() ?: return Saved.UNREADABLE
        val before = file.takeIf { it.exists() }?.readBytes(); val old = before?.let { runCatching { RepProtocol.decodeSeries(it) }.getOrNull() }
        fun aside(start: java.time.LocalDateTime) = file.copyTo(File(dir, "${d}_${metric}_${start.toString().filter(Char::isDigit)}.bin"), overwrite = true)
        var write = m; var how = Saved.NEW
        try {
            if (old != null) when (metric) {
                // Naps and walks come as lists that NoiseFit's sync empties: a shorter list can still hold a new entry.
                RepProtocol.M_NAP, RepProtocol.M_SPORT -> {
                    val was = RepProtocol.spans(old); val now = RepProtocol.spans(new)
                    fun missing(x: Pair<java.time.LocalDateTime, java.time.LocalDateTime>, l: List<Pair<java.time.LocalDateTime, java.time.LocalDateTime>>) = l.none { it.first <= x.first && it.second >= x.second }
                    if (now.none { missing(it, was) }) return if (now.size == was.size) Saved.SAME else Saved.KEPT_OLD
                    was.firstOrNull { missing(it, now) }?.let { aside(it.first); how = Saved.MERGED }
                }
                in RepProtocol.SLOTTED, RepProtocol.M_ACTIVITY -> {
                    val both = RepProtocol.mergeSlots(before, m)
                    if (both == null) { if (RepProtocol.richness(new) < RepProtocol.richness(old)) return Saved.KEPT_OLD }
                    else {
                        if (both.contentEquals(before)) return if (m.contentEquals(before)) Saved.SAME else Saved.KEPT_OLD
                        // The first time a merge changes a day, keep the original. Not ".bin": that would be read as a second copy of the day.
                        if (!both.contentEquals(m)) { how = Saved.MERGED; File(dir, "${d}_$metric.pre").let { if (!it.exists()) file.copyTo(it) } }
                        write = both
                    }
                }
                else -> {
                    if (RepProtocol.richness(new) < RepProtocol.richness(old)) return Saved.KEPT_OLD
                    // If the band swapped the night for a nap or for another part of the night, keep both.
                    if (metric == RepProtocol.M_SLEEP) { val a = RepProtocol.decodeSleep(old, z); val b = RepProtocol.decodeSleep(new, z)
                        // A sync in the middle of the night can also bring a part that overlaps: only a record that covers the old one may replace it.
                        if (a != null && b == null) return Saved.KEPT_OLD // a doze, or a record without its end
                        if (a != null && b != null && (b.start > a.start || b.end < a.end)) { file.copyTo(File(dir, "${d}_${metric}_${(a.start.toString() + a.end).filter(Char::isDigit)}.bin"), overwrite = true); how = Saved.MERGED } }
                }
            }
        } catch (e: Exception) { return Saved.KEPT_OLD } // can't compare the two: the copy we have stays
        val tmp = File(dir, "tmp"); tmp.writeBytes(write)
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        return how
    }
    /** A band whose clock is a day behind still counts on yesterday's total. That shows when [total] carries on from yesterday's record and today has none. */
    fun yesterdays(total: Int, today: LocalDate = LocalDate.now()): Boolean {
        fun walked(d: LocalDate) = File(dir, "${d}_${RepProtocol.M_ACTIVITY}.bin").takeIf { it.exists() }?.let { f -> runCatching { RepProtocol.decodeSeries(f.readBytes())?.let { RepProtocol.steps(it) } }.getOrNull() } ?: 0
        if (walked(today) > 0) { behind = null; return false }
        // Once seen it holds for the day, as the total grows away from the record.
        if (behind == today) return true
        val before = walked(today.minusDays(1))
        return (before >= 500 && total in before..before + 300).also { if (it) behind = today }
    }
    fun load(from: LocalDate): List<RepProtocol.Series> = dir.listFiles().orEmpty()
        .filter { f -> f.name.endsWith(".bin") && runCatching { LocalDate.parse(f.name.take(10)) >= from }.getOrDefault(false) }
        // One damaged file must not hide the rest.
        .flatMap { f -> runCatching { RepProtocol.decodeAll(f.readBytes()) }.getOrDefault(emptyList()) }
        .also { l -> l.groupBy { it.date to it.metric }.forEach { (k, same) -> val z = zone(k.first, k.second.takeIf { it in MOMENTS }); same.forEach { it.zone = z } } }
    /** Every battery reading ever kept, for changes over months. */
    fun allBattery(): List<Pair<java.time.LocalDateTime, Int>> { val now = java.time.LocalDateTime.now(); return dir.listFiles().orEmpty().filter { it.name.endsWith("_${RepProtocol.M_BATTERY}.bin") }
        .flatMap { f -> runCatching { RepProtocol.decodeAll(f.readBytes()) }.getOrDefault(emptyList()) }.flatMap { RepProtocol.slots(it) }.filter { it.second in 1..100 && it.first <= now } }
    /** When the band last answered, so the app can say how old its readings are. */
    fun lastRead(): Long? = File(dir, "read_at").takeIf { it.exists() }?.readText()?.toLongOrNull() ?: dir.listFiles()?.filter { it.name.endsWith(".bin") }?.maxOfOrNull { it.lastModified() }
    /** Phone steps after this moment can't be in the band's total. */
    fun stepsRead(): Long = File(dir, "steps_at").takeIf { it.exists() }?.readText()?.toLongOrNull() ?: 0L
    fun markSteps() { dir.mkdirs(); File(dir, "steps_at").writeText("${System.currentTimeMillis()}") }
    fun markRead() { dir.mkdirs(); File(dir, "read_at").writeText("${System.currentTimeMillis()}") }
    /** Every change of the band's battery, or one line each half hour. */
    @Synchronized fun saveBattery(b: RepProtocol.Battery) {
        val last = batteryLog().lastOrNull(); val now = System.currentTimeMillis()
        if (last != null && last.second == b && now - last.first < 30 * 60_000) return
        dir.mkdirs(); val f = File(dir, "battery.txt"); val lines = if (f.exists()) f.readLines() else emptyList()
        f.writeText((lines.takeLast(800) + "$now,${b.percent},${b.charge}").joinToString("\n"))
    }
    fun batteryLog(): List<Pair<Long, RepProtocol.Battery>> = File(dir, "battery.txt").takeIf { it.exists() }?.readLines().orEmpty().mapNotNull { l ->
        l.split(",").mapNotNull { it.toLongOrNull() }.takeIf { it.size == 3 }?.let { it[0] to RepProtocol.Battery(it[1].toInt(), it[2].toInt()) } }
    fun clear() { dir.deleteRecursively() }
    internal companion object { @Volatile var behind: LocalDate? = null; private val MOMENTS = setOf(RepProtocol.M_SLEEP, RepProtocol.M_NAP, RepProtocol.M_SPORT) }
}

data class RepReport(val info: RepProtocol.Info?, val stored: Map<LocalDate, List<Int>>, val received: Map<LocalDate, List<Int>>, val clockUnset: Boolean, val address: String, val stepsToday: Int?, val clockBehind: Boolean = false)

/**
 * True when the band can be reached. With the Bluetooth switch off, Android often keeps the low-energy radio running for
 * nearby-device scanning, and then a low-energy link still works; Android hands out a scanner exactly in those two cases.
 */
fun lowEnergyReady(c: Context): Boolean = c.getSystemService(BluetoothManager::class.java)?.adapter?.let { a -> a.isEnabled || runCatching { a.bluetoothLeScanner != null }.getOrDefault(false) } == true

/** Talks to the Noise REP directly. Callers must hold the Bluetooth permissions. One session at a time. */
@SuppressLint("MissingPermission")
class RepBand(private val context: Context) {
    private companion object {
        /** Shared, so the background read and the open app never talk to the band together. */
        val lock = Mutex()
        fun id(s: String): UUID = UUID.fromString("16186f0$s-0000-1000-8000-00807f9b34fb")
        val SERVICE = id("0"); val REPLY = id("1"); val COMMAND = id("2"); val FILES = id("3")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        val NAME = Regex("^(noise[ _]?rep|luna)", RegexOption.IGNORE_CASE)
    }
    private val manager get() = context.getSystemService(BluetoothManager::class.java)

    private suspend fun find(address: String?, search: Boolean): BluetoothDevice {
        val a = manager?.adapter
        if (a == null || !lowEnergyReady(context)) throw RepException("Turn Bluetooth on first")
        // While NoiseFit holds the link the band doesn't advertise, but Android still lists it here.
        val held = runCatching { manager.getConnectedDevices(BluetoothProfile.GATT) }.getOrDefault(emptyList())
        held.firstOrNull { if (address != null) it.address == address else it.name?.let(NAME::containsMatchIn) == true }?.let { return it }
        // NoiseFit connects by address, so Android may not know the band's name: check for its service instead.
        if (address == null) for (d in held) if (d.name == null && isRep(d)) return d
        // With the switch off Android lists no links and hides names, so go straight to the band we know.
        if (!a.isEnabled && address != null) return a.getRemoteDevice(address)
        // In the background Android blocks open searches, so go straight to the known band.
        if (!search) return a.getRemoteDevice(address ?: throw RepException("No band known yet"))
        val scanner = a.bluetoothLeScanner ?: throw RepException("Turn Bluetooth on first")
        val hit = MutableStateFlow<BluetoothDevice?>(null)
        val failed = MutableStateFlow(0)
        val cb = object : ScanCallback() {
            override fun onScanResult(t: Int, r: ScanResult) {
                val name = r.scanRecord?.deviceName ?: r.device.name
                if (if (address != null) r.device.address == address else name != null && NAME.containsMatchIn(name)) hit.value = r.device
            }
            override fun onScanFailed(code: Int) { failed.value = code }
        }
        scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        try { withTimeoutOrNull(45_000) { hit.first { it != null } } } finally { runCatching { scanner.stopScan(cb) } }
        return hit.value ?: throw RepException(if (failed.value != 0) "Bluetooth search failed (code ${failed.value})"
            else "Band not found. Put it on its powered charging dock until the light flashes blue, turn Bluetooth off on any other phone it uses, then try again.")
    }

    private suspend fun isRep(d: BluetoothDevice): Boolean {
        val link = Link()
        return try {
            link.gatt = d.connectGatt(context, false, link, BluetoothDevice.TRANSPORT_LE) ?: return false
            link.await("connect") == 0 && link.gatt.discoverServices() && link.await("services", 20_000) == 0 && link.gatt.getService(SERVICE) != null
        } catch (e: RepException) { false }
        finally { runCatching { link.gatt.disconnect(); link.gatt.close() } }
    }

    private inner class Link : BluetoothGattCallback() {
        val ops = Channel<Pair<String, Int>>(Channel.UNLIMITED)
        val inbox = Channel<Pair<UUID, ByteArray>>(Channel.UNLIMITED)
        val acks = Channel<Int>(Channel.UNLIMITED)
        val messages = Channel<ByteArray>(Channel.UNLIMITED)
        val writing = Mutex()
        var mtu = 23
        val gone = CompletableDeferred<Unit>()
        lateinit var gatt: BluetoothGatt
        lateinit var command: BluetoothGattCharacteristic

        private fun done(op: String, status: Int) { ops.trySend(op to status) }
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, new: Int) {
            RepLog.add(context, RepLog.What.LINK, "status" to status, "state" to new)
            if (new == BluetoothProfile.STATE_CONNECTED) done("connect", status)
            else if (new == BluetoothProfile.STATE_DISCONNECTED) {
                gone.complete(Unit)
                val e = RepException("The band disconnected (code $status). Force-stop NoiseFit and try again.")
                ops.close(e); inbox.close(e); acks.close(e); messages.close(e)
            }
        }
        override fun onMtuChanged(g: BluetoothGatt, m: Int, status: Int) { if (status == 0) mtu = m; done("mtu", status) }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = done("services", status)
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = done("notify", status)
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = done("write", status)
        @Deprecated("Used by Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT < 33) inbox.trySend(c.uuid to c.value.copyOf())
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray) { inbox.trySend(c.uuid to v) }

        suspend fun await(op: String, ms: Long = 10_000): Int = withTimeoutOrNull(ms) {
            var r = ops.receive(); while (r.first != op) r = ops.receive(); r.second
        } ?: throw RepException("The band stopped responding ($op)")

        @Suppress("DEPRECATION")
        suspend fun write(c: BluetoothGattCharacteristic, v: ByteArray) = writing.withLock {
            val type = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            val ok = if (Build.VERSION.SDK_INT >= 33) gatt.writeCharacteristic(c, v, type) == BluetoothStatusCodes.SUCCESS
                else { c.writeType = type; c.value = v; gatt.writeCharacteristic(c) }
            if (!ok) throw RepException("Android couldn't send to the band")
            await("write"); Unit
        }

        @Suppress("DEPRECATION")
        suspend fun open(d: BluetoothDevice) {
            gatt = d.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE) ?: throw RepException("Couldn't open Bluetooth")
            await("connect", 20_000)
            if (gatt.requestMtu(247)) await("mtu")
            if (!gatt.discoverServices()) throw RepException("Couldn't read the band's services")
            await("services", 20_000)
            val s = gatt.getService(SERVICE) ?: throw RepException("This device doesn't have the Noise REP data service")
            command = s.getCharacteristic(COMMAND) ?: throw RepException("The band's command channel is missing")
            for (u in listOf(REPLY, COMMAND, FILES)) {
                val c = s.getCharacteristic(u) ?: continue
                gatt.setCharacteristicNotification(c, true)
                val cccd = c.getDescriptor(CCCD) ?: continue
                val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                val ok = if (Build.VERSION.SDK_INT >= 33) gatt.writeDescriptor(cccd, on) == BluetoothStatusCodes.SUCCESS
                    else { cccd.value = on; gatt.writeDescriptor(cccd) }
                if (!ok || await("notify") != 0) throw RepException("The band refused to send data")
            }
        }

        /** Reassembles incoming transfers and returns the acknowledgements the band waits for. */
        suspend fun pump() {
            val asm = mutableMapOf<UUID, RepProtocol.Assembler>()
            for ((u, f) in inbox) {
                // Workout files belong to NoiseFit: we never ask for them, so we must not answer for it either.
                if (u == FILES) continue
                val o = asm.getOrPut(u) { RepProtocol.Assembler() }.feed(f)
                o.ack?.let { acks.trySend(it) }
                o.reply?.let { r -> gatt.getService(SERVICE)?.getCharacteristic(u)?.let { write(it, r) } }
                o.message?.let { messages.trySend(it) }
            }
        }

        private suspend fun ack(): Int? = withTimeoutOrNull(5_000) { acks.receive() }

        suspend fun send(m: ByteArray) {
            repeat(3) { attempt ->
                while (acks.tryReceive().isSuccess) Unit
                val parts = RepProtocol.chunks(m, minOf(RepProtocol.CHUNK, mtu - 5))
                write(command, RepProtocol.startFrame(parts.size))
                if (ack() == 1) {
                    parts.forEach { write(command, it) }
                    if (ack() == 0) return
                }
                delay(1_500L * (attempt + 1))
            }
            throw RepException("The band is busy. Force-stop NoiseFit and try again.")
        }

        /** Null if the band answers without data, or not at all. */
        suspend fun ask(m: ByteArray, type: Int, matches: (ByteArray) -> Boolean = { true }): ByteArray? {
            while (messages.tryReceive().isSuccess) Unit
            send(m)
            return withTimeoutOrNull(15_000) {
                var r = messages.receive()
                while (RepProtocol.type(r) != type || !matches(r)) r = messages.receive()
                r
            }
        }
    }

    /** Whether some app already holds a link to the band. With the Bluetooth switch off Android won't say, so then it counts as held. */
    private fun taken(d: BluetoothDevice) = manager?.adapter?.isEnabled != true || runCatching { manager.getConnectedDevices(BluetoothProfile.GATT).any { it.address == d.address } }.getOrDefault(true)

    private suspend fun <T> session(address: String?, step: (String) -> Unit, search: Boolean = true, listen: Boolean = !search, block: suspend Link.(String) -> T): T {
        // The last session may still be saying goodbye.
        if (withTimeoutOrNull(6_000) { lock.lock(); true } != true) throw RepBusy("The band is being read right now. Try again in a minute.")
        try {
            step("Looking for your band (up to 45 seconds). If it isn't found, put it on its charging dock so the light flashes blue.")
            val d = find(address, search)
            step("Connecting…")
            // Checked before we connect, as afterwards the list shows our own link. The end of our last one may still be on it for a moment.
            var shared = listen && taken(d); if (shared) { delay(2_500); shared = taken(d) }
            val link = Link()
            try {
                link.open(d)
                // On automatic reads NoiseFit goes first: both would answer the same transfers and could stall each other.
                if (listen && withTimeoutOrNull(2_000) { link.inbox.receive() } != null) {
                    if (shared) throw RepBusy("Another app is using the band", 60_000)
                    // Nobody else holds the band, so this is our own stream, left on when Android closed the app.
                    LiveMark.set(context, true)
                }
                // Separate scope: after a cancel, the closing "stop live" command still needs its acknowledgements.
                val pump = CoroutineScope(Dispatchers.Default).launch {
                    try { link.pump() } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { link.acks.close(e); link.messages.close(e) }
                }
                try {
                    if (LiveMark.left(context)) withTimeoutOrNull(5_000) { try { link.send(RepProtocol.live(false)); LiveMark.set(context, false) } catch (e: RepException) { } }
                    return link.block(d.address)
                } finally { pump.cancel() }
            } finally {
                // Closing before the goodbye arrives can leave Android holding the link.
                withContext(NonCancellable) { runCatching { link.gatt.disconnect(); withTimeoutOrNull(1_500) { link.gone.await() }; link.gatt.close() } }
            }
        } finally { lock.unlock() }
    }

    /** Reads the stored days without marking anything as received, so NoiseFit can still sync them. [all] reads again what is already complete, and today's live step total. */
    suspend fun sync(address: String?, raw: RepRaw, search: Boolean = true, all: Boolean = true, progress: (Float) -> Unit = {}, known: (String) -> Unit = {}, step: (String) -> Unit): RepReport { val c = Counts(); val began = System.currentTimeMillis(); var why = RepLog.Why.STOPPED
    RepLog.add(context, RepLog.What.READ, "tapped" to all, "background" to !search)
    try { return session(address, step, search, listen = !all) { found ->
        // Its name and version are only shown, so an answer in a new shape doesn't stop the reading.
        val info = (ask(RepProtocol.info(), RepProtocol.INFO) ?: throw RepException("Connected, but the band didn't identify itself. Force-stop NoiseFit and try again.")).let { RepProtocol.decodeInfo(it) }
        known(found)
        // Nice to have: a band that doesn't answer this must still be read.
        try { ask(RepProtocol.battery(), RepProtocol.BATTERY)?.let { RepProtocol.decodeBattery(it) }?.let(raw::saveBattery) } catch (e: RepException) { }
        val index = ask(RepProtocol.index(), RepProtocol.INDEX) ?: ask(RepProtocol.index(), RepProtocol.INDEX)
        if (index == null) RepLog.add(context, RepLog.What.NO_LIST)
        val listed = index?.let { RepProtocol.decodeIndex(it) }.orEmpty()
        val today = LocalDate.now()
        val clockUnset = listed.isNotEmpty() && listed.all { it.first.year < 2020 }
        // An afternoon nap can be filed under tomorrow, as NoiseFit does, so tomorrow's sleep is asked for too.
        val next = today.plusDays(1)
        val days = (listed.map { it.first }.filter { it in today.minusDays(60)..today } + today + next + if (listed.isEmpty()) listOf(today.minusDays(1)) else emptyList()).distinct().sortedDescending()
        val received = mutableMapOf<LocalDate, MutableList<Int>>()
        // Everything to ask for, worked out first so the progress shown is real.
        val plan = if (clockUnset) emptyList() else days.flatMap { day -> RepProtocol.WANTED.filter { metric ->
            (day != next || metric == RepProtocol.M_SLEEP || metric == RepProtocol.M_NAP) &&
                (metric in RepProtocol.UNLISTED || listed.isEmpty() || (day to metric) in listed) && (all || !raw.complete(day, metric)) }.map { day to it } }
        val parts = plan.size + if (clockUnset || !all) 0 else 2 // today's steps take about as long as two records
        step("Reading your band…"); progress(0f)
        var failed = 0; var late = false; c.asked = plan.size
        for ((i, p) in plan.withIndex()) {
            val (day, metric) = p; progress(i / parts.toFloat())
            if (c.silent >= 4 && c.got + c.empty + c.unreadable == 0) throw RepException("The band connected but isn't answering. Force-stop NoiseFit and try again.")
            // One record that won't come doesn't cost the others; three in a row mean the band is gone.
            try {
                suspend fun get() = ask(RepProtocol.series(day, metric), RepProtocol.SERIES) { r ->
                    RepProtocol.decodeSeries(r).let { it == null || (it.metric == metric && it.date == day) }
                }
                // An empty answer names no record: right after a silence it may belong to the one before.
                var m = get(); if (late && m != null && RepProtocol.decodeSeries(m) == null) m = get(); late = m == null
                failed = 0
                if (m == null) { c.silent++; RepLog.add(context, RepLog.What.SILENT, "record" to metric); continue }
                if (RepProtocol.decodeSeries(m) == null) { if (RepProtocol.holds(m)) c.unreadable++ else c.empty++; continue } // status-only reply: nothing stored
                when (raw.save(day, metric, m)) { RepRaw.Saved.MERGED -> c.merged++; RepRaw.Saved.KEPT_OLD -> c.kept++; RepRaw.Saved.UNREADABLE -> c.unreadable++; else -> Unit }
                c.got++
                received.getOrPut(day) { mutableListOf() } += metric
            } catch (e: RepException) {
                RepLog.add(context, RepLog.What.FAILED, "record" to metric)
                if (++failed >= 3) throw RepException("Saved ${c.got} of ${plan.size} records, then the band stopped answering. Keep it close and try again.")
            }
        }
        if (c.got == 0 && c.unreadable > 0) throw RepException("The band answered in a way this version can't read. Its software may have been updated.")
        if (parts > 0) progress(plan.size / parts.toFloat())
        val total = if (clockUnset || !all) null else stepsNow()
        val behind = total != null && raw.yesterdays(total); val steps = total.takeIf { !behind }
        progress(1f)
        // Without a single answer the readings are as old as before.
        if (plan.isEmpty() || c.got + c.empty > 0) raw.markRead(); if (steps != null || received[today].orEmpty().any { it == RepProtocol.M_ACTIVITY || it == RepProtocol.M_HR }) raw.markSteps()
        RepReport(info, listed.groupBy({ it.first }, { it.second }), received, clockUnset, found, steps, behind).also { why = RepLog.Why.DONE }
    } } catch (e: RepBusy) { why = RepLog.Why.BUSY; throw e } catch (e: RepException) { why = RepLog.Why.FAILED; throw e }
    finally { RepLog.add(context, RepLog.What.READ_END, "why" to why, "asked" to c.asked, "got" to c.got, "empty" to c.empty, "silent" to c.silent, "merged" to c.merged, "kept" to c.kept, "unreadable" to c.unreadable, "seconds" to (System.currentTimeMillis() - began) / 1000) }
    }
    private class Counts { var asked = 0; var got = 0; var empty = 0; var silent = 0; var merged = 0; var kept = 0; var unreadable = 0 }

    /** The live report carries today's step total, even when the stored record isn't ready. Optional: never fails a read. */
    private suspend fun Link.stepsNow(): Int? = try {
        LiveMark.set(context, true)
        send(RepProtocol.live(true))
        withTimeoutOrNull(12_000) {
            var m = messages.receive()
            while (RepProtocol.type(m) != RepProtocol.LIVE_REPORT) m = messages.receive()
            RepProtocol.decodeLiveSteps(m)
        }
    } catch (e: RepException) { null }
    finally { withContext(NonCancellable) { withTimeoutOrNull(3_000) { runCatching { send(RepProtocol.live(false)); LiveMark.set(context, false) } } } }

    /** Streams heart rate and today's step total (about every 10 s) until cancelled. Heart rate is null when the band has no pulse. */
    suspend fun live(address: String?, step: (String) -> Unit, battery: (RepProtocol.Battery) -> Unit = {}, auto: Boolean = false, report: (Int?, Int?) -> Unit): Unit = session(address, step, listen = auto) {
        var seen = System.currentTimeMillis()
        try {
            while (true) {
                LiveMark.set(context, true)
                send(RepProtocol.live(true))
                step("Live from your band")
                withTimeoutOrNull(10_000) {
                    while (true) {
                        val m = messages.receive()
                        if (RepProtocol.type(m) != RepProtocol.LIVE_REPORT) continue
                        RepProtocol.decodeLiveBattery(m)?.let(battery)
                        val hr = RepProtocol.decodeLiveHr(m); val now = System.currentTimeMillis()
                        if (hr != null) seen = now
                        // A single empty report is normal; half a minute without a pulse means the band is off.
                        if (hr != null || now - seen > 30_000) report(hr, RepProtocol.decodeLiveSteps(m)) else report(-1, RepProtocol.decodeLiveSteps(m))
                    }
                }
                if (System.currentTimeMillis() - seen > 30_000) report(null, null)
            }
        } finally { withContext(NonCancellable) { withTimeoutOrNull(3_000) { runCatching { send(RepProtocol.live(false)); LiveMark.set(context, false) } } } }
    }
}

/** Remembers that the band was asked to send live readings and hasn't yet been told to stop, even if Android closes the app in between. */
object LiveMark {
    private fun prefs(c: Context) = c.getSharedPreferences("live", Context.MODE_PRIVATE)
    fun set(c: Context, on: Boolean) { if (left(c) != on) prefs(c).edit().putBoolean("on", on).commit() }
    fun left(c: Context) = prefs(c).getBoolean("on", false)
}
