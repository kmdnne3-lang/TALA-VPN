// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.subscription

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * Pure QR decode from an existing [Bitmap] using the zxing core
 * (BinaryBitmap + MultiFormatReader) — no camera scanning involved.
 * Returns the decoded text or null when nothing decodable was found.
 */
object QrImportDecoder {

    private const val MAX_DIM = 1500

    fun decode(bitmap: Bitmap): String? {
        val reader = MultiFormatReader()
        val scaled = downscaleIfNeeded(bitmap)
        try {
            val width = scaled.width
            val height = scaled.height
            val pixels = IntArray(width * height)
            scaled.getPixels(pixels, 0, width, 0, 0, width, height)
            val luminance = RGBLuminanceSource(width, height, pixels)
            val binary = BinaryBitmap(HybridBinarizer(luminance))
            val hints = mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
            )
            return try {
                reader.decode(binary, hints).text
            } catch (e: NotFoundException) {
                null
            } catch (e: Exception) {
                null
            }
        } finally {
            reader.reset()
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun downscaleIfNeeded(bitmap: Bitmap): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= MAX_DIM) return bitmap
        val scale = MAX_DIM.toFloat() / maxSide
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }
}
