package com.example.security

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Generates and decodes PrivateLink QR codes for Contact ID sharing and identity verification.
 */
object QrCodeUtils {

    private const val QR_SCHEME = "privatelink"
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class QrContactPayload(
        val scheme: String = QR_SCHEME,
        val v: Int = 1,
        val id: String,
        val name: String = "",
        val fp: String = ""
    )

    fun encodeContactPayload(
        contactId: String,
        displayName: String,
        identityKeyFingerprint: String
    ): String {
        return json.encodeToString(
            QrContactPayload(
                id = contactId,
                name = displayName.take(40),
                fp = identityKeyFingerprint
            )
        )
    }

    fun parseContactPayload(raw: String): ParsedQrContact? {
        val trimmed = raw.trim()
        if (ContactIdGenerator.isValid(trimmed)) {
            return ParsedQrContact(contactId = trimmed, displayName = null, fingerprint = null)
        }
        return runCatching {
            val parsed = json.decodeFromString<QrContactPayload>(trimmed)
            if (!ContactIdGenerator.isValid(parsed.id)) return null
            ParsedQrContact(
                contactId = parsed.id,
                displayName = parsed.name.takeIf { it.isNotBlank() },
                fingerprint = parsed.fp.takeIf { it.isNotBlank() }
            )
        }.getOrNull()
    }

    fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap? {
        if (content.isBlank() || sizePx <= 0) return null
        return runCatching {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            }
        }.getOrNull()
    }

    fun decodeQrFromBitmap(bitmap: Bitmap): String? {
        return runCatching {
            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val source = RGBLuminanceSource(width, height, pixels)
            val binaryBitmap = BinaryBitmap(HybridBinarizer(source))
            val reader = MultiFormatReader().apply {
                setHints(mapOf(DecodeHintType.TRY_HARDER to true))
            }
            reader.decode(binaryBitmap).text
        }.getOrNull()
    }

    data class ParsedQrContact(
        val contactId: String,
        val displayName: String?,
        val fingerprint: String?
    )
}
