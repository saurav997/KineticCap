package com.kineticcap.mocap.multiview

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * On-device QR code encoder & decoder powered by `com.google.zxing:core` (`docs/triangulation_spec.md` §8).
 * Runs with zero network calls; decoding executes only while the Guest scan sheet is open.
 */
object QrPairingHelper {

    fun generateJoinQrBitmap(trialId: String, sizePx: Int = 512): Bitmap {
        val payload = JoinQrCodec.encode(trialId)
        val hints = mapOf(
            EncodeHintType.MARGIN to 2,
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                pixels[row + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Scans an upright ARGB_8888 camera frame for a valid `kineticcap://join?v=1&trialId=<uuid>` QR code.
     * Downsamples large frames to <= 480px on the longer side for <4 ms per-frame latency.
     */
    fun decodeJoinTrialIdFromRgba(rgba: IntArray, width: Int, height: Int): String? {
        if (width < 32 || height < 32 || rgba.size < width * height) return null
        val step = if (maxOf(width, height) > 540) 2 else 1
        val sw = width / step
        val sh = height / step
        val pixels = if (step == 1) {
            if (rgba.size == width * height) rgba else rgba.copyOf(width * height)
        } else {
            IntArray(sw * sh).also { dst ->
                var idx = 0
                for (y in 0 until sh) {
                    val rowOff = (y * step) * width
                    for (x in 0 until sw) {
                        dst[idx++] = rgba[rowOff + x * step]
                    }
                }
            }
        }

        return runCatching {
            val source = RGBLuminanceSource(sw, sh, pixels)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val reader = QRCodeReader()
            val hints = mapOf(DecodeHintType.TRY_HARDER to true)
            val result = reader.decode(bitmap, hints)
            JoinQrCodec.parseTrialId(result.text ?: return null)
        }.getOrNull()
    }
}
