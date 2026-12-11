package com.agentos.core.health.noise

import java.time.LocalDate

/**
 * Noise Pulse Go Buzz ("lark") — the zh/"Apricot" watch protocol, decoded 2026-11-05 from the SDK
 * bundled in NoiseFit 5.4.8 (com.zhapp.ble) and verified against the real watch. AgentOS talks to
 * the watch directly; NoiseFit is not used at runtime.
 *
 * GATT: service 16186f00-0000-1000-8000-00807f9b34fb. App → watch on …6f02, watch → app on …6f01
 * (bulk sport data on …6f03). Every message is framed as
 *   header  00 00 00 00 <N lo> <N hi>        N chunks follow
 *   chunk   <idx lo> <idx hi> <payload>       idx 1…N, payload ≤ MTU − 5
 * acknowledged with READY (00 00 01 01 00 00) after a header and DONE (00 00 01 00 00 00) after
 * the last chunk; the payload is protobuf SEWear{ id(1): command, <one sub-message> }.
 * Pure Kotlin, JVM-tested.
 */
object NoiseFraming {
    val READY = byteArrayOf(0, 0, 1, 1, 0, 0)
    val DONE = byteArrayOf(0, 0, 1, 0, 0, 0)

    /** Usable payload per chunk at a negotiated ATT [mtu] (3 bytes ATT header + 2 bytes index). */
    fun chunkPayload(mtu: Int): Int = (mtu - 5).coerceAtLeast(18)

    fun chunks(message: ByteArray, mtu: Int): List<ByteArray> {
        val size = chunkPayload(mtu)
        val parts = if (message.isEmpty()) listOf(ByteArray(0)) else message.toList().chunked(size).map { it.toByteArray() }
        return parts.mapIndexed { i, part -> byteArrayOf((i + 1).toByte(), ((i + 1) shr 8).toByte()) + part }
    }

    fun header(chunkCount: Int): ByteArray = byteArrayOf(0, 0, 0, 0, chunkCount.toByte(), (chunkCount shr 8).toByte())

    fun isHeader(p: ByteArray) = p.size == 6 && p[0] == 0.toByte() && p[1] == 0.toByte() && p[2] == 0.toByte() && p[3] == 0.toByte()
    fun isReady(p: ByteArray) = p.size >= 4 && p[0] == 0.toByte() && p[1] == 0.toByte() && p[2] == 1.toByte() && p[3] == 1.toByte()
    fun isDone(p: ByteArray) = p.size >= 4 && p[0] == 0.toByte() && p[1] == 0.toByte() && p[2] == 1.toByte() && p[3] == 0.toByte()
    fun headerCount(p: ByteArray) = (p[4].toInt() and 0xFF) or ((p[5].toInt() and 0xFF) shl 8)

    /** Reassembles one incoming message from header + indexed chunks (any order). */
    class Reassembler {
        private var parts: Array<ByteArray?>? = null
        val expecting get() = parts != null

        /** Feed a packet; returns the full message once every chunk has arrived, else null. */
        fun onPacket(p: ByteArray): ByteArray? {
            if (isHeader(p)) { parts = arrayOfNulls(headerCount(p).coerceAtLeast(1)); return null }
            val box = parts ?: return null
            if (p.size < 2) return null
            val idx = (p[0].toInt() and 0xFF) or ((p[1].toInt() and 0xFF) shl 8)
            if (idx !in 1..box.size) return null
            box[idx - 1] = p.copyOfRange(2, p.size)
            if (box.any { it == null }) return null
            parts = null
            return box.fold(ByteArray(0)) { acc, b -> acc + b!! }
        }
    }
}

/** Minimal protobuf wire-format encode/decode — just what the SEWear messages need. */
object Proto {
    fun varint(value: Long): ByteArray {
        var n = value
        val out = ArrayList<Byte>()
        while (true) {
            val b = (n and 0x7F).toInt()
            n = n ushr 7
            if (n == 0L) { out += b.toByte(); break }
            out += (b or 0x80).toByte()
        }
        return out.toByteArray()
    }

