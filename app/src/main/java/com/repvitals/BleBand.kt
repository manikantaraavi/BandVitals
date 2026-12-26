package com.repvitals

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

data class Found(val address: String, val name: String, val paired: Boolean)
data class BleState(
    val scanning: Boolean = false,
    val found: List<Found> = emptyList(),
    val status: String = "Not connected",
    val connected: Boolean = false,
    val battery: Int? = null,
    val hasHeartRate: Boolean? = null, // null until services are read
    val services: List<String> = emptyList(),
    val bpm: Int? = null,
)

/** Reads only the public Bluetooth heart-rate and battery services. Callers must hold BLE permissions. */
@SuppressLint("MissingPermission")
class BleBand(private val context: Context) {
    companion object {
        private fun uuid(short: String) = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")
        val HR = uuid("180d"); val HR_DATA = uuid("2a37")
        val BATTERY = uuid("180f"); val BATTERY_LEVEL = uuid("2a19")
        val CCCD = uuid("2902")

        /** Parses a Heart Rate Measurement packet into bpm and RR intervals (ms). */
        fun parseHr(b: ByteArray): Pair<Int, List<Double>>? {
            fun u8(i: Int) = b[i].toInt() and 0xff
            if (b.size < 2) return null
            val flags = u8(0)
            val wide = flags and 1 != 0
            if (wide && b.size < 3) return null
            val bpm = if (wide) u8(1) or (u8(2) shl 8) else u8(1)
            var i = if (wide) 3 else 2
            if (flags and 8 != 0) i += 2 // energy expended
            val rr = mutableListOf<Double>()
            if (flags and 16 != 0) while (i + 1 < b.size) { rr += (u8(i) or (u8(i + 1) shl 8)) * 1000.0 / 1024; i += 2 }
            return bpm to rr
        }
    }

    val state = MutableStateFlow(BleState())
    var onBeat: ((bpm: Int, rr: List<Double>) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var gatt: BluetoothGatt? = null
    private val stopScan = Runnable { stopScan() }

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            val name = r.scanRecord?.deviceName ?: r.device.name ?: return
            state.update { s ->
                if (s.found.any { it.address == r.device.address }) s
                else s.copy(found = s.found + Found(r.device.address, name, false))
            }
        }
        override fun onScanFailed(code: Int) = state.update { it.copy(scanning = false, status = "Scan failed (code $code)") }
    }

    fun scan() {
        val a = adapter
        if (a == null || !lowEnergyReady(context)) { state.update { it.copy(status = "Turn Bluetooth on first") }; return }
        stopScan()
        // A band held by NoiseFit doesn't advertise, so list already-paired devices too.
        state.update { s -> s.copy(scanning = true, found = a.bondedDevices.map { Found(it.address, it.name ?: it.address, true) }) }
        a.bluetoothLeScanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCb)
        main.postDelayed(stopScan, 15_000)
    }

    fun stopScan() {
        main.removeCallbacks(stopScan)
        if (state.value.scanning) runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCb) }
        state.update { it.copy(scanning = false) }
    }

    fun connect(d: Found) {
        stopScan(); close()
        state.update { it.copy(status = "Connecting to ${d.name}…", services = emptyList(), hasHeartRate = null, battery = null) }
        gatt = adapter?.getRemoteDevice(d.address)?.connectGatt(context, false, gattCb, BluetoothDevice.TRANSPORT_LE)
    }

    fun close() {
        gatt?.let { it.disconnect(); it.close() }
        gatt = null
        state.update { it.copy(connected = false, bpm = null, status = "Not connected") }
    }

    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, new: Int) {
            if (g !== gatt) return
            if (new == BluetoothProfile.STATE_CONNECTED) {
                state.update { it.copy(connected = true, status = "Connected, reading services…") }
                g.discoverServices()
            } else if (new == BluetoothProfile.STATE_DISCONNECTED) {
                g.close(); gatt = null
                state.update { it.copy(connected = false, bpm = null, status = if (status == 0) "Disconnected" else "Disconnected (code $status)") }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val hr = g.getService(HR)?.getCharacteristic(HR_DATA)
            state.update { s ->
                s.copy(hasHeartRate = hr != null, services = g.services.map { describe(it.uuid) },
                    status = if (hr != null) "Connected" else "Connected, but no standard heart-rate service")
            }
            // GATT allows one operation at a time: subscribe first, then read battery.
            if (hr == null || !subscribe(g, hr)) readBattery(g)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) state.update { it.copy(status = "Band refused heart-rate updates (code $status)") }
            readBattery(g)
        }

        @Deprecated("Used by Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT < 33) beat(c.uuid, c.value)
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray) = beat(c.uuid, v)

        @Deprecated("Used by Android 12 and older")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT < 33 && status == 0) battery(c.uuid, c.value)
        }
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray, status: Int) {
            if (status == 0) battery(c.uuid, v)
        }
    }

    private fun beat(id: UUID, v: ByteArray) {
        if (id != HR_DATA) return
        val (bpm, rr) = parseHr(v) ?: return
        if (bpm == 0) return // sensor has no skin contact yet
        main.post { state.update { it.copy(bpm = bpm) }; onBeat?.invoke(bpm, rr) }
    }

    private fun battery(id: UUID, v: ByteArray) {
        if (id == BATTERY_LEVEL && v.isNotEmpty()) state.update { it.copy(battery = v[0].toInt() and 0xff) }
    }

    private fun readBattery(g: BluetoothGatt) { g.getService(BATTERY)?.getCharacteristic(BATTERY_LEVEL)?.let { g.readCharacteristic(it) } }

    @Suppress("DEPRECATION")
    private fun subscribe(g: BluetoothGatt, c: BluetoothGattCharacteristic): Boolean {
        if (!g.setCharacteristicNotification(c, true)) return false
        val d = c.getDescriptor(CCCD) ?: return false
        val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, on) == BluetoothStatusCodes.SUCCESS
        else { d.value = on; g.writeDescriptor(d) }
    }

    private fun describe(u: UUID): String {
        val s = u.toString()
        if (!s.endsWith("-0000-1000-8000-00805f9b34fb")) return "Vendor-specific  $s"
        val id = s.substring(4, 8)
        val name = mapOf("180d" to "Heart rate", "180f" to "Battery", "180a" to "Device info", "1800" to "Generic access",
            "1801" to "Generic attribute", "1822" to "Pulse oximeter", "1812" to "Input device")[id] ?: "Other"
        return "$name  0x$id"
    }
}
