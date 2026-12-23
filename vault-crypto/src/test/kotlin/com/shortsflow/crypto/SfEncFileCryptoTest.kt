package com.shortsflow.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.SecureRandom

class SfEncFileCryptoTest {

    private val random = SecureRandom()

    @Test
    fun roundTripWithPassphraseAndMasterKeyAcrossMultiChunkPayload() {
        val masterPair = HybridKem.generateKeyPair(random)
        val passphrase = "correct-horse-battery-staple-quantum-safe"
        val payload = ByteArray(150_000).also { random.nextBytes(it) }

        val encrypted = SfEncFileCrypto.encryptBytes(
            plaintext = payload,
            passphrase = passphrase.toCharArray(),
            masterPublicKey = masterPair.publicKey,
            argon2Config = Argon2Config.FAST_TEST,
            chunkSize = 16_384,
            random = random
        )

        val byPass = SfEncFileCrypto.decryptBytesWithPassphrase(encrypted, passphrase.toCharArray())
        assertArrayEquals(payload, byPass)

        val byMaster = SfEncFileCrypto.decryptBytesWithMasterKey(encrypted, masterPair.privateKey)
        assertArrayEquals(payload, byMaster)

        // Verify encoded master keys round-trip properly too
        val restoredPub = HybridMasterPublicKey.fromBase64OrNull(masterPair.publicKey.toBase64())!!
        val restoredPriv = HybridMasterPrivateKey.fromBase64(masterPair.privateKey.toBase64())
        val encrypted2 = SfEncFileCrypto.encryptBytes(
            plaintext = payload.copyOf(4096),
            passphrase = passphrase.toCharArray(),
            masterPublicKey = restoredPub,
            argon2Config = Argon2Config.FAST_TEST,
            chunkSize = 2048,
            random = random
        )
        assertArrayEquals(
            payload.copyOf(4096),
            SfEncFileCrypto.decryptBytesWithMasterKey(encrypted2, restoredPriv)
        )
        restoredPriv.close()
        masterPair.privateKey.close()
    }

    @Test
    fun emptyPayloadAndSingleBytePayloadRoundTrip() {
        val masterPair = HybridKem.generateKeyPair(random)
        val pass = "unit-test-passphrase-2026"
        for (plain in listOf(ByteArray(0), byteArrayOf(0x42))) {
            val enc = SfEncFileCrypto.encryptBytes(
                plaintext = plain,
                passphrase = pass.toCharArray(),
                masterPublicKey = masterPair.publicKey,
                argon2Config = Argon2Config.FAST_TEST,
                chunkSize = 4096,
                random = random
            )
            assertArrayEquals(plain, SfEncFileCrypto.decryptBytesWithPassphrase(enc, pass.toCharArray()))
            assertArrayEquals(plain, SfEncFileCrypto.decryptBytesWithMasterKey(enc, masterPair.privateKey))
        }
        masterPair.privateKey.close()
    }

    @Test
    fun noMasterKeyProducesIdenticalFileSizeAndConcealsAbsence() {
        val masterPair = HybridKem.generateKeyPair(random)
        val pass = "passphrase-only-file-test"
        val plain = ByteArray(10_000).also { random.nextBytes(it) }

        val withMaster = SfEncFileCrypto.encryptBytes(
            plaintext = plain,
            passphrase = pass.toCharArray(),
            masterPublicKey = masterPair.publicKey,
            argon2Config = Argon2Config.FAST_TEST,
            chunkSize = 4096,
            random = random
        )
        val withoutMaster = SfEncFileCrypto.encryptBytes(
            plaintext = plain,
            passphrase = pass.toCharArray(),
            masterPublicKey = null,
            argon2Config = Argon2Config.FAST_TEST,
            chunkSize = 4096,
            random = random
        )

        // Exact same file length (header + 4 identical-layout slots + body)
        assertEquals(withMaster.size, withoutMaster.size)
        assertArrayEquals(plain, SfEncFileCrypto.decryptBytesWithPassphrase(withoutMaster, pass.toCharArray()))

        // Master key must fail cleanly on passphrase-only file
        try {
            SfEncFileCrypto.decryptBytesWithMasterKey(withoutMaster, masterPair.privateKey)
            fail("Expected authentication failure when master key has no real slot")
        } catch (_: SfEncAuthenticationException) {
            // Expected
        }
        masterPair.privateKey.close()
    }

