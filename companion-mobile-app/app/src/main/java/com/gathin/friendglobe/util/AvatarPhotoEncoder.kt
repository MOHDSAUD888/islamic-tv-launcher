package com.gathin.friendglobe.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Reliable gallery photo loader & circular-crop JPEG encoder for Firebase RTDB (`photoData <= 24 KB`).
 * Reads the picked URI once on Dispatchers.IO, uses ImageDecoder (API 28+) so HEIC/WebP/PNG/JPEG
 * and EXIF orientation work reliably across Android OEMs, and encodes the cropped region to <= 16.5 KB.
 */
object AvatarPhotoEncoder {

    private const val TAG = "AvatarPhotoEncoder"
    private const val PREFIX = "data:image/jpeg;base64,"
    private const val PREVIEW_MAX_PX = 768
    private const val MAX_RAW_BYTES = 16_500

    suspend fun loadPreviewBitmap(context: Context, uri: Uri): Result<Bitmap> = withContext(Dispatchers.IO) {
        runCatching {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not open selected image")
            if (rawBytes.isEmpty()) error("Selected image is empty")

            val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                decodeWithImageDecoder(rawBytes)
            } else {
                decodeWithBitmapFactory(rawBytes)
            }
            val safeBmp = if (bmp.config == Bitmap.Config.HARDWARE) {
                bmp.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                bmp
            }
            scaleDownIfNeeded(safeBmp, PREVIEW_MAX_PX)
        }.onFailure { e ->
            Log.e(TAG, "Failed to load preview bitmap from $uri", e)
        }
    }

    private fun decodeWithImageDecoder(rawBytes: ByteArray): Bitmap {
        val src = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(rawBytes))
        return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
            val maxDim = max(info.size.width, info.size.height)
            if (maxDim > PREVIEW_MAX_PX * 2) {
                val scale = (PREVIEW_MAX_PX * 2f) / maxDim
                decoder.setTargetSize(
                    max(1, (info.size.width * scale).toInt()),
                    max(1, (info.size.height * scale).toInt())
                )
            }
        }
    }

    private fun decodeWithBitmapFactory(rawBytes: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Invalid image dimensions")

        var sample = 1
        val maxDim = max(bounds.outWidth, bounds.outHeight)
        while (maxDim / (sample * 2) >= PREVIEW_MAX_PX) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
            ?: error("Unsupported image format")

        val deg = runCatching {
            when (ExifInterface(ByteArrayInputStream(rawBytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (deg == 0f) return decoded
        val m = Matrix().apply { postRotate(deg) }
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
    }

    private fun scaleDownIfNeeded(bmp: Bitmap, maxDim: Int): Bitmap {
        val curMax = max(bmp.width, bmp.height)
        if (curMax <= maxDim) return bmp
        val s = maxDim.toFloat() / curMax
        return Bitmap.createScaledBitmap(
            bmp,
            max(1, (bmp.width * s).toInt()),
            max(1, (bmp.height * s).toInt()),
            true
        )
    }

    /**
     * Renders the exact zoomed/panned/rotated square matching the circular crop preview
     * into a compact base64 JPEG guaranteed to fit inside Firebase RTDB rules (`<= 24,000` chars).
     *
     * @param offsetXNorm horizontal pan in fraction of viewport side
     * @param offsetYNorm vertical pan in fraction of viewport side
     */
    fun cropAndEncode(
        source: Bitmap,
        rotationDeg: Float,
        zoom: Float,
        offsetXNorm: Float,
        offsetYNorm: Float
    ): String? {
        return runCatching {
            val rotated = if (rotationDeg % 360f == 0f) source else {
                val rm = Matrix().apply { postRotate(rotationDeg) }
                Bitmap.createBitmap(source, 0, 0, source.width, source.height, rm, true)
            }

            val baseScale = max(1f / rotated.width, 1f / rotated.height) // fills unit square
            val effectiveScale = baseScale * zoom.coerceIn(1f, 4f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

            // Try 128px -> 112px -> 96px -> 80px and step JPEG quality until guaranteed <= MAX_RAW_BYTES.
            val sizes = intArrayOf(128, 112, 96, 80)
            val out = ByteArrayOutputStream()
            for (targetSize in sizes) {
                val outBmp = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(outBmp)
                canvas.drawColor(0xFF142240.toInt())

                val m = Matrix()
                m.postTranslate(-rotated.width * 0.5f, -rotated.height * 0.5f)
                val pxScale = effectiveScale * targetSize
                m.postScale(pxScale, pxScale)
                m.postTranslate(
                    targetSize * 0.5f + offsetXNorm * targetSize,
                    targetSize * 0.5f + offsetYNorm * targetSize
                )
                canvas.drawBitmap(rotated, m, paint)

                for (q in intArrayOf(78, 66, 54, 42, 32)) {
                    out.reset()
                    outBmp.compress(Bitmap.CompressFormat.JPEG, q, out)
                    val bytes = out.toByteArray()
                    if (bytes.size in 1..MAX_RAW_BYTES) {
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        if (PREFIX.length + b64.length <= 24_000) {
                            return@runCatching PREFIX + b64
                        }
                    }
                }
            }
            null
        }.onFailure { e ->
            Log.e(TAG, "cropAndEncode failed", e)
        }.getOrNull()
    }

    fun decodeDataUrl(dataUrl: String?): Bitmap? {
        if (dataUrl.isNullOrBlank() || !dataUrl.startsWith("data:image/")) return null
        val comma = dataUrl.indexOf(',')
        if (comma < 0 || comma + 1 >= dataUrl.length) return null
        return runCatching {
            val bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }
}
