package com.agentos.app.ui.screen

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.agentos.app.ui.theme.AgentColors
import kotlin.random.Random

/**
 * "Vignette + Grain" — picked 2026-09-01 from 5 real background directions drafted for the
 * idle screen (the others: a multi-glow mesh, an aurora sweep, a hairline dot-grid, a
 * diagonal sweep — all compared side-by-side as an artifact before this one was chosen).
 * Deliberately the smallest visual change from the original single top glow: frames it with
 * a soft top-anchored vignette and adds a whisper of film grain for tactility, rather than
 * introducing new colors or a busier composition. 3 layers, stacked bottom-to-top exactly
 * like the picked mockup: [GrainLayer] first (so the vignette darkens it too, same as the
 * mockup's `grain -> glow -> vignette` DOM order), then the original glow, then [VignetteLayer]
 * on top.
 */
@Composable
fun IdleBackgroundTreatment(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        GrainLayer()

        // The original single top glow, unchanged — see AGENTOS_FEATURE_BACKLOG.md for why
        // this survives as-is rather than being folded into something busier.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-120).dp)
                .size(width = 420.dp, height = 280.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(AgentColors.Accent.copy(alpha = 0.10f), Color.Transparent),
                    ),
                ),
        )

        VignetteLayer()
    }
}

/**
 * A static, tiled noise texture — Compose has no built-in turbulence/noise filter (unlike the
 * CSS `feTurbulence` the mockup used), so this bakes one small ARGB bitmap of random light/dark
 * flecks once via [rememberGrainBrush] and tiles it across the screen with a [ShaderBrush]
 * (GPU-tiled, no per-frame cost — same "generate once, reuse" shape [rememberGrainBrush]
 * documents). Flecks carry their own low alpha directly (4-19 out of 255) rather than using
 * `BlendMode.Overlay` against an offscreen compositing layer, which the mockup's CSS used —
 * at this intensity, on the near-black background underneath, plain alpha-composited flecks
 * read the same as an overlay blend would, without the extra rendering cost/complexity of
 * offscreen compositing on real hardware.
 */
@Composable
private fun GrainLayer() {
    Box(Modifier.fillMaxSize().background(rememberGrainBrush()))
}

@Composable
private fun rememberGrainBrush(): ShaderBrush = remember {
    ShaderBrush(ImageShader(grainBitmap(), TileMode.Repeated, TileMode.Repeated))
}

private const val GRAIN_TEXTURE_SIZE = 256
private const val GRAIN_FLECK_CHANCE_PERCENT = 22
private const val GRAIN_MIN_ALPHA = 4
private const val GRAIN_MAX_ALPHA_EXCLUSIVE = 20

private fun grainBitmap(): androidx.compose.ui.graphics.ImageBitmap {
    val bitmap = Bitmap.createBitmap(GRAIN_TEXTURE_SIZE, GRAIN_TEXTURE_SIZE, Bitmap.Config.ARGB_8888)
    val random = Random(System.nanoTime())
    val pixels = IntArray(GRAIN_TEXTURE_SIZE * GRAIN_TEXTURE_SIZE) {
        if (random.nextInt(100) < GRAIN_FLECK_CHANCE_PERCENT) {
            val alpha = random.nextInt(GRAIN_MIN_ALPHA, GRAIN_MAX_ALPHA_EXCLUSIVE)
            val rgb = if (random.nextBoolean()) 0xFFFFFF else 0x000000
            (alpha shl 24) or rgb
        } else {
            0x00000000
        }
    }
    bitmap.setPixels(pixels, 0, GRAIN_TEXTURE_SIZE, 0, 0, GRAIN_TEXTURE_SIZE, GRAIN_TEXTURE_SIZE)
    return bitmap.asImageBitmap()
}

/**
 * A circular approximation of the mockup's CSS `radial-gradient(120% 90% at 50% 15%, ...)`
 * ellipse — Compose's [Brush.radialGradient] has no elliptical gradient primitive without a
 * canvas scale-transform trick, and a true ellipse isn't worth that complexity for a
 * decorative background: a sufficiently large circle anchored the same top-biased position
 * reads the same on a tall, narrow phone screen — clear near the top (where the glow lives),
 * darkening toward the bottom and side edges.
 *
 * [drawRect] over the *whole* canvas, not [androidx.compose.ui.graphics.drawscope.DrawScope.drawCircle]
 * with `radius` — real hardware regression caught 2026-09-01: `drawCircle(radius = r, ...)`
 * only paints inside that circle; past `r` there's nothing at all, not the brush's own final
 * color stop continuing outward, so the vignette cut off in a hard, visible ring at exactly
 * `radius` instead of fading the corners like the CSS version did. Filling the full rect with
 * the same brush lets `TileMode.Clamp` (the brush's default) extend colorStop 1.0 smoothly
 * past the nominal radius all the way to the corners, matching how CSS `radial-gradient`
 * itself always fills its whole box regardless of the gradient shape's own defined extent.
 */
@Composable
private fun VignetteLayer() {
    Canvas(Modifier.fillMaxSize()) {
        val center = Offset(size.width * 0.5f, size.height * 0.18f)
        val radius = size.height * 0.62f
        drawRect(
            brush = Brush.radialGradient(
                colorStops = arrayOf(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.5f)),
                center = center,
                radius = radius,
            ),
            size = size,
        )
    }
}
