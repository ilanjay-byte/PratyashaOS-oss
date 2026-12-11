package com.agentos.core.health.noise

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Hex strings are real replies captured from the watch (Pulse Go Buzz, fw 1.2.2) on 2026-11-05. */
class NoiseProtocolTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private val dailyOct29 = "08714ab20122af010a110a0d08e90f100a181d2000280030001000103c1a30" + "00".repeat(48) +
        "203c2a30" + "00".repeat(48) + "303c3a30" + "00".repeat(48)

    @Test
    fun `command builders match the bytes the watch accepted`() {
        assertEquals("0821", NoiseCommands.battery().hex())
        assertEquals("0820", NoiseCommands.deviceInfo().hex())
        assertEquals("0870", NoiseCommands.historyIndex().hex())
        // IST is sent as 44 (7.5-minute units) — 22 left the watch 2 h 45 min behind.
        assertEquals("08302a0a0a0808feb5b1d706102c", NoiseCommands.setTime(1793874686, 330).hex())
        assertEquals("08714a130a110a0d08e90f100a181d2000280030001002",
            NoiseCommands.dataFor(LocalDate.of(2025, 10, 29), NoiseDataType.CONTINUOUS_HEART_RATE).hex())
    }

    @Test
    fun `battery, device info and set-time replies`() {
        assertEquals(45, NoiseParse.battery(hex("082122061204082d1002")))
        val info = NoiseParse.deviceInfo(hex("082022300a2e0a05312e322e32120533303030331a1164363a32623a31363a32333a38303a6661220531303030352a04082d1002"))!!
        assertEquals("1.2.2", info.firmware)
        assertEquals("d6:2b:16:23:80:fa", info.mac)
        assertEquals(45, info.batteryPercent)
        assertEquals(48, NoiseParse.id(hex("0830a00600")))
        assertEquals(0, NoiseParse.errorCode(hex("0830a00600")))
    }

    @Test
    fun `heart-rate monitor config round-trips the watch's own bytes`() {
        val off = NoiseParse.heartRateMonitor(hex("08d6017a0b1a09080110051800208201"))!!
        assertEquals(false, off.autoMeasure); assertEquals(5, off.frequencyMinutes); assertEquals(130, off.highAlertBpm)
        assertEquals("08d7017a071a051005208201", NoiseCommands.setHeartRateMonitor(off.copy(autoMeasure = true)).hex())
        assertTrue(NoiseParse.heartRateMonitor(hex("08d6017a0b1a09080010051800208201"))!!.autoMeasure)
        assertEquals(0, NoiseParse.errorCode(hex("08d701a00600")))
    }

    @Test
    fun `daily reply decodes 24 hourly slots`() {
        val d = NoiseParse.daily(hex(dailyOct29))!!
        assertEquals(LocalDate.of(2025, 10, 29), d.date)
        assertEquals(60, d.intervalMinutes)
        assertEquals(24, d.steps.size)
        assertEquals(24, d.calories.size)
        assertTrue(d.steps.all { it == 0 })
    }

    @Test
    fun `nonzero values are big-endian u16 and HR is one byte per sample`() {
        val typeId = NoiseCommands.typeId(LocalDate.of(2026, 11, 5), 0)
        val steps = ByteArray(48).also { it[18] = 0x01; it[19] = 0x2C } // hour 9 = 300
        val daily = Proto.bytes(1, typeId) + Proto.int(2, 60) + Proto.bytes(3, steps)
        val reply = Proto.int(1, 113) + Proto.bytes(9, Proto.bytes(4, daily))
        assertEquals(300, NoiseParse.daily(reply)!!.steps[9])

        val hr = Proto.bytes(1, NoiseCommands.typeId(LocalDate.of(2026, 11, 5), 2)) + Proto.int(2, 5) +
            Proto.bytes(3, byteArrayOf(0, 72, 0xB4.toByte())) + Proto.int(4, 180) + Proto.int(5, 72) + Proto.int(6, 64)
        val h = NoiseParse.heartRate(Proto.int(1, 113) + Proto.bytes(9, Proto.bytes(6, hr)))!!
        assertEquals(listOf(0, 72, 180), h.samples)
        assertEquals(64, h.resting); assertEquals(72, h.min); assertEquals(180, h.max)
    }

    @Test
    fun `sleep parsing rejects empty records`() {
        val s = Proto.bytes(1, NoiseCommands.typeId(LocalDate.of(2026, 11, 5), 1)) + Proto.int(2, 1793817000) + Proto.int(3, 1793842200) +
            Proto.int(4, 420) + Proto.int(5, 80) + Proto.int(8, 200) + Proto.int(10, 120)
        val sleep = NoiseParse.sleep(Proto.int(1, 113) + Proto.bytes(9, Proto.bytes(5, s)))!!
        assertEquals(420, sleep.durationMinutes); assertEquals(120, sleep.deepMinutes)
        assertNull(NoiseParse.sleep(Proto.int(1, 113) + Proto.bytes(9, Proto.bytes(5, Proto.int(2, 0)))))
    }

    @Test
    fun `index lists dates and types`() {
        val e1 = NoiseCommands.typeId(LocalDate.of(2026, 11, 5), 0)
        val e2 = NoiseCommands.typeId(LocalDate.of(2025, 9, 28), 7)
        val reply = Proto.int(1, 112) + Proto.bytes(9, Proto.bytes(2, Proto.bytes(1, e1) + Proto.bytes(1, e2)))
        assertEquals(listOf(NoiseIndexEntry(LocalDate.of(2026, 11, 5), 0), NoiseIndexEntry(LocalDate.of(2025, 9, 28), 7)), NoiseParse.index(reply))
        val sleepEntry = NoiseIndexEntry(LocalDate.of(2026, 11, 5), 1, 6, 42, 10)
        val req = NoiseParse.wear(NoiseCommands.dataFor(sleepEntry)).message(9)!!.message(1)!!.message(1)!!
        assertEquals(listOf(6, 42, 10), listOf(req.int(4), req.int(5), req.int(6)))
    }

    @Test
    fun `framing round-trips through the reassembler in any order`() {
        val msg = ByteArray(600) { it.toByte() }
        val chunks = NoiseFraming.chunks(msg, 247)
        assertEquals(3, chunks.size)
        assertEquals("000000000300", NoiseFraming.header(3).hex())
        val r = NoiseFraming.Reassembler()
        assertNull(r.onPacket(NoiseFraming.header(chunks.size)))
        assertNull(r.onPacket(chunks[2])); assertNull(r.onPacket(chunks[0]))
        assertContentEquals(msg, r.onPacket(chunks[1]))
        assertTrue(NoiseFraming.isReady(NoiseFraming.READY) && !NoiseFraming.isDone(NoiseFraming.READY))
        assertTrue(NoiseFraming.isDone(NoiseFraming.DONE))
    }
}
