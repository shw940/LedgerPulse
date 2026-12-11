package com.solstice.ledger.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Size
import com.solstice.ledger.core.ai.ImagePayload
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

object ImageTranscoder {
    fun decodeSampledBitmap(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val bounds = readBitmapBounds(context, uri) ?: return null
        return decodeSampledBitmap(context, uri, maxOf(bounds.width, bounds.height), maxSide)
    }

    internal fun readBitmapBounds(context: Context, uri: Uri): Size? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        }
        return if (options.outWidth > 0 && options.outHeight > 0) {
            Size(options.outWidth, options.outHeight)
        } else {
            null
        }
    }

    // 长图可按宽度降采样，再按高度切片。
    internal fun decodeSampledBitmap(
        context: Context,
        uri: Uri,
        actualSize: Int,
        targetSize: Int
    ): Bitmap? {
        require(targetSize > 0)
        var sampleSize = 1
        while (actualSize / sampleSize / 2 >= targetSize) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        }
    }

    fun scaleBitmapMaxSide(src: Bitmap, maxSide: Int): Bitmap {
        require(maxSide > 0)
        val longestSide = maxOf(src.width, src.height)
        if (longestSide <= maxSide) return src

        val scale = maxSide.toDouble() / longestSide
        return Bitmap.createScaledBitmap(
            src,
            (src.width * scale).roundToInt().coerceAtLeast(1),
            (src.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
    }

    fun encodeJpegBase64(bitmap: Bitmap, quality: Int = 80): ImagePayload {
        val output = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) { "无法编码 JPEG 图片" }
        return ImagePayload(
            base64 = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP),
            mimeType = "image/jpeg"
        )
    }

    fun encodeUriToJpegBase64(
        context: Context,
        uri: Uri,
        maxSide: Int = 1280,
        quality: Int = 80
    ): String? {
        val decoded = decodeSampledBitmap(context, uri, maxSide) ?: return null
        try {
            val scaled = scaleBitmapMaxSide(decoded, maxSide)
            try {
                return encodeJpegBase64(scaled, quality).base64
            } finally {
                if (scaled !== decoded) scaled.recycle()
            }
        } finally {
            decoded.recycle()
        }
    }
}
