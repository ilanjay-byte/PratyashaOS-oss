package com.agentos.core.health

/**
 * Goal 2 — the Bluetooth SIG "Heart Rate Measurement" characteristic (0x2A37, Heart Rate
 * Service 0x180D), an open standard every chest strap and most bands/watches in "HR broadcast"
 * mode implement. No vendor SDK, no companion app. Parsed here, in pure Kotlin, so the byte
 * layout is unit-tested without Bluetooth hardware.
 *
 * Flags byte: bit0 = HR is uint16 (else uint8); bits1–2 = sensor-contact status (bit2 set means
 * the feature is supported, bit1 then says whether skin contact is detected); bit3 = Energy
 * Expended (uint16, kJ) present; bit4 = one or more RR intervals (uint16, 1/1024 s) present.
 */
data class HeartRateMeasurement(
    val bpm: Int,
    /** null when the sensor doesn't support contact detection. */
    val skinContact: Boolean?,
    val energyExpendedKj: Int?,
    /** Beat-to-beat intervals in milliseconds (for HRV), possibly empty. */
    val rrIntervalsMs: List<Int>,
) {
    companion object {
        const val SERVICE_UUID_16: Int = 0x180D
        const val MEASUREMENT_UUID_16: Int = 0x2A37

        /** Returns null for a malformed/truncated payload rather than throwing. */
        fun parse(bytes: ByteArray): HeartRateMeasurement? {
            if (bytes.isEmpty()) return null
            val flags = bytes[0].toInt() and 0xFF
            var i = 1
            fun u8(): Int? = if (i < bytes.size) (bytes[i++].toInt() and 0xFF) else null
            fun u16(): Int? {
                if (i + 1 >= bytes.size) return null
                val v = (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
                i += 2
                return v
            }
            val bpm = (if (flags and 0x01 != 0) u16() else u8()) ?: return null
            val contact = if (flags and 0x04 != 0) (flags and 0x02 != 0) else null
            val energy = if (flags and 0x08 != 0) (u16() ?: return null) else null
            val rr = mutableListOf<Int>()
            if (flags and 0x10 != 0) {
                while (i + 1 < bytes.size) {
                    val raw = u16() ?: break
                    rr += (raw * 1000L / 1024L).toInt()
                }
            }
            return HeartRateMeasurement(bpm, contact, energy, rr)
        }
    }
}

/** Running aggregate over a session's heart-rate stream, for the stored workout summary. */
class HeartRateAggregate {
    private var count = 0
    private var sum = 0L
    var max: Int = 0
        private set
    private val rr = mutableListOf<Int>()

    fun add(m: HeartRateMeasurement) {
        // Skip zero readings and readings a strap flags as "no skin contact".
        if (m.bpm <= 0 || m.skinContact == false) return
        count++
        sum += m.bpm
        if (m.bpm > max) max = m.bpm
        if (rr.size < 20_000) rr += m.rrIntervalsMs
    }

    val average: Int? get() = if (count == 0) null else (sum / count).toInt()
    val samples: Int get() = count

    /** RMSSD over the collected RR intervals, a standard short-term HRV measure; null if too few. */
    fun rmssdMs(): Double? {
        if (rr.size < 30) return null
        val diffs = rr.zipWithNext { a, b -> (b - a).toDouble() }
        return kotlin.math.sqrt(diffs.sumOf { it * it } / diffs.size)
    }
}
