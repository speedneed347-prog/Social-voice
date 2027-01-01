package com.example.p2p

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Encodes and decodes compact, copy/QR-shareable serverless WebRTC Offer and Answer codes
 * so two phones on different internet networks can connect directly with zero signaling server.
 */
object ServerlessInviteCodec {

    private const val OFFER_PREFIX = "PL-OFFER1:"
    private const val ANSWER_PREFIX = "PL-ANSWER1:"
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class ServerlessInvite(
        val type: String, // "offer" or "answer"
        val contactId: String,
        val displayName: String,
        val publicKeyB64: String,
        val sdp: String
    )

    fun encodeOffer(invite: ServerlessInvite): String = OFFER_PREFIX + compress(json.encodeToString(invite))
    fun encodeAnswer(invite: ServerlessInvite): String = ANSWER_PREFIX + compress(json.encodeToString(invite))

    fun decode(raw: String): Result<ServerlessInvite> = runCatching {
        val cleaned = raw.trim().replace("\\s+".toRegex(), "")
        val payload = when {
            cleaned.startsWith(OFFER_PREFIX) -> cleaned.removePrefix(OFFER_PREFIX)
            cleaned.startsWith(ANSWER_PREFIX) -> cleaned.removePrefix(ANSWER_PREFIX)
            else -> error("Invalid PrivateLink invite code. Expected PL-OFFER1: or PL-ANSWER1:")
        }
        val decoded = decompress(payload)
        val invite = json.decodeFromString<ServerlessInvite>(decoded)
        require(invite.contactId.matches(Regex("^\\d{10}$"))) { "Invalid Contact ID in invite" }
        require(invite.sdp.isNotBlank()) { "Missing WebRTC SDP in invite" }
        invite
    }

    private fun compress(text: String): String {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bos.toByteArray())
    }

    private fun decompress(b64: String): String {
        val bytes = Base64.getUrlDecoder().decode(b64)
        return GZIPInputStream(ByteArrayInputStream(bytes)).use { gis ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            var total = 0
            while (true) {
                val read = gis.read(buf)
                if (read <= 0) break
                total += read
                require(total <= MAX_DECOMPRESSED_BYTES) { "Invite payload exceeds safe limit" }
                out.write(buf, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }

    private const val MAX_DECOMPRESSED_BYTES = 128 * 1024
}
