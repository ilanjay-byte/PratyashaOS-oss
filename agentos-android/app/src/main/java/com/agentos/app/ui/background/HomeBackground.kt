package com.agentos.app.ui.background

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.agentos.app.ui.screen.IdleBackgroundTreatment
import com.agentos.app.ui.theme.AgentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The home-screen background the user picked (2026-12-04 look-and-feel pass): the plain dark
 * "vignette + grain", one of the standard photos shipped in `assets/backgrounds/` (public domain,
 * see `assets/backgrounds/CREDITS.md`), or a photo of their own.
 *
 * An own photo is copied into app storage, scaled down, at pick time. The gallery original can
 * then be moved or deleted without the background breaking, and nothing leaves the phone.
 */
sealed interface HomeBackgroundChoice {
    data object Plain : HomeBackgroundChoice
    data class Standard(val asset: String) : HomeBackgroundChoice
    data object Own : HomeBackgroundChoice

    val key: String get() = when (this) {
        Plain -> "plain"
        is Standard -> "asset:$asset"
        Own -> "own"
    }

    companion object {
        fun parse(key: String?): HomeBackgroundChoice = when {
            key == null || key == "plain" -> Plain
            key == "own" -> Own
            key.startsWith("asset:") -> Standard(key.removePrefix("asset:"))
            else -> Plain
        }
    }
}

/** A shipped photo: its file under `assets/backgrounds/` and a short name for the picker. */
data class StandardBackground(val asset: String, val name: String)

val standardBackgrounds = listOf(
    StandardBackground("mountains.jpg", "Mountains"),
    StandardBackground("coast.jpg", "Coast"),
    StandardBackground("sunrise.jpg", "Sunrise"),
    StandardBackground("night_sky.jpg", "Night sky"),
    StandardBackground("earth.jpg", "Earth"),
)

object HomeBackgroundStore {
    private const val PREFS = "home_background"
    private const val KEY = "choice"
    private const val OWN_FILE = "backgrounds/own.jpg"
    /** Longest side kept for an own photo: sharp on a 1080×2340 screen, ~1 MB in memory less than full size. */
    private const val OWN_MAX_PX = 2400

    private val _choice = MutableStateFlow<HomeBackgroundChoice>(HomeBackgroundChoice.Plain)
    val choice: StateFlow<HomeBackgroundChoice> = _choice
    /** Bumped when the own photo changes, so the screen reloads it even if "own" was already picked. */
    private val _ownVersion = MutableStateFlow(0)
    val ownVersion: StateFlow<Int> = _ownVersion

    fun load(context: Context) {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val parsed = HomeBackgroundChoice.parse(stored)
        _choice.value = if (parsed == HomeBackgroundChoice.Own && !ownFile(context).exists()) HomeBackgroundChoice.Plain else parsed
    }

    fun set(context: Context, choice: HomeBackgroundChoice) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, choice.key).apply()
        _choice.value = choice
    }

    fun ownFile(context: Context): File = File(context.filesDir, OWN_FILE)

    /** Copies the picked photo in, downscaled. False if it couldn't be read as an image. */
    suspend fun setOwn(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val bitmap = runCatching { decodeScaled(context, uri, OWN_MAX_PX) }.getOrNull() ?: return@withContext false
        val file = ownFile(context).apply { parentFile?.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bitmap.recycle()
        _ownVersion.value += 1
        set(context, HomeBackgroundChoice.Own)
        true
    }

    private fun decodeScaled(context: Context, uri: Uri, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        return rotatedPerExif(context, uri, decoded)
    }

    /** Camera photos are often stored sideways with an EXIF rotation tag. */
    private fun rotatedPerExif(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val degrees = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                when (android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        if (degrees == 0f) return bitmap
        val m = android.graphics.Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true).also { if (it !== bitmap) bitmap.recycle() }
    }

    suspend fun loadImage(context: Context, choice: HomeBackgroundChoice): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            when (choice) {
                HomeBackgroundChoice.Plain -> null
                is HomeBackgroundChoice.Standard -> context.assets.open("backgrounds/${choice.asset}").use { BitmapFactory.decodeStream(it) }
                HomeBackgroundChoice.Own -> BitmapFactory.decodeFile(ownFile(context).path)
            }?.asImageBitmap()
        }.getOrNull()
    }
}

/**
 * Draws the chosen background. A photo gets a dark scrim, heavier at the top (greeting) and the
 * bottom (chips and input bar), so text keeps its contrast on any picture.
 */
@Composable
fun HomeBackground(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { HomeBackgroundStore.load(context) }
    val choice by HomeBackgroundStore.choice.collectAsState()
    val ownVersion by HomeBackgroundStore.ownVersion.collectAsState()
    val image by produceState<ImageBitmap?>(null, choice, ownVersion) { value = HomeBackgroundStore.loadImage(context, choice) }

    val photo = image
    if (choice == HomeBackgroundChoice.Plain || photo == null) {
        IdleBackgroundTreatment(modifier)
        return
    }
    Box(modifier.fillMaxSize()) {
        Image(photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to AgentColors.Background.copy(alpha = 0.80f),
                    0.35f to AgentColors.Background.copy(alpha = 0.55f),
                    0.70f to AgentColors.Background.copy(alpha = 0.70f),
                    1f to AgentColors.Background.copy(alpha = 0.92f),
                ),
            ),
        )
    }
}
