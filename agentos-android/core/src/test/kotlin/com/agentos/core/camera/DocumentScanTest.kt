package com.agentos.core.camera

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentScanTest {
    private val w = 480
    private val h = 640

    /** A dim desk with a white page covering [x0,x1)×[y0,y1); text lines drawn when [text]. */
    private fun page(text: Boolean, x0: Int = 60, x1: Int = 420, y0: Int = 80, y1: Int = 560, bg: Int = 70, paper: Int = 215): ByteArray {
        val rnd = Random(7)
        val img = ByteArray(w * h) { bg.toByte() }
        for (y in y0 until y1) for (x in x0 until x1) img[y * w + x] = paper.toByte()
        if (text) {
            var y = y0 + 20
            while (y < y1 - 20) {
                // A line of "words": 3-px tall strokes in runs, gaps between words.
                var x = x0 + 20
                while (x < x1 - 30) {
                    val word = 12 + rnd.nextInt(30)
                    for (yy in y until y + 6) for (xx in x until minOf(x + word, x1 - 20)) if ((xx + yy) % 3 != 0) img[yy * w + xx] = 30
                    x += word + 8
                }
                y += 16
            }
        }
        return img
    }

    @Test
    fun `a page of text is a document, a blank page or a dark busy scene is not`() {
        val doc = DocumentDetector.analyze(page(text = true), w, h)
        assertTrue(doc.looksLikeDocument, "$doc")
        val blank = DocumentDetector.analyze(page(text = false), w, h)
        assertFalse(blank.looksLikeDocument, "$blank")
        val rnd = Random(3)
        val busy = ByteArray(w * h) { (rnd.nextInt(90)).toByte() }
        assertFalse(DocumentDetector.analyze(busy, w, h).looksLikeDocument)
        // A small card far away isn't worth a scan offer.
        assertFalse(DocumentDetector.analyze(page(text = true, x0 = 200, x1 = 280, y0 = 280, y1 = 360), w, h).looksLikeDocument)
    }

    @Test
    fun `assist offers Scan only in photo mode on a rear lens`() {
        val stats = FrameStats(120.0, 120.0, 120.0, 10, 240, 0.0, 0.0, 10.0, document = true)
        val photo = CameraSnapshot(CameraMode.PHOTO, Lens.MAIN, stats, FocusStatus.FOCUSED)
        assertEquals(AssistAction.SCAN_DOCUMENT, CameraAssist.evaluate(photo).first { it.id == TipId.DOCUMENT }.action)
        assertTrue(CameraAssist.evaluate(photo.copy(mode = CameraMode.VIDEO)).none { it.id == TipId.DOCUMENT })
        assertTrue(CameraAssist.evaluate(photo.copy(lens = Lens.FRONT)).none { it.id == TipId.DOCUMENT })
    }

    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDate.of(2026, 11, 5).atTime(17, 0).atZone(zone).toInstant().toEpochMilli()
    private fun clock(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).let { it.toLocalDate() to it.toLocalTime() }

    @Test
    fun `prescriptions go to the medicine flow`() {
        val rx = "Dr. Anand Kumar MBBS\nRx\nTab Metformin 500 mg 1-0-1 after food\nTab Atorvastatin 10 mg 0-0-1"
        assertEquals(DocumentKind.PRESCRIPTION, DocumentReader.read(rx, now, zone).kind)
    }

    @Test
    fun `dated notices become calendar suggestions with a title`() {
        val slip = "SMILE DENTAL CARE\nAppointment Confirmation\nDate: 12/11/2026\nTime: 10:30 AM\nDr. Priya"
        val r = DocumentReader.read(slip, now, zone)
        assertEquals(DocumentKind.EVENT, r.kind)
        val e = assertNotNull(r.event)
        assertEquals("Smile dental care", e.title)
        assertEquals(LocalDate.of(2026, 11, 12) to LocalTime.of(10, 30), clock(e.startMillis))
        assertTrue(e.hasTime)
        assertEquals("Add \"Smile dental care\" on Thu 12 Nov, 10:30 AM to your calendar?", DocumentReader.describeEvent(e, zone))

        val invite = "You're invited!\nDiwali get-together\nSaturday, 14th November · 7 pm"
        val ie = assertNotNull(DocumentReader.read(invite, now, zone).event)
        assertEquals("You're invited!", ie.title)
        assertEquals(LocalDate.of(2026, 11, 14) to LocalTime.of(19, 0), clock(ie.startMillis))
        // Month-first, no time → 9 AM, flagged.
        val noTime = assertNotNull(DocumentReader.read("Parent-teacher meeting\nDecember 3, 2026", now, zone).event)
        assertFalse(noTime.hasTime)
        assertEquals(LocalTime.of(9, 0), clock(noTime.startMillis).second)
    }

    @Test
    fun `past dates and plain text stay plain text`() {
        assertEquals(DocumentKind.TEXT, DocumentReader.read("Invoice\nDated 01/10/2026\nTotal 450", now, zone).kind)
        assertEquals(DocumentKind.TEXT, DocumentReader.read("The quick brown fox\njumps over the lazy dog", now, zone).kind)
        // Same day, time already gone.
        assertEquals(DocumentKind.TEXT, DocumentReader.read("Meeting\n05/11/2026 9:00 AM", now, zone).kind)
        assertNull(DocumentReader.findDate("Room 12 / Floor 3", LocalDate.of(2026, 11, 5)))
    }
}
