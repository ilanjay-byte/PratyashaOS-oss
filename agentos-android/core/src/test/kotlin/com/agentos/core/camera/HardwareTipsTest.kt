package com.agentos.core.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Recommendations that change real camera settings (no post-processing). */
class HardwareTipsTest {
    private val normal = FrameStats(120.0, 120.0, 120.0, 10, 240, 0.0, 0.0, 10.0)
    private val dark = FrameStats(30.0, 30.0, 30.0, 0, 90, 0.0, 0.3, 4.0)
    private val ns = 1_000_000_000L

    private fun snap(
        frame: FrameStats = normal, iso: Int? = 400, exposureNs: Long? = ns / 30, speed: Float = 0f,
        faces: List<FaceBox> = emptyList(), steady: Float = 0f, manual: Boolean = false, mode: CameraMode = CameraMode.PHOTO,
        wbAuto: Boolean = true, unfocused: Float = 0f, focus: FocusStatus = FocusStatus.FOCUSED, focusD: Float? = 0.5f,
        lens: Lens = Lens.MAIN, flash: FlashSetting = FlashSetting.OFF,
    ) = CameraSnapshot(
        mode = mode, lens = lens, frame = frame, focus = focus, focusDistanceDiopters = focusD, minFocusDiopters = 10f,
        evIndex = 0, evMin = -20, evMax = 20, flashAvailable = true, flash = flash, faces = faces, rollDegrees = 0f, angularSpeed = speed,
        liveIso = iso, liveExposureNs = exposureNs, manualExposure = manual, manualExposureSupported = true,
        manualFocusSupported = true, whiteBalanceAuto = wbAuto, steadySeconds = steady, unfocusedSeconds = unfocused,
    )

    private val face = listOf(FaceBox(0.4f, 0.3f, 0.6f, 0.5f))
    private fun rec(s: CameraSnapshot) = SettingsAdvisor.recommend(s)
    private fun tip(s: CameraSnapshot, id: TipId) = CameraAssist.evaluate(s).firstOrNull { it.id == id }

    @Test
    fun `people with a slow auto shutter get 1-125 s at matching brightness`() {
        val r = assertNotNull(rec(snap(faces = face)))
        assertEquals(2000, r.iso) // 400 × (1/30 ÷ 1/125) = 1667 → next ⅓ stop up
        assertTrue(r.exposureNs <= SettingsAdvisor.MOTION_SHUTTER_NS && r.exposureNs > SettingsAdvisor.MOTION_SHUTTER_NS * 3 / 4, "≈1/125 s or a touch faster")
        assertTrue(r.reasons.first().contains("freezes people"))
    }

    @Test
    fun `steady phone in low light trades ISO for a slower shutter`() {
        val r = assertNotNull(rec(snap(frame = dark, iso = 3200, exposureNs = ns / 30, steady = 3f)))
        assertEquals(1250, r.iso) // 3200 × (1/30 ÷ 1/10) ≈ 1067 → 1250, shutter ≈ 1/12 s
        assertTrue(r.exposureNs in (ns / 13)..(ns / 10), "≈1/12 s, got ${r.exposureNs}")
        // Hand-held, the same scene can't go slower than 1/30 s: nothing better than auto.
        assertNull(rec(snap(frame = dark, iso = 3200, exposureNs = ns / 30, steady = 0f, focusD = 0.1f)))
    }

    @Test
    fun `too dark for ISO alone recommends flash when the subject is in range`() {
        val r = assertNotNull(rec(snap(frame = dark, iso = 3200, exposureNs = ns / 10, focusD = 1f)))
        assertEquals(FlashSetting.ON, r.flash)
        assertEquals(400, r.iso)
        // The explanation matches the decision (a steady phone's slow-shutter reason is dropped).
        val steadyFlash = assertNotNull(rec(snap(frame = dark, iso = 3200, exposureNs = ns / 15, focusD = 4f, steady = 3f)))
        assertEquals(FlashSetting.ON, steadyFlash.flash)
        assertTrue(steadyFlash.reasons.first().contains("flash"), "${steadyFlash.reasons}")
        assertTrue(steadyFlash.reasons.none { "slow shutter" in it })
        // Subject 10 m away: flash won't reach, so no flash recommendation.
        assertEquals(FlashSetting.OFF, rec(snap(frame = dark, iso = 3200, exposureNs = ns / 10, focusD = 0.1f))?.flash ?: FlashSetting.OFF)
    }

