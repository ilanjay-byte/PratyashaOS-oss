package com.agentos.app.health

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.UUID

/**
 * Debug-only probe for the Noise Pulse Go Buzz ("lark", zh/"Apricot" protobuf protocol) —
 * transport decoded from NoiseFit 5.4.8's bundled SDK (com.zhapp.ble):
 *  - service 16186f00-0000-1000-8000-00807f9b34fb; app writes on …6f02, watch replies on …6f01
 *  - header 00 00 00 00 <N lo> <N hi>; chunks <idx lo><idx hi><payload ≤ MTU−2>, idx 1…N
 *  - "ready" ack 00 00 01 01 00 00, "done" ack 00 00 01 00 00 00 (little-endian everywhere)
 *  - payload = protobuf SEWear{ id(1): command, …sub-message }
 *
 * Sends ONLY the SEWear bytes given (default: battery, id 33 → 08 21). Never binds.
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.NOISE_CMD \
 *     --es address D6:2B:16:23:80:FA [--es hex 0821]
 * Logs under tag NoiseProbe.
 */
@SuppressLint("MissingPermission")
class NoiseProbeReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "NoiseProbe"
        private fun u(s: String) = UUID.fromString(s)
        val SERVICE = u("16186f00-0000-1000-8000-00807f9b34fb")
        val CH01 = u("16186f01-0000-1000-8000-00807f9b34fb")
        val CH02 = u("16186f02-0000-1000-8000-00807f9b34fb")
        val CH03 = u("16186f03-0000-1000-8000-00807f9b34fb")
        val CCCD = u("00002902-0000-1000-8000-00805f9b34fb")
        val READY = byteArrayOf(0, 0, 1, 1, 0, 0)
        val DONE = byteArrayOf(0, 0, 1, 0, 0, 0)
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.agentos.app.health.debug.NOISE_CMD") return
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: return
        val address = intent.getStringExtra("address") ?: run { Log.w(TAG, "--es address required"); return }
        val cmd = unhex(intent.getStringExtra("hex") ?: "0821")
        Log.i(TAG, "cmd SEWear=${hex(cmd)} → $address")
        val main = Handler(Looper.getMainLooper())
        adapter.getRemoteDevice(address).connectGatt(context.applicationContext, false, object : BluetoothGattCallback() {
            var mtu = 23
            val writes = ArrayDeque<Pair<UUID, ByteArray>>()
            var writing = false
            var inbox: Array<ByteArray?>? = null
            var bulkBox: Array<ByteArray?>? = null
            var bulk = ByteArray(0)
            var bulkTotal = 0
            var bulkCur = 0
            val idle = Runnable { Log.i(TAG, "idle 6 s — disconnecting"); gattRef?.disconnect() }
            var gattRef: BluetoothGatt? = null
            fun touch() { main.removeCallbacks(idle); main.postDelayed(idle, 6_000) }
            var subs = ArrayDeque<BluetoothGattCharacteristic>()

            fun write(gatt: BluetoothGatt, ch: UUID, data: ByteArray) { writes += ch to data; pump(gatt) }
            fun pump(gatt: BluetoothGatt) {
                if (writing) return
                val (uuid, data) = writes.removeFirstOrNull() ?: return
                val c = gatt.getService(SERVICE)?.getCharacteristic(uuid) ?: return
                writing = true
                Log.i(TAG, "  → ${uuid.toString().substring(4, 8)} ${hex(data)}")
                if (Build.VERSION.SDK_INT >= 33) gatt.writeCharacteristic(c, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                else { @Suppress("DEPRECATION") run { c.value = data; c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE; gatt.writeCharacteristic(c) } }
            }

            override fun onCharacteristicWrite(gatt: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { writing = false; pump(gatt) }

            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                Log.i(TAG, "state=$newState status=$status")
                if (newState == BluetoothProfile.STATE_CONNECTED) gatt.requestMtu(247)
                else if (newState == BluetoothProfile.STATE_DISCONNECTED) gatt.close()
            }

            override fun onMtuChanged(gatt: BluetoothGatt, m: Int, status: Int) { mtu = m; Log.i(TAG, "mtu=$m"); gatt.discoverServices() }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val svc = gatt.getService(SERVICE) ?: run { Log.e(TAG, "no protobuf service"); gatt.disconnect(); return }
                subs = ArrayDeque(svc.characteristics.filter { it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 })
                subscribeNext(gatt)
            }

            fun subscribeNext(gatt: BluetoothGatt) {
                val c = subs.removeFirstOrNull()
                if (c == null) { send(gatt); return }
                gatt.setCharacteristicNotification(c, true)
                val d = c.getDescriptor(CCCD)
                if (Build.VERSION.SDK_INT >= 33) gatt.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                else { @Suppress("DEPRECATION") run { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; gatt.writeDescriptor(d) } }
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = subscribeNext(gatt)

            val payload = mtu - 3 - 2
            fun chunks(): List<ByteArray> {
                val size = (mtu - 3 - 2).coerceAtLeast(18)
                return cmd.toList().chunked(size).mapIndexed { i, part -> byteArrayOf((i + 1).toByte(), ((i + 1) shr 8).toByte()) + part.toByteArray() }
            }

            fun send(gatt: BluetoothGatt) {
                val n = chunks().size
                gattRef = gatt
                write(gatt, CH02, byteArrayOf(0, 0, 0, 0, n.toByte(), (n shr 8).toByte()))
                main.postDelayed({ touch() }, 9_000) // first reply can take a few seconds
            }

            override fun onCharacteristicChanged(gatt: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                Log.i(TAG, "  ← ${c.uuid.toString().substring(4, 8)} ${hex(value)}")
                touch()
                when (c.uuid) {
                    CH02 -> if (value.size >= 4 && value[0] == 0.toByte() && value[1] == 0.toByte() && value[2] == 1.toByte() && value[3] == 1.toByte()) {
                        chunks().forEach { write(gatt, CH02, it) } // watch is ready for our chunks
                    }
                    CH03 -> {
                        // Bulk data: frames, each header + chunks; chunk 1 = idx, total frames, this frame, data.
                        if (value.size == 6 && value[0] == 0.toByte() && value[1] == 0.toByte() && value[2] == 0.toByte() && value[3] == 0.toByte()) {
                            val n = (value[4].toInt() and 0xFF) or ((value[5].toInt() and 0xFF) shl 8)
                            bulkBox = arrayOfNulls(n)
                            write(gatt, CH03, READY)
                        } else bulkBox?.let { box ->
                            val idx = (value[0].toInt() and 0xFF) or ((value[1].toInt() and 0xFF) shl 8)
                            if (idx == 1 && value.size >= 6) {
                                bulkTotal = (value[2].toInt() and 0xFF) or ((value[3].toInt() and 0xFF) shl 8)
                                bulkCur = (value[4].toInt() and 0xFF) or ((value[5].toInt() and 0xFF) shl 8)
                                box[0] = value.copyOfRange(6, value.size)
                            } else if (idx in 1..box.size) box[idx - 1] = value.copyOfRange(2, value.size)
                            if (box.all { it != null }) {
                                write(gatt, CH03, DONE)
                                bulk += box.fold(ByteArray(0)) { acc, b -> acc + b!! }
                                bulkBox = null
                                Log.i(TAG, "BULK frame $bulkCur/$bulkTotal (total so far ${bulk.size} B)")
                                if (bulkCur >= bulkTotal) {
                                    Log.i(TAG, "BULK DONE ${bulk.size} B")
                                    bulk.toList().chunked(200).forEachIndexed { i, part -> Log.i(TAG, "BULK[$i] ${hex(part.toByteArray())}") }
                                }
                            }
                        }
                    }
                    CH01 -> {
                        if (value.size == 6 && value[0] == 0.toByte() && value[1] == 0.toByte() && value[2] == 0.toByte() && value[3] == 0.toByte()) {
                            val n = (value[4].toInt() and 0xFF) or ((value[5].toInt() and 0xFF) shl 8)
                            inbox = arrayOfNulls(n)
                            write(gatt, CH01, READY)
                        } else inbox?.let { box ->
                            val idx = (value[0].toInt() and 0xFF) or ((value[1].toInt() and 0xFF) shl 8)
                            if (idx in 1..box.size) box[idx - 1] = value.copyOfRange(2, value.size)
                            if (box.all { it != null }) {
                                write(gatt, CH01, DONE)
                                val msg = box.fold(ByteArray(0)) { acc, b -> acc + b!! }
                                Log.i(TAG, "REPLY SEWear (${msg.size} B) ${hex(msg)}")
                                Log.i(TAG, ProtoDump.dump(msg))
                                inbox = null
                            }
                        }
                    }
                }
            }

            @Deprecated("API < 33")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, c: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION") onCharacteristicChanged(gatt, c, c.value ?: ByteArray(0))
            }
        }, BluetoothDevice.TRANSPORT_LE)
    }
}

