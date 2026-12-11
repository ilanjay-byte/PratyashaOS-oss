package com.agentos.app.health

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import com.agentos.core.health.noise.NoiseFraming
import com.agentos.core.health.noise.NoiseParse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

private const val TAG = "NoiseWatchClient"

/**
 * GATT transport for the Noise Pulse Go Buzz's protobuf protocol (framing and messages live in
 * core: com.agentos.core.health.noise). One [session] = one connection: MTU 247, subscribe to the
 * protocol service's notify characteristics, then strictly one request/reply at a time — the
 * watch's own SDK does the same (one in-flight command, 12 s timeout).
 *
 * Plain android.bluetooth, no vendor SDK. Callers check BLUETOOTH_CONNECT first (executeGuarded),
 * hence the MissingPermission suppressions. Never sends bind/account commands.
 */
@SuppressLint("MissingPermission")
class NoiseWatchClient(private val appContext: Context) {
    class NoiseWatchException(message: String) : Exception(message)

    private val adapter get() = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    fun isBluetoothOn(): Boolean = adapter?.isEnabled == true

    /** True when [address] exposes the Noise protocol service — tells the watch apart from a real
     *  0x180D heart-rate strap (the watch advertises 0x180D but doesn't implement it). */
    suspend fun isNoiseWatch(address: String): Boolean =
        runCatching { session(address, connectTimeoutMs = 15_000) { true } }.getOrDefault(false)

    suspend fun <T> session(address: String, connectTimeoutMs: Long = 20_000, block: suspend Session.() -> T): T {
        val device = adapter?.getRemoteDevice(address) ?: throw NoiseWatchException("Bluetooth unavailable")
        val s = Session()
        val gatt = device.connectGatt(appContext, false, s.callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw NoiseWatchException("connectGatt failed")
        s.gatt = gatt
        try {
            withTimeoutOrNull(connectTimeoutMs) { s.ready.await() } ?: throw NoiseWatchException("watch didn't connect (out of range or connected elsewhere?)")
            return s.block()
        } finally {
            runCatching { gatt.disconnect() }
            delay(150)
            runCatching { gatt.close() }
        }
    }

    inner class Session {
        internal lateinit var gatt: BluetoothGatt
        internal val ready = CompletableDeferred<Unit>()
        var mtu = 23; private set

        private val inbox = Channel<Pair<UUID, ByteArray>>(Channel.UNLIMITED)
        private val writeLock = Mutex()
        @Volatile private var writeDone: CompletableDeferred<Int>? = null
        @Volatile private var descriptorDone: CompletableDeferred<Int>? = null
        private val pendingSubs = ArrayDeque<BluetoothGattCharacteristic>()

        /** Sends one SEWear message and returns the watch's reply with SEWear.id == [replyId]. */
        suspend fun request(message: ByteArray, replyId: Int, timeoutMs: Long = 12_000): ByteArray = withTimeout(timeoutMs) {
            val chunks = NoiseFraming.chunks(message, mtu)
            val reassembler = NoiseFraming.Reassembler()
            var bulk: Array<ByteArray?>? = null
            write(CH02, NoiseFraming.header(chunks.size))
            var sent = false
            while (true) {
                val (uuid, p) = inbox.receive()
                when (uuid) {
                    CH02 -> if (!sent && NoiseFraming.isReady(p)) { chunks.forEach { write(CH02, it) }; sent = true }
                    CH01 -> {
                        if (NoiseFraming.isHeader(p)) { reassembler.onPacket(p); write(CH01, NoiseFraming.READY); continue }
                        val msg = reassembler.onPacket(p) ?: continue
                        write(CH01, NoiseFraming.DONE)
                        val id = runCatching { NoiseParse.id(msg) }.getOrNull()
                        if (id == replyId) return@withTimeout msg
                        Log.d(TAG, "ignoring unsolicited SEWear id=$id (${msg.size} B)")
                    }
                    CH03 -> {
                        // Bulk sport-record stream; not requested, but ack it so the watch doesn't stall.
                        if (NoiseFraming.isHeader(p)) { bulk = arrayOfNulls(NoiseFraming.headerCount(p).coerceAtLeast(1)); write(CH03, NoiseFraming.READY) }
                        else bulk?.let { box ->
                            val idx = if (p.size >= 2) (p[0].toInt() and 0xFF) or ((p[1].toInt() and 0xFF) shl 8) else 0
                            if (idx in 1..box.size) box[idx - 1] = p
                            if (box.all { it != null }) { bulk = null; write(CH03, NoiseFraming.DONE) }
                        }
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }

        private suspend fun write(uuid: UUID, data: ByteArray) = writeLock.withLock {
            val c = gatt.getService(SERVICE)?.getCharacteristic(uuid) ?: throw NoiseWatchException("missing characteristic $uuid")
            val done = CompletableDeferred<Int>().also { writeDone = it }
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(c, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run { c.value = data; c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE; gatt.writeCharacteristic(c) }
            }
            if (!started) throw NoiseWatchException("write rejected")
            // No-response writes still get onCharacteristicWrite on Android; don't hang if one doesn't.
            withTimeoutOrNull(1_500) { done.await() }
        }

        private fun subscribeNext(g: BluetoothGatt) {
            val c = pendingSubs.removeFirstOrNull() ?: run { ready.complete(Unit); return }
            g.setCharacteristicNotification(c, true)
            val d = c.getDescriptor(CCCD) ?: return subscribeNext(g)
            descriptorDone = CompletableDeferred()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                run { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }
            }
        }

        internal val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                Log.i(TAG, "state=$newState status=$status")
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> if (!g.requestMtu(247)) g.discoverServices()
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        ready.completeExceptionally(NoiseWatchException("disconnected (status $status)"))
                        inbox.close(NoiseWatchException("watch disconnected"))
                    }
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
                g.discoverServices()
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val svc = g.getService(SERVICE) ?: run {
                    ready.completeExceptionally(NoiseWatchException("not a Noise watch (no protocol service)")); return
                }
                pendingSubs.clear()
                pendingSubs.addAll(svc.characteristics.filter { it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 })
                subscribeNext(g)
            }

            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
                descriptorDone?.complete(status)
                subscribeNext(g)
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                writeDone?.complete(status)
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                inbox.trySend(c.uuid to value.copyOf())
            }

            @Deprecated("API < 33 delivery path")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                val v = c.value ?: return
                inbox.trySend(c.uuid to v.copyOf())
            }
        }
    }

    companion object {
        val SERVICE: UUID = UUID.fromString("16186f00-0000-1000-8000-00807f9b34fb")
        val CH01: UUID = UUID.fromString("16186f01-0000-1000-8000-00807f9b34fb")
        val CH02: UUID = UUID.fromString("16186f02-0000-1000-8000-00807f9b34fb")
        val CH03: UUID = UUID.fromString("16186f03-0000-1000-8000-00807f9b34fb")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
