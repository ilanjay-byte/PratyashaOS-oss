package com.agentos.core.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CameraAssistTest {
    private fun stats(mean: Double, center: Double = mean, edge: Double = mean, p05: Int = 10, p95: Int = 240, high: Double = 0.0) =
        FrameStats(mean, center, edge, p05, p95, high, 0.0, 10.0)

    private fun snap(
        frame: FrameStats? = stats(120.0),
        mode: CameraMode = CameraMode.PHOTO,
        lens: Lens = Lens.MAIN,
        focus: FocusStatus = FocusStatus.FOCUSED,
        ev: Int = 0,
        flashOn: FlashSetting = FlashSetting.OFF,
        faces: List<FaceBox> = emptyList(),
        roll: Float? = 0f,
        speed: Float? = 0f,
        zoom: Float = 1f,
        focusDiopters: Float? = 2f,
        recording: Boolean = false,
        landscape: Boolean = false,
    ) = CameraSnapshot(mode, lens, frame, focus, focusDiopters, 10f, ev, -20, 20, 0.1f, zoom, true, flashOn, faces, roll, speed, recording, landscape)

    private fun ids(s: CameraSnapshot) = CameraAssist.evaluate(s).map { it.id }

    @Test
    fun `a good, level, focused frame gives no tips`() {
        assertEquals(emptyList(), ids(snap()))
    }

    @Test
    fun `focus failures pick the right advice by distance and mode`() {
        assertEquals(TipId.OUT_OF_FOCUS, ids(snap(focus = FocusStatus.UNFOCUSED)).first())
        val tooClose = CameraAssist.evaluate(snap(focus = FocusStatus.UNFOCUSED, focusDiopters = 10f)).first()
        assertEquals(TipId.TOO_CLOSE, tooClose.id)
        assertEquals(AssistAction.SWITCH_MACRO, tooClose.action)
        val macro = CameraAssist.evaluate(snap(mode = CameraMode.MACRO, focus = FocusStatus.UNFOCUSED, focusDiopters = 10f)).first()
        assertEquals(TipId.MACRO_DISTANCE, macro.id)
        assertTrue("10 cm" in macro.text)
        // Fixed-focus lenses never get focus tips.
        assertTrue(TipId.OUT_OF_FOCUS !in ids(snap(lens = Lens.FRONT, focus = FocusStatus.UNFOCUSED)))
    }

    @Test
    fun `dark scenes escalate from exposure to flash, bright scenes darken`() {
        val dark = stats(30.0, p95 = 90)
        val up = CameraAssist.evaluate(snap(frame = dark)).single()
        assertEquals(TipId.TOO_DARK, up.id)
        assertEquals(AssistAction.EXPOSURE_UP, up.action)
        assertEquals(10, up.actionAmount) // +1 EV at 0.1 EV/step
        assertEquals(TipId.DARK_USE_FLASH, ids(snap(frame = dark, ev = 20)).single())
        assertEquals(TipId.ULTRAWIDE_LOW_LIGHT, ids(snap(frame = dark, lens = Lens.ULTRAWIDE)).single())
        assertEquals(TipId.TOO_BRIGHT, ids(snap(frame = stats(200.0, high = 0.2))).single())
        assertEquals(TipId.FLASH_NOT_NEEDED, ids(snap(frame = stats(160.0), flashOn = FlashSetting.ON)).single())
    }

    @Test
    fun `backlit subject prefers fill flash for faces, metering otherwise`() {
        val backlit = stats(150.0, center = 60.0, edge = 210.0)
        assertEquals(AssistAction.METER_SUBJECT, CameraAssist.evaluate(snap(frame = backlit)).first().action)
        val face = listOf(FaceBox(0.4f, 0.4f, 0.6f, 0.6f))
        assertEquals(AssistAction.FLASH_ON, CameraAssist.evaluate(snap(frame = backlit, faces = face)).first().action)
    }

    @Test
    fun `steadiness, tilt, framing and video orientation`() {
        assertTrue(TipId.SHAKY in ids(snap(mode = CameraMode.MACRO, speed = 1f)))
        assertTrue(TipId.SHAKY !in ids(snap(speed = 1f))) // normal light, 1×: shake is tolerable
        assertTrue(TipId.PAN_SLOWER in ids(snap(mode = CameraMode.VIDEO, recording = true, speed = 2f, landscape = true)))
        assertTrue(TipId.TILTED in ids(snap(roll = 5f)))
        assertTrue(TipId.TILTED !in ids(snap(roll = 40f))) // deliberately angled, not a mistake
        val group = listOf(FaceBox(0.0f, 0.3f, 0.2f, 0.6f), FaceBox(0.4f, 0.3f, 0.6f, 0.6f), FaceBox(0.8f, 0.3f, 1.0f, 0.6f))
        assertTrue(TipId.FIT_GROUP in ids(snap(faces = group)))
        assertTrue(TipId.FACE_CUT_OFF in ids(snap(faces = group.take(1))))
        assertTrue(TipId.DIGITAL_ZOOM in ids(snap(zoom = 4f)))
        assertTrue(TipId.VIDEO_ROTATE in ids(snap(mode = CameraMode.VIDEO)))
        assertTrue(TipId.VIDEO_ROTATE !in ids(snap(mode = CameraMode.VIDEO, landscape = true)))
    }

    @Test
    fun `hazy lens only when focused, lit and flat`() {
        assertTrue(TipId.HAZY_LENS in ids(snap(frame = stats(120.0, p05 = 100, p95 = 130))))
        assertTrue(TipId.HAZY_LENS !in ids(snap(frame = stats(120.0, p05 = 100, p95 = 130), focus = FocusStatus.SCANNING)))
    }

    @Test
    fun `debouncer delays, caps, lingers and respects dismissal`() {
        val d = TipDebouncer(showAfterMs = 800, hideAfterMs = 1500, dismissCooldownMs = 30_000, maxVisible = 2)
        val a = AssistTip(TipId.OUT_OF_FOCUS, "a")
        val b = AssistTip(TipId.TOO_DARK, "b")
        val c = AssistTip(TipId.TILTED, "c")
        assertEquals(emptyList(), d.update(0, listOf(a, b, c)))
        assertEquals(listOf(a, b), d.update(900, listOf(a, b, c))) // priority order, capped at 2
        assertEquals(listOf(a, b), d.update(1500, listOf(b, c))) // a lingers briefly after clearing
        assertEquals(listOf(b, c), d.update(3000, listOf(b, c))) // a gone
        d.suppress(TipId.TOO_DARK, 3000)
        assertEquals(listOf(c), d.update(3100, listOf(b, c)))
        assertEquals(listOf(b, c), d.update(34_000, listOf(b, c)))
    }

    @Test
    fun `frame analyzer measures brightness, clipping, regions and sharpness`() {
        val w = 160
        val h = 120
        // Dark centre, bright border = backlit.
        val backlit = ByteArray(w * h) { i ->
            val x = i % w; val y = i / w
            (if (x in w / 3 until 2 * w / 3 && y in h / 3 until 2 * h / 3) 40 else 255).toByte()
        }
        val s = FrameAnalyzer.analyze(backlit, w, h, step = 4)
        assertTrue(s.edgeLuma > 200 && s.centerLuma < 60, "edge=${s.edgeLuma} center=${s.centerLuma}")
        assertTrue(s.clippedHighFraction > 0.5)

        val flat = ByteArray(w * h) { 128.toByte() }
        val checker = ByteArray(w * h) { i -> (if (((i % w) / 2 + (i / w) / 2) % 2 == 0) 20 else 230).toByte() }
        assertTrue(FrameAnalyzer.analyze(checker, w, h, step = 4).centerSharpness > FrameAnalyzer.analyze(flat, w, h, step = 4).centerSharpness)
    }

    @Test
    fun `mode parsing`() {
        assertEquals(CameraMode.MACRO, CameraMode.parse("close-up"))
        assertEquals(CameraMode.VIDEO, CameraMode.parse("Video"))
        assertEquals(CameraMode.PORTRAIT, CameraMode.parse("portrait")) // a real mode since phase 2
        assertEquals(null, CameraMode.parse("night"))
    }
}