/** Schema-less protobuf wire-format dumper (field numbers + values), for decoding replies. */
object ProtoDump {
    fun dump(b: ByteArray, indent: String = ""): String = buildString {
        var i = 0
        fun varint(): Long { var r = 0L; var s = 0; while (i < b.size) { val x = b[i++].toInt() and 0xFF; r = r or ((x and 0x7F).toLong() shl s); if (x < 0x80) break; s += 7 }; return r }
        try {
            while (i < b.size) {
                val key = varint(); val field = (key shr 3).toInt(); val type = (key and 7).toInt()
                when (type) {
                    0 -> appendLine("$indent$field: ${varint()}")
                    1 -> { appendLine("$indent$field: fixed64"); i += 8 }
                    5 -> { appendLine("$indent$field: fixed32"); i += 4 }
                    2 -> {
                        val len = varint().toInt(); val sub = b.copyOfRange(i, (i + len).coerceAtMost(b.size)); i += len
                        val nested = runCatching { dump(sub, "$indent  ") }.getOrNull()
                        val printable = sub.isNotEmpty() && sub.all { it in 32..126 }
                        if (printable) appendLine("$indent$field: \"${String(sub)}\"")
                        else if (nested != null && nested.isNotBlank() && !nested.contains("?")) { appendLine("$indent$field {"); append(nested); appendLine("$indent}") }
                        else appendLine("$indent$field: bytes ${sub.joinToString("") { "%02x".format(it) }}")
                    }
                    else -> { appendLine("$indent? wire type $type"); return@buildString }
                }
            }
        } catch (e: Exception) { appendLine("$indent? ${e.message}") }
    }
}