    fun int(field: Int, value: Long) = varint((field shl 3).toLong()) + varint(value)
    fun bytes(field: Int, payload: ByteArray) = varint(((field shl 3) or 2).toLong()) + varint(payload.size.toLong()) + payload

    /** Decoded message: field number → values (Long for varints, ByteArray for length-delimited). */
    class Message(val fields: Map<Int, List<Any>>) {
        fun long(f: Int): Long? = fields[f]?.firstOrNull { it is Long } as Long?
        fun int(f: Int): Int? = long(f)?.toInt()
        fun bytes(f: Int): ByteArray? = fields[f]?.firstOrNull { it is ByteArray } as ByteArray?
        fun message(f: Int): Message? = bytes(f)?.let { decode(it) }
        fun messages(f: Int): List<Message> = fields[f].orEmpty().filterIsInstance<ByteArray>().mapNotNull { runCatching { decode(it) }.getOrNull() }
        fun string(f: Int): String? = bytes(f)?.let { String(it, Charsets.UTF_8) }
    }

    fun decode(b: ByteArray): Message {
        val out = linkedMapOf<Int, MutableList<Any>>()
        var i = 0
        fun readVarint(): Long {
            var r = 0L; var shift = 0
            while (true) {
                require(i < b.size) { "truncated varint" }
                val x = b[i++].toInt() and 0xFF
                r = r or ((x and 0x7F).toLong() shl shift)
                if (x < 0x80) return r
                shift += 7
                require(shift < 64) { "varint too long" }
            }
        }
        while (i < b.size) {
            val key = readVarint()
            val field = (key ushr 3).toInt(); val type = (key and 7).toInt()
            require(field > 0) { "bad field 0" }
            val value: Any = when (type) {
                0 -> readVarint()
                2 -> { val len = readVarint().toInt(); require(len >= 0 && i + len <= b.size) { "bad length" }; b.copyOfRange(i, i + len).also { i += len } }
                1 -> { i += 8; Unit }
                5 -> { i += 4; Unit }
                else -> throw IllegalArgumentException("wire type $type")
            }
            if (value != Unit) out.getOrPut(field) { mutableListOf() } += value
        }
        return Message(out)
    }
}

/** Fitness data types (SEFitnessFunctionType) the connector reads. */
object NoiseDataType {
    const val DAILY = 0
    const val SLEEP = 1
    const val CONTINUOUS_HEART_RATE = 2
    const val OFFLINE_HEART_RATE = 3
    const val CONTINUOUS_SPO2 = 4
    const val OFFLINE_SPO2 = 5
    const val OFFLINE_STRESS = 7
}

/** SEWear command builders (all read-only except [setTime]). */
object NoiseCommands {
    const val SET_TIME = 48
    const val DEVICE_INFO = 32
    const val BATTERY = 33
    const val HISTORY_INDEX = 112
    const val DATA_BY_ID = 113
    const val GET_HEART_RATE_MONITOR = 214
    const val SET_HEART_RATE_MONITOR = 215

    private const val SYSTEM_TIME = 5
    private const val FITNESS = 9
    private const val SETTING_MENU = 15
    private const val HEART_RATE_MONITOR = 3

    fun battery() = Proto.int(1, BATTERY.toLong())
    fun deviceInfo() = Proto.int(1, DEVICE_INFO.toLong())
    fun historyIndex() = Proto.int(1, HISTORY_INDEX.toLong())

    /**
     * Sets the watch clock: Unix seconds + time-zone offset in 7.5-minute units (IST +05:30 = 44).
     * NoiseFit's SDK computes quarter-hours (22 for IST), but this watch (fw 1.2.2) applies the
     * field as half that: 22 put it at UTC+2:45, 44 shows the right time (verified 2026-11-05 on
     * the watch face and from where its 5-minute heart-rate samples land).
     */
    fun setTime(epochSeconds: Long, utcOffsetMinutes: Int): ByteArray {
        val units = utcOffsetMinutes * 2 / 15
        val timeSet = Proto.int(1, epochSeconds) + Proto.int(2, units.toLong())
        return Proto.int(1, SET_TIME.toLong()) + Proto.bytes(SYSTEM_TIME, Proto.bytes(1, timeSet))
    }

