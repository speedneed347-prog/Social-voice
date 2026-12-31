package com.example

import com.example.network.ServerProtocolConfig
import com.example.security.ContactIdGenerator
import com.example.security.FileCryptoUtils
import com.example.security.QrCodeUtils
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateLinkSecurityTest {

    @Test
    fun `contact id generator creates exact 10 digit ids with high uniqueness`() {
        val ids = (1..200).map { ContactIdGenerator.generate() }
        ids.forEach { id ->
            assertTrue("Expected 10-digit ID, got $id", ContactIdGenerator.isValid(id))
            assertEquals(10, id.length)
        }
        assertEquals("Expected unique CSPRNG IDs", 200, ids.toSet().size)
    }

    @Test
    fun `contact id validation rejects invalid formats`() {
        assertFalse(ContactIdGenerator.isValid("123456789"))
        assertFalse(ContactIdGenerator.isValid("12345678901"))
        assertFalse(ContactIdGenerator.isValid("12345abcde"))
        assertFalse(ContactIdGenerator.isValid("+15551234567"))
        assertTrue(ContactIdGenerator.isValid("5839201746"))
        assertEquals("583 920 1746", ContactIdGenerator.formatGrouped("5839201746"))
    }

    @Test
    fun `aes gcm file chunk encrypt decrypt roundtrip and aad tamper detection`() {
        val key = FileCryptoUtils.generateFileKey()
        val plaintext = "PrivateLink direct peer-to-peer encrypted chunk payload".toByteArray(Charsets.UTF_8)

        val encrypted = FileCryptoUtils.encryptChunk(plaintext, key, chunkIndex = 7)
        val decrypted = FileCryptoUtils.decryptChunk(encrypted.ciphertext, encrypted.iv, key, chunkIndex = 7)
        assertArrayEquals(plaintext, decrypted)
        assertEquals(FileCryptoUtils.sha256Hex(plaintext), encrypted.sha256Hex)

        // Wrong chunk index must fail AES-GCM authentication due to AAD binding
        val wrongIndexFailed = runCatching {
            FileCryptoUtils.decryptChunk(encrypted.ciphertext, encrypted.iv, key, chunkIndex = 8)
        }.isFailure
        assertTrue("Expected AAD mismatch failure on wrong chunk index", wrongIndexFailed)
    }

    @Test
    fun `default server protocol config reports missing contract honestly and disallows cleartext`() {
        val cfg = ServerProtocolConfig(baseUrl = "https://private-server-bh2t.onrender.com")
        assertFalse(cfg.hasMinimumSignalingContract())
        assertTrue(cfg.missingFields().isNotEmpty())
        assertEquals(null, cfg.buildWssUrl())

        val insecure = ServerProtocolConfig(
            baseUrl = "http://private-server-bh2t.onrender.com",
            webSocketPath = "/example",
            isProtocolConfigured = true
        )
        assertEquals(null, insecure.buildWssUrl())
        assertEquals(null, insecure.buildHttpsUrl("/example"))
    }

    @Test
    fun `qr payload parser validates 10 digit id and rejects malformed payloads`() {
        val raw = QrCodeUtils.encodeContactPayload("5839201746", "Alex", "ABCDEF123456")
        val parsed = QrCodeUtils.parseContactPayload(raw)
        assertEquals("5839201746", parsed?.contactId)
        assertEquals("Alex", parsed?.displayName)
        assertEquals("ABCDEF123456", parsed?.fingerprint)

        assertEquals(null, QrCodeUtils.parseContactPayload("not-a-valid-qr"))
        assertNotEquals(null, QrCodeUtils.parseContactPayload("5839201746"))
    }
}
