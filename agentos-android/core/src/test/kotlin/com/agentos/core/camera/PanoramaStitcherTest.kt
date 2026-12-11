package com.agentos.core.camera

import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PanoramaStitcherTest {

    // --- ImageOps ------------------------------------------------------------------------

    @Test
    fun `rotate round-trips and box blur preserves flat colour`() {
        val w = 5; val h = 3
        val img = IntArray(w * h) { ImageOps.argb(it, it * 2, 255 - it) }
        val (r90, w90, h90) = ImageOps.rotate(img, w, h, 90)
        assertEquals(3, w90); assertEquals(5, h90)
        val (back, bw, bh) = ImageOps.rotate(r90, w90, h90, 270)
        assertEquals(w, bw); assertEquals(h, bh)
        assertTrue(img.contentEquals(back))
        val flat = IntArray(40 * 30) { ImageOps.argb(100, 150, 200) }
        assertTrue(ImageOps.boxBlur(flat, 40, 30, 4).all { it == flat[0] })
    }

    // --- Panorama --------------------------------------------------------------------------

    /** Low-frequency, non-repeating texture so alignment has a unique answer. */
    private fun scene(w: Int, h: Int, seed: Int = 7): IntArray {
        val rnd = Random(seed)
        val blobs = List(60) { Triple(rnd.nextInt(w), rnd.nextInt(h), rnd.nextInt(20, 70)) }
        return IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            var v = 120.0 + 40 * sin(x / 37.0) * sin(y / 23.0)
            for ((bx, by, r) in blobs) { val dx = x - bx; val dy = y - by; if (dx * dx + dy * dy < r * r) v += if (r % 2 == 0) 60 else -60 }
            val c = v.toInt().coerceIn(0, 255)
            ImageOps.argb(c, (c + x / 9) % 256, (255 - c))
        }
    }

    @Test
    fun `stitcher recovers frame offsets from noisy gyro predictions`() {
        val fw = 240; val fh = 320
        val world = scene(1100, fh + 40)
        val worldW = 1100
        val f = 1e6f // effectively planar: isolates the alignment + blending logic
        val stitcher = PanoramaStitcher(fw, fh, f, maxCanvasW = 1400)
        val trueX = listOf(0, 150, 290, 445, 600, 760)
        val trueY = listOf(20, 22, 19, 24, 20, 18)
        val gyroError = listOf(0, 18, -15, 20, -12, 9)
        for (k in trueX.indices) {
            val frame = IntArray(fw * fh) { i -> world[(i / fw + trueY[k]) * worldW + (i % fw) + trueX[k]] }
            val yaw = (trueX[k] + gyroError[k]) / f
            assertNotNull(stitcher.add(frame, yaw))
        }
        val first = stitcher.placements.first()
        for (k in trueX.indices.drop(1)) {
            val p = stitcher.placements[k]
            assertTrue(abs((p.x - first.x) - trueX[k]) <= 1, "frame $k x=${p.x - first.x} want ${trueX[k]}")
            assertTrue(abs((p.y - first.y) - (trueY[k] - trueY[0])) <= 1, "frame $k dy=${p.y - first.y} want ${trueY[k] - trueY[0]}")
        }
        val pano = assertNotNull(stitcher.finish())
        assertEquals(6, pano.frames)
        assertTrue(pano.width >= 950, "width ${pano.width}")
        // Spot-check the stitched content against the world (allowing blend rounding).
        // Pano (x, y) → world: finish() crops top = maxY + 2 (curve ≈ 0 at this focal length, +2
        // guard) and left = 1 side-trim column; frame 0 sits at world (0, trueY[0]) and the canvas
        // y of every frame tracks its world y, so world row = y + 2 + max(trueY), col = x + 1.
        var bad = 0
        for (sample in 0 until 400) {
            val x = 5 + (sample * 37) % (pano.width - 10); val y = 5 + (sample * 53) % (pano.height - 10)
            val want = world[(y + 2 + trueY.max()) * worldW + x + 1]
            val got = pano.argb[y * pano.width + x]
            if (abs(ImageOps.luma(want) - ImageOps.luma(got)) > 30) bad++
        }
        assertTrue(bad < 40, "$bad/400 stitched samples differ from the scene")
    }

    @Test
    fun `phase correlation finds the shift and its sign`() {
        val w = 160; val h = 120
        val world = scene(400, 200, seed = 3)
        val lum = { dx: Int, dy: Int -> FloatArray(w * h) { i -> ImageOps.luma(world[(i / w + 30 + dy) * 400 + (i % w) + 40 + dx]).toFloat() } }
        val a = lum(0, 0)
        val b = lum(37, -6) // b(x, y) = a(x + 37, y − 6)
        val r = PhaseCorrelation.shift(a, b, w, h)
        assertEquals(37, r.dx); assertEquals(-6, r.dy)
        assertTrue(r.confidence > 6, "confidence ${r.confidence}")
    }

    @Test
    fun `stitcher recovers shifts far from a wrong gyro prediction and evens out exposure`() {
        // Your test sweep: the gyro predicted ~155 px but frames were really ~210 px apart.
        val fw = 480; val fh = 320 // ~55% overlap at 210 px steps, like a real sweep
        val world = scene(1400, fh + 40, seed = 11)
        val worldW = 1400
        val f = 1e6f
        val st = PanoramaStitcher(fw, fh, f, maxCanvasW = 1800)
        val trueX = listOf(0, 210, 418, 630, 842)
        val gyroX = listOf(0, 150, 300, 450, 600) // gyro under-reads by ~30%
        for (k in trueX.indices) {
            val gain = if (k == 2) 1.15f else 1f // one frame brighter (auto-exposure step)
            val frame = IntArray(fw * fh) { i ->
                val p = world[(i / fw + 20) * worldW + (i % fw) + trueX[k]]
                ImageOps.argb((ImageOps.r(p) * gain).toInt().coerceAtMost(255), (ImageOps.g(p) * gain).toInt().coerceAtMost(255), (ImageOps.b(p) * gain).toInt().coerceAtMost(255))
            }
            assertNotNull(st.add(frame, gyroX[k] / f))
        }
        for (k in trueX.indices.drop(1)) {
            val p = st.placements[k]
            assertTrue(abs((p.x - st.placements[0].x) - trueX[k]) <= 1, "frame $k at ${p.x - st.placements[0].x}, want ${trueX[k]}")
        }
        assertTrue(st.methods.count { it == "phase" } >= 3, "phase correlation used: ${st.methods}")
        assertTrue(st.pxPerRad > f * 1.2f, "learned the gyro's scale error: ${st.pxPerRad / f}")
        // Gain compensation: the bright frame's region should match the scene, not be 15% hot.
        val pano = assertNotNull(st.finish())
        val x = trueX[2] + fw / 2 - 1; val y = pano.height / 2
        val got = ImageOps.luma(pano.argb[y * pano.width + x])
        val want = ImageOps.luma(world[(y + 2 + 20) * worldW + x + 1])
        assertTrue(abs(got - want) <= 12, "brightness matched: got $got want $want")
    }

    @Test
    fun `a confident phase match wins even when the gyro is far off`() {
        // Gyro says 120 px, truth is 210 px — outside the gyro search window entirely.
        val fw = 480; val fh = 320
        val world = scene(1200, fh + 40, seed = 5)
        val st = PanoramaStitcher(fw, fh, 1e6f, maxCanvasW = 1600)
        val trueX = listOf(0, 210, 420)
        val gyroX = listOf(0, 120, 240)
        for (k in trueX.indices) {
            val frame = IntArray(fw * fh) { i -> world[(i / fw + 20) * 1200 + (i % fw) + trueX[k]] }
            st.add(frame, gyroX[k] / 1e6f)
        }
        assertEquals(listOf(0, 210, 420), st.placements.map { it.x - st.placements[0].x })
        assertEquals("phase", st.methods[1]) // methods[0] is the first frame
    }

    @Test
    fun `a frame rolled by about a degree is detected and corrected`() {
        val fw = 480; val fh = 320
        // Fine detail (like poster text) is where roll shows; smooth blobs alone hide it.
        val base = scene(1100, fh + 80, seed = 9)
        val rnd = Random(4)
        val blocks = IntArray((1100 / 4 + 1) * ((fh + 80) / 4 + 1)) { rnd.nextInt(-70, 70) }
        val world = IntArray(base.size) { i ->
            val x = i % 1100; val y = i / 1100
            val d = blocks[(y / 4) * (1100 / 4 + 1) + x / 4]
            val p = base[i]
            ImageOps.argb((ImageOps.r(p) + d).coerceIn(0, 255), (ImageOps.g(p) + d).coerceIn(0, 255), (ImageOps.b(p) + d).coerceIn(0, 255))
        }
        val st = PanoramaStitcher(fw, fh, 1e6f, maxCanvasW = 1400)
        val crop = { x0: Int -> IntArray(fw * fh) { i -> world[(i / fw + 40) * 1100 + (i % fw) + x0] } }
        st.add(crop(0), 0f)
        // Second frame: shifted 220 px and rolled by 1.1° (phone tilted in the hand) — between the
        // old fixed 0.8°/1.6° steps, so only a measured estimate corrects it well.
        val rolled = ImageOps.rotateSmall(crop(220), fw, fh, Math.toRadians(1.1))
        val filled = IntArray(rolled.size) { i -> if (ImageOps.a(rolled[i]) == 0) crop(220)[i] else rolled[i] }
        st.add(filled, 220 / 1e6f)
        assertTrue(abs(st.rollCorrections[1] + 1.1) <= 0.3, "roll correction ${st.rollCorrections} score=${st.placements[1].score}")
        assertTrue(abs((st.placements[1].x - st.placements[0].x) - 220) <= 3, "x ${st.placements[1].x}")
        assertTrue(st.placements[1].score < 14, "fits after correction: ${st.placements[1].score}")
    }

    @Test
    fun `the seam goes around an object that parallax moved, so it appears once`() {
        // Plain wall with one poster; in the second frame the wall moved 200 px but the poster
        // (nearer, or just mismatched) moved 212 px — no single alignment fits both.
        val fw = 480; val fh = 320
        val wall = IntArray(1100 * (fh + 80)) { ImageOps.argb(200, 190, 120) } // plain wall, like the F34's
        // A textured poster (red with dark "text" stripes) that moves with itself, not the wall.
        fun posterPx(px: Int, py: Int) = if ((px / 5 + py / 7) % 3 == 0) ImageOps.argb(255, 20, 20) else ImageOps.argb(250, 40, 40).let { if ((px * 7 + py * 3) % 11 < 3) ImageOps.argb(255, 40, 40) else it }
        fun frame(x0: Int, posterShift: Int) = IntArray(fw * fh) { i ->
            val x = i % fw; val y = i / fw
            val wx = x + x0
            val px = wx + posterShift - 330 // poster occupies world x 330..390 (+shift), y 100..200
            if (px in 0 until 60 && y in 100 until 200) posterPx(px, y) else wall[(y + 40) * 1100 + wx]
        }
        val st = PanoramaStitcher(fw, fh, 1e6f, maxCanvasW = 1300)
        st.add(frame(0, 0), 0f)
        st.add(frame(200, 12), 200 / 1e6f)
        val pano = assertNotNull(st.finish())
        // Count red columns on a row through the poster: once ≈ 60 px wide, doubled/cut ≠ 60.
        val y = 150 - 40 + 40 - 2 // canvas row for frame row 150, through finish()'s crop
        val red = (0 until pano.width).count { x -> val p = pano.argb[y * pano.width + x]; ImageOps.r(p) > 200 && ImageOps.g(p) < 80 }
        assertTrue(red in 56..64, "poster appears once, $red red columns")
    }

    @Test
    fun `cylindrical warp is identity at the centre and needs two frames`() {
        val fw = 100; val fh = 80
        val st = PanoramaStitcher(fw, fh, focalPx = 90f)
        val img = IntArray(fw * fh) { ImageOps.argb(it % 256, 50, 50) }
        val warped = st.warp(img)
        val c = (fh / 2) * fw + fw / 2
        assertTrue(abs(ImageOps.r(img[c]) - ImageOps.r(warped[c])) <= 1, "centre pixel preserved")
        assertTrue(ImageOps.a(warped[0]) == 0, "corner outside the cylinder is empty")
        st.add(img, 0f)
        assertNull(st.finish())
    }

    @Test
    fun `panorama is parked as a mode`() {
        assertEquals(null, CameraMode.parse("panorama"))
        assertEquals(CameraMode.PORTRAIT, CameraMode.parse("Portrait"))
    }
}