    fun getHeartRateMonitor() = Proto.int(1, GET_HEART_RATE_MONITOR.toLong())

    /** Writes the watch's heart-rate-monitor setting (SESettingMenu.heartRateMonitor). Proto3:
     *  zero/false fields are omitted, as the watch's own SDK does. */
    fun setHeartRateMonitor(c: NoiseHeartRateMonitorConfig): ByteArray {
        fun opt(field: Int, v: Int) = if (v != 0) Proto.int(field, v.toLong()) else ByteArray(0)
        val hrm = opt(1, if (c.autoMeasure) 0 else 1) + opt(2, c.frequencyMinutes) + opt(3, if (c.highAlert) 1 else 0) +
            opt(4, c.highAlertBpm) + opt(5, if (c.sportAlert) 1 else 0) + opt(6, c.sportAlertBpm) +
            opt(7, if (c.allDay) 0 else 1) + opt(8, c.lowAlertBpm)
        return Proto.int(1, SET_HEART_RATE_MONITOR.toLong()) + Proto.bytes(SETTING_MENU, Proto.bytes(HEART_RATE_MONITOR, hrm))
    }

    fun typeId(date: LocalDate, type: Int, hour: Int = 0, minute: Int = 0, second: Int = 0): ByteArray {
        val time = Proto.int(1, date.year.toLong()) + Proto.int(2, date.monthValue.toLong()) + Proto.int(3, date.dayOfMonth.toLong()) +
            Proto.int(4, hour.toLong()) + Proto.int(5, minute.toLong()) + Proto.int(6, second.toLong())
        return Proto.bytes(1, time) + Proto.int(2, type.toLong())
    }

    /** One day's data of [type] (daily / sleep / heart rate …). */
    fun dataFor(date: LocalDate, type: Int): ByteArray =
        Proto.int(1, DATA_BY_ID.toLong()) + Proto.bytes(FITNESS, Proto.bytes(1, typeId(date, type)))

    /** The record an index entry names, echoing its exact timestamp back (sleep records carry one). */
    fun dataFor(entry: NoiseIndexEntry): ByteArray =
        Proto.int(1, DATA_BY_ID.toLong()) +
            Proto.bytes(FITNESS, Proto.bytes(1, typeId(entry.date, entry.type, entry.hour, entry.minute, entry.second)))
}

/** SEHeartRateMonitor: mode AUTO(0)/OFF(1), sampling interval, alerts; continuous mode ALL_DAY(0)/INTELLIGENT(1). */
data class NoiseHeartRateMonitorConfig(
    val autoMeasure: Boolean, val frequencyMinutes: Int, val highAlert: Boolean, val highAlertBpm: Int,
    val sportAlert: Boolean, val sportAlertBpm: Int, val allDay: Boolean, val lowAlertBpm: Int,
)

data class NoiseDeviceInfo(val firmware: String?, val deviceType: String?, val mac: String?, val productId: String?, val batteryPercent: Int?)
data class NoiseIndexEntry(val date: LocalDate, val type: Int, val hour: Int = 0, val minute: Int = 0, val second: Int = 0)
data class NoiseDaily(
    val date: LocalDate, val intervalMinutes: Int, val steps: List<Int>, val distance: List<Int>, val calories: List<Int>,
    /** The watch's own day total (todaySteps), when it sends one. */
    val totalSteps: Int? = null,
) {
    val stepsTotal: Int get() = maxOf(totalSteps ?: 0, steps.sum())
}
data class NoiseHeartRateDay(val date: LocalDate, val intervalMinutes: Int, val samples: List<Int>, val resting: Int?, val min: Int?, val max: Int?)
data class NoiseSleep(
    val startEpochSeconds: Long, val endEpochSeconds: Long, val durationMinutes: Int?, val score: Int?,
    val awakeMinutes: Int?, val lightMinutes: Int?, val deepMinutes: Int?, val remMinutes: Int?,
)