    @Test
    fun `good light and correct auto settings recommend nothing`() {
        assertNull(rec(snap(iso = 50, exposureNs = ns / 500)))
        assertNull(tip(snap(iso = 50, exposureNs = ns / 500), TipId.RECOMMENDED_SETTINGS))
    }

    @Test
    fun `colour cast is part of the recommendation`() {
        val warm = normal.copy(meanCb = 108.0, meanCr = 150.0)
        val r = assertNotNull(rec(snap(frame = warm, iso = 50, exposureNs = ns / 500)))
        assertEquals(WbPreset.TUNGSTEN, r.whiteBalance)
        assertTrue("Tungsten" in r.summary())
        assertEquals(AssistAction.WB_AUTO, tip(snap(frame = warm, wbAuto = false), TipId.WB_PRESET_WRONG)!!.action)
    }

    @Test
    fun `advisor tip replaces EV tips on the main lens, not on other lenses`() {
        val s = snap(frame = dark, iso = 3200, exposureNs = ns / 10, focusD = 1f)
        val tips = CameraAssist.evaluate(s)
        val t = tips.first { it.id == TipId.RECOMMENDED_SETTINGS }
        assertEquals(AssistAction.APPLY_RECOMMENDED, t.action)
        assertEquals(FlashSetting.ON, t.flash)
        assertTrue(tips.none { it.id == TipId.TOO_DARK })
        assertNull(rec(snap(lens = Lens.ULTRAWIDE)))
        assertNull(rec(snap(mode = CameraMode.VIDEO)))
        assertNull(rec(snap(manual = true)))
    }

    @Test
    fun `very close subjects get the fixed-aperture depth note`() {
        val r = assertNotNull(rec(snap(faces = face, focusD = 5f)))
        assertTrue(r.reasons.any { "f/1.8 is fixed" in it })
    }

    @Test
    fun `manual exposure meter suggests a real ISO-shutter fix`() {
        val under = tip(snap(frame = dark, manual = true), TipId.MANUAL_UNDEREXPOSED)!!
        assertEquals(AssistAction.SET_EXPOSURE, under.action)
        assertTrue(under.iso!! > 400, "raises ISO first")
        val over = snap(frame = FrameStats(240.0, 240.0, 240.0, 200, 255, 0.4, 0.0, 9.0), manual = true, iso = 800, exposureNs = 20_000_000L)
        assertTrue(CameraAssist.evaluate(over).none { it.id == TipId.TOO_BRIGHT })
        val fix = tip(over, TipId.MANUAL_OVEREXPOSED)!!
        assertTrue(fix.iso!! < 800 || fix.exposureNs!! < 20_000_000L)
    }

    @Test
    fun `autofocus struggling offers manual focus, portrait coaches distance`() {
        assertEquals(AssistAction.MANUAL_FOCUS, tip(snap(unfocused = 4f, focus = FocusStatus.UNFOCUSED), TipId.AF_STRUGGLING)!!.action)
        assertNull(tip(snap(unfocused = 1f, focus = FocusStatus.UNFOCUSED), TipId.AF_STRUGGLING))
        assertTrue(tip(snap(mode = CameraMode.PORTRAIT, focusD = 0.4f), TipId.PORTRAIT_GET_CLOSER)!!.text.contains("2.5 m"))
    }

    @Test
    fun `shutter labels`() {
        assertEquals("1/125 s", shutterLabel(8_000_000L))
        assertEquals("1/10 s", shutterLabel(100_000_000L))
    }
}
