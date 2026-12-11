package com.agentos.app.nutrition

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayInputStream

/**
 * Decodes a camera JPEG the way it was meant to be seen. CameraX stores portrait shots on the F34
 * as 4080×3060 landscape pixels with EXIF orientation 6 ("rotate 90° clockwise"), and
 * [BitmapFactory] ignores that tag. OCR on the raw pixels read every line of a nutrition table
 * sideways and then upside down ("(6w) wnipos" for "Sodium (mg)"), so all three real F34 label
 * scans on 2026-11-19 came back unreadable. Scoped to the nutrition path: the prescription study
 * was measured on raw decodes and isn't changed here.
 */
object UprightBitmap {
    fun decode(jpeg: ByteArray): Bitmap? {
        val raw = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return null
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(jpeg)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return raw
        }
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        if (upright !== raw) raw.recycle()
        return upright
    }
}