    @Test
    fun tamperingHeaderSlotDummyChunkReorderOrTruncationFailsAuthentication() {
        val masterPair = HybridKem.generateKeyPair(random)
        val wrongMasterPair = HybridKem.generateKeyPair(random)
        val pass = "tamper-check-passphrase-1234"
        val chunkSize = 4096
        val plain = ByteArray(chunkSize * 3 + 123).also { random.nextBytes(it) }

        val encrypted = SfEncFileCrypto.encryptBytes(
            plaintext = plain,
            passphrase = pass.toCharArray(),
            masterPublicKey = masterPair.publicKey,
            argon2Config = Argon2Config.FAST_TEST,
            chunkSize = chunkSize,
            random = random
        )

        // 1. Wrong passphrase
        assertAuthFails { SfEncFileCrypto.decryptBytesWithPassphrase(encrypted, "wrong-pass".toCharArray()) }

        // 2. Wrong master key
        assertAuthFails { SfEncFileCrypto.decryptBytesWithMasterKey(encrypted, wrongMasterPair.privateKey) }

        // 3. Flip 1 bit in header
        val badHeader = encrypted.copyOf().apply { this[15] = (this[15].toInt() xor 0x01).toByte() }
        assertAuthFails { SfEncFileCrypto.decryptBytesWithPassphrase(badHeader, pass.toCharArray()) }
        assertAuthFails { SfEncFileCrypto.decryptBytesWithMasterKey(badHeader, masterPair.privateKey) }

        // 4. Flip 1 bit in Slot 2..4 (covers both real and dummy slots; MUST fail even for passphrase!)
        for (slotIdx in 0 until SfEncFileCrypto.PK_SLOT_COUNT) {
            val slotOffset = SfEncHeader.HEADER_BYTES + SfEncFileCrypto.PASSPHRASE_SLOT_BYTES +
                slotIdx * SfEncFileCrypto.PK_SLOT_BYTES + 10
            val badSlot = encrypted.copyOf().apply { this[slotOffset] = (this[slotOffset].toInt() xor 0x80).toByte() }
            assertAuthFails { SfEncFileCrypto.decryptBytesWithPassphrase(badSlot, pass.toCharArray()) }
        }

        // 5. Swap chunk 0 and chunk 1 (reorder attack)
        val encChunkSize = chunkSize + SfEncFileCrypto.AEAD_TAG_BYTES
        val swapped = encrypted.copyOf()
        val c0Off = SfEncFileCrypto.PREAMBLE_BYTES
        val c1Off = c0Off + encChunkSize
        val tmp = swapped.copyOfRange(c0Off, c0Off + encChunkSize)
        System.arraycopy(swapped, c1Off, swapped, c0Off, encChunkSize)
        System.arraycopy(tmp, 0, swapped, c1Off, encChunkSize)
        assertAuthFails { SfEncFileCrypto.decryptBytesWithPassphrase(swapped, pass.toCharArray()) }

        // 6. Truncate by 1 byte & append 1 byte
        assertAuthFails { SfEncFileCrypto.decryptBytesWithPassphrase(encrypted.copyOf(encrypted.size - 1), pass.toCharArray()) }
        assertAuthFails { SfEncFileCrypto.decryptBytesWithPassphrase(encrypted + byteArrayOf(0x00), pass.toCharArray()) }

        masterPair.privateKey.close()
        wrongMasterPair.privateKey.close()
    }

    @Test
    fun randomAccessSeekAcrossChunkBoundariesMatchesExactPlaintext() {
        val pass = "seekable-video-test-passphrase"
        val chunkSize = 4096
        val plain = ByteArray(chunkSize * 4 + 777).also { random.nextBytes(it) }
        val tmpFile = File.createTempFile("sfenc_seek_", ".sfenc")
        try {
            tmpFile.writeBytes(
                SfEncFileCrypto.encryptBytes(
                    plaintext = plain,
                    passphrase = pass.toCharArray(),
                    masterPublicKey = null,
                    argon2Config = Argon2Config.FAST_TEST,
                    chunkSize = chunkSize,
                    random = random
                )
            )
            SfEncRandomAccessReader.openWithPassphrase(tmpFile, pass.toCharArray()).use { reader ->
                assertEquals(plain.size.toLong(), reader.plaintextLength)
                // Read spanning chunk 1 -> chunk 2 -> chunk 3
                val start = 3900
                val len = 6000
                val slice = ByteArray(len)
                val read = reader.readAt(start.toLong(), slice, 0, len)
                assertEquals(len, read)
                assertArrayEquals(plain.copyOfRange(start, start + len), slice)

                // Read near EOF
                val eofStart = plain.size - 200
                val eofBuf = ByteArray(500)
                val eofRead = reader.readAt(eofStart.toLong(), eofBuf, 0, eofBuf.size)
                assertEquals(200, eofRead)
                assertArrayEquals(plain.copyOfRange(eofStart, plain.size), eofBuf.copyOf(200))
            }
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun passphraseVerifierValidatesCorrectAndRejectsWrongPassphrase() {
        val pass = "my-strong-camera-vault-passphrase"
        val token = PassphraseVerifier.createVerifierToken(pass.toCharArray(), Argon2Config.FAST_TEST, random)
        assertTrue(PassphraseVerifier.verify(pass.toCharArray(), token))
        assertFalse(PassphraseVerifier.verify("my-strong-camera-vault-passphrasE".toCharArray(), token))
        assertFalse(PassphraseVerifier.verify("wrong".toCharArray(), token))
    }

    private fun assertAuthFails(block: () -> Unit) {
        try {
            block()
            fail("Expected SfEncAuthenticationException")
        } catch (_: SfEncAuthenticationException) {
            // Expected
        }
    }
}
