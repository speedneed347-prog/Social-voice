package com.example

import com.example.p2p.ServerlessInviteCodec
import com.example.security.ContactIdGenerator
import com.example.security.E2eeCryptoCore
import com.example.security.FileCryptoUtils
import com.example.security.QrCodeUtils
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class PrivateLinkSecurityTest {

    @Test
    fun contactIdGenerator_producesValid10DigitIds() {
        val ids = (1..50).map { ContactIdGenerator.generate() }.toSet()
        assertTrue(ids.all { it.length == 10 && it.all(Char::isDigit) })
        assertTrue(ids.size > 45)
        assertTrue(ContactIdGenerator.isValid("1234567890"))
        assertFalse(ContactIdGenerator.isValid("12345"))
        assertFalse(ContactIdGenerator.isValid("12345abcde"))
    }

    @Test
    fun e2eeCore_mutualHandshake_ratchetRoundTrip_andTamperRejection() {
        val idA = "1000000001"
        val idB = "2000000002"
        val staticA = E2eeCryptoCore.generateEcKeyPair()
        val staticB = E2eeCryptoCore.generateEcKeyPair()
        val ephA = E2eeCryptoCore.generateEcKeyPair()
        val ephB = E2eeCryptoCore.generateEcKeyPair()

        val pubStaticA = E2eeCryptoCore.encodeB64(staticA.public.encoded)
        val pubStaticB = E2eeCryptoCore.encodeB64(staticB.public.encoded)
        val pubEphA = E2eeCryptoCore.encodeB64(ephA.public.encoded)
        val pubEphB = E2eeCryptoCore.encodeB64(ephB.public.encoded)
        val ts = System.currentTimeMillis()

        val sigA = E2eeCryptoCore.signHandshake(staticA.private, idA, pubEphA, ts)
        val sigB = E2eeCryptoCore.signHandshake(staticB.private, idB, pubEphB, ts)
        assertTrue(E2eeCryptoCore.verifyHandshake(pubStaticA, idA, pubEphA, ts, sigA))
        assertTrue(E2eeCryptoCore.verifyHandshake(pubStaticB, idB, pubEphB, ts, sigB))
        assertFalse(E2eeCryptoCore.verifyHandshake(pubStaticA, idA, pubEphB, ts, sigA))

        val sessionA = E2eeCryptoCore.deriveSessionChains(idA, staticA.private, ephA.private, idB, pubStaticB, pubEphB)
        val sessionB = E2eeCryptoCore.deriveSessionChains(idB, staticB.private, ephB.private, idA, pubStaticA, pubEphA)

        // Canonical chain keys match in both directions
        assertEquals(sessionA.sessionId, sessionB.sessionId)
        assertArrayEquals(sessionA.sendChainKey, sessionB.recvChainKey)
        assertArrayEquals(sessionB.sendChainKey, sessionA.recvChainKey)

        // Safety numbers are identical on both devices
        val safetyA = E2eeCryptoCore.computeSafetyNumber(idA, pubStaticA, idB, pubStaticB)
        val safetyB = E2eeCryptoCore.computeSafetyNumber(idB, pubStaticB, idA, pubStaticA)
        assertEquals(safetyA, safetyB)
        assertEquals(12, safetyA.split(" ").size)

        // Ratchet encryption & decryption round trip
        val (msgKeyA0, _) = E2eeCryptoCore.ratchetStep(sessionA.sendChainKey, 0)
        val (msgKeyB0, _) = E2eeCryptoCore.ratchetStep(sessionB.recvChainKey, 0)
        val frame = E2eeCryptoCore.encryptMessage("Hello serverless P2P!".toByteArray(), msgKeyA0, idA, idB, "m1", 0)
        val decrypted = E2eeCryptoCore.decryptMessage(frame.ciphertextB64, frame.ivB64, msgKeyB0, idA, idB, "m1", 0)
        assertEquals("Hello serverless P2P!", String(decrypted, Charsets.UTF_8))

        // AAD tamper rejection (wrong messageId)
        var threw = false
        try {
            E2eeCryptoCore.decryptMessage(frame.ciphertextB64, frame.ivB64, msgKeyB0, idA, idB, "m2", 0)
        } catch (_: AEADBadTagException) {
            threw = true
        }
        assertTrue("Expected AEADBadTagException for tampered AAD", threw)
    }

    @Test
    fun fileCrypto_encryptsAndRejectsWrongChunkIndex() {
        val key = FileCryptoUtils.generateFileKey()
        val data = "PrivateLink direct P2P file chunk bytes".toByteArray()
        val enc = FileCryptoUtils.encryptChunk(data, key, 3)
        val dec = FileCryptoUtils.decryptChunk(enc.ciphertext, enc.iv, key, 3)
        assertArrayEquals(data, dec)

        var failed = false
        try {
            FileCryptoUtils.decryptChunk(enc.ciphertext, enc.iv, key, 4)
        } catch (_: AEADBadTagException) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun qrCodeUtils_encodesAndParsesContactPayload() {
        val payload = QrCodeUtils.encodeContactPayload("9876543210", "Tariq", "ABCDEF1234")
        val parsed = QrCodeUtils.parseContactPayload(payload)
        assertNotNull(parsed)
        assertEquals("9876543210", parsed?.contactId)
        assertEquals("Tariq", parsed?.displayName)
        assertEquals("ABCDEF1234", parsed?.fingerprint)
    }

    @Test
    fun serverlessInviteCodec_roundTripsCompressedOffer() {
        val invite = ServerlessInviteCodec.ServerlessInvite(
            type = "offer",
            contactId = "1234567890",
            displayName = "Nadia",
            publicKeyB64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtest",
            sdp = "v=0\r\no=- 123 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n"
        )
        val encoded = ServerlessInviteCodec.encodeOffer(invite)
        assertTrue(encoded.startsWith("PL-OFFER1:"))
        val decoded = ServerlessInviteCodec.decode(encoded).getOrThrow()
        assertEquals(invite, decoded)
    }
}