/** Reply parsers. Every reply is SEWear{1: id, …}; errorCode(100) = 0 means success. */
object NoiseParse {
    fun wear(reply: ByteArray) = Proto.decode(reply)
    fun id(reply: ByteArray) = wear(reply).int(1)
    fun errorCode(reply: ByteArray) = wear(reply).int(100)

    fun battery(reply: ByteArray): Int? {
        val device = wear(reply).message(4) ?: return null
        return device.message(2)?.int(1) ?: device.message(1)?.message(5)?.int(1)
    }

    fun deviceInfo(reply: ByteArray): NoiseDeviceInfo? {
        val info = wear(reply).message(4)?.message(1) ?: return null
        return NoiseDeviceInfo(info.string(1), info.string(2), info.string(3), info.string(4), info.message(5)?.int(1))
    }

    private fun date(typeId: Proto.Message): LocalDate? {
        val t = typeId.message(1) ?: return null
        return runCatching { LocalDate.of(t.int(1) ?: return null, t.int(2) ?: return null, t.int(3) ?: return null) }.getOrNull()
    }

    fun index(reply: ByteArray): List<NoiseIndexEntry> {
        val list = wear(reply).message(9)?.message(2) ?: return emptyList()
        return list.messages(1).mapNotNull { e ->
            val t = e.message(1)
            date(e)?.let { NoiseIndexEntry(it, e.int(2) ?: 0, t?.int(4) ?: 0, t?.int(5) ?: 0, t?.int(6) ?: 0) }
        }
    }

    /** Big-endian unsigned 16-bit values (the SDK's byteStringEveryTwoToList). */
    internal fun u16be(b: ByteArray?): List<Int> = b?.toList()?.chunked(2)?.filter { it.size == 2 }
        ?.map { ((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF) } ?: emptyList()

    fun heartRateMonitor(reply: ByteArray): NoiseHeartRateMonitorConfig? {
        val m = wear(reply).message(15)?.message(3) ?: return null
        return NoiseHeartRateMonitorConfig(
            autoMeasure = (m.int(1) ?: 0) == 0, frequencyMinutes = m.int(2) ?: 0, highAlert = (m.int(3) ?: 0) != 0,
            highAlertBpm = m.int(4) ?: 0, sportAlert = (m.int(5) ?: 0) != 0, sportAlertBpm = m.int(6) ?: 0,
            allDay = (m.int(7) ?: 0) == 0, lowAlertBpm = m.int(8) ?: 0,
        )
    }

    fun daily(reply: ByteArray): NoiseDaily? {
        val d = wear(reply).message(9)?.message(4) ?: return null
        val date = d.message(1)?.let(::date) ?: return null
        return NoiseDaily(date, d.int(2) ?: 60, u16be(d.bytes(3)), u16be(d.bytes(5)), u16be(d.bytes(7)), d.int(9))
    }

    fun heartRate(reply: ByteArray): NoiseHeartRateDay? {
        val h = wear(reply).message(9)?.message(6) ?: return null
        val date = h.message(1)?.let(::date) ?: return null
        val samples = h.bytes(3)?.map { it.toInt() and 0xFF } ?: emptyList()
        return NoiseHeartRateDay(date, h.int(2) ?: 5, samples, h.int(6)?.takeIf { it > 0 }, h.int(5)?.takeIf { it > 0 }, h.int(4)?.takeIf { it > 0 })
    }

    fun sleep(reply: ByteArray): NoiseSleep? {
        val s = wear(reply).message(9)?.message(5) ?: return null
        val start = s.long(2) ?: return null
        val end = s.long(3) ?: return null
        if (start <= 0 || end <= start) return null
        return NoiseSleep(start, end, s.int(4), s.int(5), s.int(6), s.int(8), s.int(10), s.int(12))
    }
}
