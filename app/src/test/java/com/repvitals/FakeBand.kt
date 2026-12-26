package com.repvitals
import android.bluetooth.*
import android.content.Context
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBluetoothGatt
import java.util.UUID

/** A pretend band: answers each request with whatever [answer] gives, or stays silent on null. */
@Implements(BluetoothGatt::class)
class FakeGatt : ShadowBluetoothGatt() {
    companion object {
        var answer: (ByteArray) -> List<ByteArray> = { emptyList() }
        val asked = java.util.Collections.synchronizedList(mutableListOf<ByteArray>()); val raw = java.util.Collections.synchronizedList(mutableListOf<ByteArray>())
        fun id(s: String): UUID = UUID.fromString("16186f0$s-0000-1000-8000-00807f9b34fb")
        var dropAfter = Int.MAX_VALUE
    }
    @org.robolectric.annotation.RealObject lateinit var g: BluetoothGatt
    private val service = BluetoothGattService(id("0"), 0).apply { for (c in 1..3) addCharacteristic(BluetoothGattCharacteristic(id("$c"), 0x14, 0x10).apply { addDescriptor(BluetoothGattDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"), 16)) }) }
    override fun setGattCallback(cb: BluetoothGattCallback) { super.setGattCallback(cb); cb.onConnectionStateChange(g, 0, 2) }
    private var left = 0; private var got = ByteArray(0)
    private fun say(c: String, v: ByteArray) = gattCallback.onCharacteristicChanged(g, service.getCharacteristic(id(c)), v)
    @Implementation override fun requestMtu(m: Int): Boolean { gattCallback.onMtuChanged(g, 247, 0); return true }
    @Implementation override fun discoverServices(): Boolean { gattCallback.onServicesDiscovered(g, 0); return true }
    @Implementation override fun getService(u: UUID): BluetoothGattService? = service.takeIf { it.uuid == u }
    @Implementation override fun setCharacteristicNotification(c: BluetoothGattCharacteristic, on: Boolean) = true
    @Implementation override fun writeDescriptor(d: BluetoothGattDescriptor, v: ByteArray): Int { gattCallback.onDescriptorWrite(g, d, 0); return 0 }
    @Implementation override fun disconnect() { gattCallback.onConnectionStateChange(g, 0, 0) }
    @Implementation override fun close() {}
    @Implementation override fun writeCharacteristic(c: BluetoothGattCharacteristic, v: ByteArray, type: Int): Int {
        raw += v; gattCallback.onCharacteristicWrite(g, c, 0)
        if (v.size >= 4 && v[0].toInt() == 0 && v[1].toInt() == 0) { if (v[2].toInt() == 0) { left = v[4].toInt(); got = ByteArray(0); say("2", byteArrayOf(0, 0, 1, 1)) }; return 0 }
        got += v.copyOfRange(2, v.size)
        if (--left == 0) { say("2", byteArrayOf(0, 0, 1, 0)); asked += got; if (asked.size > dropAfter) { dropAfter = Int.MAX_VALUE; disconnect(); return 0 }
            for (m in answer(got)) { val p = RepProtocol.chunks(m); say("1", RepProtocol.startFrame(p.size)); p.forEach { say("1", it) } } }
        return 0
    }
}
