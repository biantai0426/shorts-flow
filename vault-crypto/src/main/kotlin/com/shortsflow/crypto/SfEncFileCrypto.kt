package com.shortsflow.crypto

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.digests.Blake2bDigest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.modes.XChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.KeyParameter
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.math.min

class SfEncAuthenticationException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

data class Argon2Config(
    val memoryKiB: Int = DEFAULT_MEMORY_KIB,
    val iterations: Int = DEFAULT_ITERATIONS,
    val parallelism: Int = DEFAULT_PARALLELISM
) {
    init {
        require(memoryKiB >= 8) { "Argon2 memoryKiB too small" }
        require(iterations >= 1) { "Argon2 iterations too small" }
        require(parallelism in 1..16) { "Argon2 parallelism out of range" }
    }

    companion object {
        // Tuned to ~0.5 - 1.0s on modern mobile CPUs under JVM/ART
        const val DEFAULT_MEMORY_KIB = 65_536 // 64 MiB
        const val DEFAULT_ITERATIONS = 4
        const val DEFAULT_PARALLELISM = 1

        // Lightweight parameters ONLY for unit tests
        val FAST_TEST = Argon2Config(memoryKiB = 1024, iterations = 2, parallelism = 1)
    }
}

data class SfEncHeader(
    val version: Int,
    val suiteId: Int,
    val salt: ByteArray,
    val argon2: Argon2Config,
    val chunkPlaintextSize: Int,
    val plaintextLength: Long,
    val bodyBaseNonce: ByteArray
) {
    fun encode(): ByteArray {
        val buf = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.BIG_ENDIAN)
        buf.put(MAGIC)
        buf.putShort(version.toShort())
        buf.putShort(suiteId.toShort())
        buf.put(salt)
        buf.putInt(argon2.memoryKiB)
        buf.putInt(argon2.iterations)
        buf.putShort(argon2.parallelism.toShort())
        buf.putInt(chunkPlaintextSize)
        buf.putLong(plaintextLength)
        buf.put(bodyBaseNonce)
        return buf.array()
    }

    companion object {
        val MAGIC: ByteArray = "SFENC001".toByteArray(Charsets.US_ASCII)
        const val VERSION_V1 = 1
        const val SUITE_XCHACHA20_ARGON2ID_X25519_MLKEM768 = 1

        const val SALT_BYTES = 32
        const val BODY_BASE_NONCE_BYTES = 16
        const val DEFAULT_CHUNK_SIZE = 65_536

        // 8 + 2 + 2 + 32 + 4 + 4 + 2 + 4 + 8 + 16 = 82 bytes
        const val HEADER_BYTES = 82

        fun decode(bytes: ByteArray): SfEncHeader {
            if (bytes.size != HEADER_BYTES) {
                throw SfEncAuthenticationException("Invalid header size: ${bytes.size}")
            }
            for (i in MAGIC.indices) {
                if (bytes[i] != MAGIC[i]) {
                    throw SfEncAuthenticationException("Invalid file magic")
                }
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            buf.position(MAGIC.size)
            val version = buf.short.toInt() and 0xFFFF
            val suiteId = buf.short.toInt() and 0xFFFF
            if (version != VERSION_V1 || suiteId != SUITE_XCHACHA20_ARGON2ID_X25519_MLKEM768) {
                throw SfEncAuthenticationException("Unsupported format version=$version suite=$suiteId")
            }
            val salt = ByteArray(SALT_BYTES).also { buf.get(it) }
            val memoryKiB = buf.int
            val iterations = buf.int
            val parallelism = buf.short.toInt() and 0xFFFF
            val chunkSize = buf.int
            val plaintextLength = buf.long
            val baseNonce = ByteArray(BODY_BASE_NONCE_BYTES).also { buf.get(it) }

            if (chunkSize !in 1024..(16 * 1024 * 1024) || plaintextLength < 0L) {
                throw SfEncAuthenticationException("Invalid chunkSize or plaintextLength")
            }

            return SfEncHeader(
                version = version,
                suiteId = suiteId,
                salt = salt,
                argon2 = Argon2Config(memoryKiB, iterations, parallelism),
                chunkPlaintextSize = chunkSize,
                plaintextLength = plaintextLength,
                bodyBaseNonce = baseNonce
            )
        }
    }
}

/**
 * SFENC v1 File Encryption Engine:
 * - Body: Chunked XChaCha20-Poly1305 AEAD (tamper, reorder, and truncation detection + O(1) random seek)
 * - Always 4 fixed-format slots:
 *   - Slot 1: Passphrase (Argon2id + XChaCha20-Poly1305 wrap)
 *   - Slots 2..4: Hybrid X25519 + ML-KEM-768 slots (1 real + 2 indistinguishable real-encapsulation dummies,
 *     or 3 dummies if no master public key is configured; real position randomized per file; no key IDs)
 * - Header + all 4 slots hashed with BLAKE2b-256 and bound into every chunk's AEAD AAD.
 */
object SfEncFileCrypto {
    const val FILE_KEY_BYTES = 32
    const val XCHACHA_NONCE_BYTES = 24
    const val AEAD_TAG_BYTES = 16
    const val WRAPPED_FILE_KEY_BYTES = FILE_KEY_BYTES + AEAD_TAG_BYTES // 48 bytes

    // Slot 1: 24-byte nonce + 48-byte wrapped fileKey = 72 bytes
    const val PASSPHRASE_SLOT_BYTES = XCHACHA_NONCE_BYTES + WRAPPED_FILE_KEY_BYTES

    // Each PK slot (Slots 2..4): 32 (ephemeral X25519) + 1088 (ML-KEM-768 ct) + 24 (nonce) + 48 (wrapped key) = 1192 bytes
    const val PK_SLOT_COUNT = 3
    const val PK_SLOT_BYTES =
        HybridKem.X25519_PUB_BYTES + HybridKem.MLKEM768_CT_BYTES + XCHACHA_NONCE_BYTES + WRAPPED_FILE_KEY_BYTES

    const val PREAMBLE_BYTES =
        SfEncHeader.HEADER_BYTES + PASSPHRASE_SLOT_BYTES + (PK_SLOT_COUNT * PK_SLOT_BYTES)

    private val SLOT1_AAD_PREFIX = "SFENC-V1-SLOT1".toByteArray(Charsets.US_ASCII)
    private val PKSLOT_AAD_PREFIX = "SFENC-V1-PKSLOT".toByteArray(Charsets.US_ASCII)
    private val CHUNK_AAD_PREFIX = "SFENC-V1-CHUNK".toByteArray(Charsets.US_ASCII)

    fun encryptFile(
        inputFile: File,
        outputFile: File,
        passphrase: CharArray,
        masterPublicKey: HybridMasterPublicKey?,
        argon2Config: Argon2Config = Argon2Config(),
        chunkSize: Int = SfEncHeader.DEFAULT_CHUNK_SIZE,
        random: SecureRandom = SecureRandom()
    ) {
        val plaintextLength = inputFile.length()
        BufferedInputStream(FileInputStream(inputFile), chunkSize).use { input ->
            BufferedOutputStream(FileOutputStream(outputFile), chunkSize + 1024).use { output ->
                encryptStream(
                    input = input,
                    plaintextLength = plaintextLength,
                    output = output,
                    passphrase = passphrase,
                    masterPublicKey = masterPublicKey,
                    argon2Config = argon2Config,
                    chunkSize = chunkSize,
                    random = random
                )
            }
        }
    }

    fun encryptBytes(
        plaintext: ByteArray,
        passphrase: CharArray,
        masterPublicKey: HybridMasterPublicKey?,
        argon2Config: Argon2Config = Argon2Config(),
        chunkSize: Int = SfEncHeader.DEFAULT_CHUNK_SIZE,
        random: SecureRandom = SecureRandom()
    ): ByteArray {
        val out = ByteArrayOutputStream(PREAMBLE_BYTES + plaintext.size + 64)
        encryptStream(
            input = plaintext.inputStream(),
            plaintextLength = plaintext.size.toLong(),
            output = out,
            passphrase = passphrase,
            masterPublicKey = masterPublicKey,
            argon2Config = argon2Config,
            chunkSize = chunkSize,
            random = random
        )
        return out.toByteArray()
    }

    fun encryptStream(
        input: InputStream,
        plaintextLength: Long,
        output: OutputStream,
        passphrase: CharArray,
        masterPublicKey: HybridMasterPublicKey?,
        argon2Config: Argon2Config = Argon2Config(),
        chunkSize: Int = SfEncHeader.DEFAULT_CHUNK_SIZE,
        random: SecureRandom = SecureRandom()
    ) {
        require(plaintextLength >= 0L) { "Negative plaintext length" }
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }

        val fileKey = ByteArray(FILE_KEY_BYTES).also { random.nextBytes(it) }
        val salt = ByteArray(SfEncHeader.SALT_BYTES).also { random.nextBytes(it) }
        val baseNonce = ByteArray(SfEncHeader.BODY_BASE_NONCE_BYTES).also { random.nextBytes(it) }

        val header = SfEncHeader(
            version = SfEncHeader.VERSION_V1,
            suiteId = SfEncHeader.SUITE_XCHACHA20_ARGON2ID_X25519_MLKEM768,
            salt = salt,
            argon2 = argon2Config,
            chunkPlaintextSize = chunkSize,
            plaintextLength = plaintextLength,
            bodyBaseNonce = baseNonce
        )
        val headerBytes = header.encode()

        val passphraseKey = deriveArgon2idKey(passphrase, salt, argon2Config)
        try {
            // Slot 1: passphrase slot
            val slot1Bytes = buildPassphraseSlot(fileKey, passphraseKey, headerBytes, random)

            // Slots 2..4: 1 real (random position) + 2 indistinguishable real-encapsulation dummies
            // (or 3 dummies if no master public key is configured)
            val realSlotIdx = if (masterPublicKey != null) random.nextInt(PK_SLOT_COUNT) else -1
            val pkSlots = Array(PK_SLOT_COUNT) { idx ->
                if (idx == realSlotIdx && masterPublicKey != null) {
                    buildRealPublicKeySlot(
                        fileKey = fileKey,
                        masterPublicKey = masterPublicKey,
                        slotIndex = idx,
                        headerBytes = headerBytes,
                        random = random
                    )
                } else {
                    buildDummyPublicKeySlot(
                        slotIndex = idx,
                        headerBytes = headerBytes,
                        random = random
                    )
                }
            }

            // Assemble preamble (header + 4 slots) and compute BLAKE2b-256 transcript digest
            val preambleOut = ByteArrayOutputStream(PREAMBLE_BYTES)
            preambleOut.write(headerBytes)
            preambleOut.write(slot1Bytes)
            for (slot in pkSlots) {
                preambleOut.write(slot)
            }
            val preambleBytes = preambleOut.toByteArray()
            require(preambleBytes.size == PREAMBLE_BYTES)
            val preambleHash = blake2b256(preambleBytes)

            output.write(preambleBytes)

            // Encrypt chunked body
            val totalChunks = chunkCountFor(plaintextLength, chunkSize)
            val plainBuf = ByteArray(chunkSize)
            var remaining = plaintextLength

            for (chunkIndex in 0L until totalChunks) {
                val expectedLen = if (plaintextLength == 0L) 0 else min(remaining, chunkSize.toLong()).toInt()
                val chunkPlain = if (expectedLen == 0) {
                    ByteArray(0)
                } else {
                    readExact(input, plainBuf, expectedLen)
                    if (expectedLen == plainBuf.size) plainBuf else plainBuf.copyOf(expectedLen)
                }
                remaining -= expectedLen

                val isFinal = (chunkIndex == totalChunks - 1L)
                val chunkNonce = deriveChunkNonce(baseNonce, chunkIndex)
                val chunkAad = buildChunkAad(preambleHash, chunkIndex, isFinal, plaintextLength)
                val sealedChunk = xChaChaEncrypt(fileKey, chunkNonce, chunkPlain, chunkAad)
                output.write(sealedChunk)
            }
            output.flush()
            plainBuf.fill(0)
        } finally {
            fileKey.fill(0)
            passphraseKey.fill(0)
        }
    }

    fun decryptFileWithPassphrase(
        inputFile: File,
        outputFile: File,
        passphrase: CharArray
    ) {
        SfEncRandomAccessReader.openWithPassphrase(inputFile, passphrase).use { reader ->
            decryptReaderToFile(reader, outputFile)
        }
    }

    fun decryptFileWithMasterKey(
        inputFile: File,
        outputFile: File,
        masterPrivateKey: HybridMasterPrivateKey
    ) {
        SfEncRandomAccessReader.openWithMasterKey(inputFile, masterPrivateKey).use { reader ->
            decryptReaderToFile(reader, outputFile)
        }
    }

    fun decryptBytesWithPassphrase(
        ciphertext: ByteArray,
        passphrase: CharArray
    ): ByteArray {
        val temp = File.createTempFile("sfenc_mem_", ".sfenc")
        return try {
            temp.writeBytes(ciphertext)
            SfEncRandomAccessReader.openWithPassphrase(temp, passphrase).use { reader ->
                reader.readAllVerified()
            }
        } finally {
            temp.delete()
        }
    }

    fun decryptBytesWithMasterKey(
        ciphertext: ByteArray,
        masterPrivateKey: HybridMasterPrivateKey
    ): ByteArray {
        val temp = File.createTempFile("sfenc_mem_", ".sfenc")
        return try {
            temp.writeBytes(ciphertext)
            SfEncRandomAccessReader.openWithMasterKey(temp, masterPrivateKey).use { reader ->
                reader.readAllVerified()
            }
        } finally {
            temp.delete()
        }
    }

    fun inspectHeader(file: File): SfEncHeader {
        if (file.length() < PREAMBLE_BYTES) {
            throw SfEncAuthenticationException("File shorter than SFENC preamble")
        }
        FileInputStream(file).use { fis ->
            val headerBytes = ByteArray(SfEncHeader.HEADER_BYTES)
            readExact(fis, headerBytes, headerBytes.size)
            return SfEncHeader.decode(headerBytes)
        }
    }

    private fun decryptReaderToFile(reader: SfEncRandomAccessReader, outputFile: File) {
        // Authenticate every single chunk before committing outputFile so failures never expose partial data
        val tempOut = File(outputFile.parentFile ?: File("."), "${outputFile.name}.decrypt.tmp")
        var success = false
        try {
            BufferedOutputStream(FileOutputStream(tempOut), reader.header.chunkPlaintextSize).use { out ->
                val totalChunks = reader.totalChunks
                for (i in 0L until totalChunks) {
                    val plainChunk = reader.readChunkVerified(i)
                    out.write(plainChunk)
                }
                out.flush()
            }
            if (outputFile.exists()) outputFile.delete()
            if (!tempOut.renameTo(outputFile)) {
                tempOut.copyTo(outputFile, overwrite = true)
                tempOut.delete()
            }
            success = true
        } finally {
            if (!success && tempOut.exists()) {
                tempOut.delete()
            }
        }
    }

    internal fun buildPassphraseSlot(
        fileKey: ByteArray,
        passphraseKey: ByteArray,
        headerBytes: ByteArray,
        random: SecureRandom
    ): ByteArray {
        val nonce = ByteArray(XCHACHA_NONCE_BYTES).also { random.nextBytes(it) }
        val aad = buildSlot1Aad(headerBytes)
        val wrapped = xChaChaEncrypt(passphraseKey, nonce, fileKey, aad)
        return nonce + wrapped
    }

    internal fun unwrapPassphraseSlot(
        slot1Bytes: ByteArray,
        passphraseKey: ByteArray,
        headerBytes: ByteArray
    ): ByteArray {
        if (slot1Bytes.size != PASSPHRASE_SLOT_BYTES) {
            throw SfEncAuthenticationException("Invalid passphrase slot length")
        }
        val nonce = slot1Bytes.copyOfRange(0, XCHACHA_NONCE_BYTES)
        val wrapped = slot1Bytes.copyOfRange(XCHACHA_NONCE_BYTES, slot1Bytes.size)
        val aad = buildSlot1Aad(headerBytes)
        return xChaChaDecrypt(passphraseKey, nonce, wrapped, aad)
    }

    internal fun buildRealPublicKeySlot(
        fileKey: ByteArray,
        masterPublicKey: HybridMasterPublicKey,
        slotIndex: Int,
        headerBytes: ByteArray,
        random: SecureRandom
    ): ByteArray {
        val encap = HybridKem.encapsulate(masterPublicKey, random)
        val nonce = ByteArray(XCHACHA_NONCE_BYTES).also { random.nextBytes(it) }
        val aad = buildPkSlotAad(slotIndex, headerBytes)
        val wrapped = xChaChaEncrypt(encap.sharedWrapKey, nonce, fileKey, aad)
        encap.sharedWrapKey.fill(0)

        val out = ByteArrayOutputStream(PK_SLOT_BYTES)
        out.write(encap.ephemeralX25519Public)
        out.write(encap.mlKemCiphertext)
        out.write(nonce)
        out.write(wrapped)
        val result = out.toByteArray()
        require(result.size == PK_SLOT_BYTES)
        return result
    }

    /**
     * Builds a cryptographically indistinguishable dummy slot by generating a disposable
     * X25519 + ML-KEM-768 keypair, running the exact same encapsulation + AEAD wrap on a
     * random 32-byte dummy key, and immediately destroying the disposable secret key.
     */
    internal fun buildDummyPublicKeySlot(
        slotIndex: Int,
        headerBytes: ByteArray,
        random: SecureRandom
    ): ByteArray {
        val disposablePair = HybridKem.generateKeyPair(random)
        val dummyFileKey = ByteArray(FILE_KEY_BYTES).also { random.nextBytes(it) }
        return try {
            buildRealPublicKeySlot(
                fileKey = dummyFileKey,
                masterPublicKey = disposablePair.publicKey,
                slotIndex = slotIndex,
                headerBytes = headerBytes,
                random = random
            )
        } finally {
            dummyFileKey.fill(0)
            disposablePair.privateKey.close()
        }
    }

    internal fun tryUnwrapPublicKeySlot(
        slotBytes: ByteArray,
        masterPrivateKey: HybridMasterPrivateKey,
        slotIndex: Int,
        headerBytes: ByteArray
    ): ByteArray? {
        if (slotBytes.size != PK_SLOT_BYTES) return null
        val xEnd = HybridKem.X25519_PUB_BYTES
        val ctEnd = xEnd + HybridKem.MLKEM768_CT_BYTES
        val nonceEnd = ctEnd + XCHACHA_NONCE_BYTES

        val ephXPub = slotBytes.copyOfRange(0, xEnd)
        val mlKemCt = slotBytes.copyOfRange(xEnd, ctEnd)
        val nonce = slotBytes.copyOfRange(ctEnd, nonceEnd)
        val wrapped = slotBytes.copyOfRange(nonceEnd, slotBytes.size)

        val wrapKey = try {
            HybridKem.decapsulate(masterPrivateKey, ephXPub, mlKemCt)
        } catch (_: Throwable) {
            return null
        }

        return try {
            val aad = buildPkSlotAad(slotIndex, headerBytes)
            xChaChaDecrypt(wrapKey, nonce, wrapped, aad)
        } catch (_: SfEncAuthenticationException) {
            null
        } finally {
            wrapKey.fill(0)
        }
    }

    internal fun deriveArgon2idKey(
        passphrase: CharArray,
        salt: ByteArray,
        config: Argon2Config
    ): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(config.memoryKiB)
            .withIterations(config.iterations)
            .withParallelism(config.parallelism)
            .build()
        val gen = Argon2BytesGenerator()
        gen.init(params)
        val out = ByteArray(FILE_KEY_BYTES)
        gen.generateBytes(passphrase, out)
        return out
    }

    internal fun xChaChaEncrypt(
        key: ByteArray,
        nonce24: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray
    ): ByteArray {
        require(key.size == FILE_KEY_BYTES)
        require(nonce24.size == XCHACHA_NONCE_BYTES)
        val cipher = XChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key), AEAD_TAG_BYTES * 8, nonce24, aad))
        val out = ByteArray(cipher.getOutputSize(plaintext.size))
        var len = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
        len += cipher.doFinal(out, len)
        return if (len == out.size) out else out.copyOf(len)
    }

    internal fun xChaChaDecrypt(
        key: ByteArray,
        nonce24: ByteArray,
        ciphertextWithTag: ByteArray,
        aad: ByteArray
    ): ByteArray {
        require(key.size == FILE_KEY_BYTES)
        require(nonce24.size == XCHACHA_NONCE_BYTES)
        if (ciphertextWithTag.size < AEAD_TAG_BYTES) {
            throw SfEncAuthenticationException("Ciphertext shorter than authentication tag")
        }
        val cipher = XChaCha20Poly1305()
        cipher.init(false, AEADParameters(KeyParameter(key), AEAD_TAG_BYTES * 8, nonce24, aad))
        val out = ByteArray(cipher.getOutputSize(ciphertextWithTag.size))
        return try {
            var len = cipher.processBytes(ciphertextWithTag, 0, ciphertextWithTag.size, out, 0)
            len += cipher.doFinal(out, len)
            if (len == out.size) out else out.copyOf(len)
        } catch (e: InvalidCipherTextException) {
            out.fill(0)
            throw SfEncAuthenticationException("AEAD authentication failed", e)
        }
    }

    internal fun deriveChunkNonce(baseNonce16: ByteArray, chunkIndex: Long): ByteArray {
        val buf = ByteBuffer.allocate(XCHACHA_NONCE_BYTES).order(ByteOrder.BIG_ENDIAN)
        buf.put(baseNonce16)
        buf.putLong(chunkIndex)
        return buf.array()
    }

    internal fun buildChunkAad(
        preambleHash: ByteArray,
        chunkIndex: Long,
        isFinal: Boolean,
        plaintextLength: Long
    ): ByteArray {
        val buf = ByteBuffer.allocate(CHUNK_AAD_PREFIX.size + preambleHash.size + 8 + 1 + 8)
            .order(ByteOrder.BIG_ENDIAN)
        buf.put(CHUNK_AAD_PREFIX)
        buf.put(preambleHash)
        buf.putLong(chunkIndex)
        buf.put(if (isFinal) 1.toByte() else 0.toByte())
        buf.putLong(plaintextLength)
        return buf.array()
    }

    internal fun buildSlot1Aad(headerBytes: ByteArray): ByteArray =
        SLOT1_AAD_PREFIX + headerBytes

    internal fun buildPkSlotAad(slotIndex: Int, headerBytes: ByteArray): ByteArray {
        val buf = ByteBuffer.allocate(PKSLOT_AAD_PREFIX.size + 4 + headerBytes.size)
            .order(ByteOrder.BIG_ENDIAN)
        buf.put(PKSLOT_AAD_PREFIX)
        buf.putInt(slotIndex)
        buf.put(headerBytes)
        return buf.array()
    }

    internal fun blake2b256(data: ByteArray): ByteArray {
        val digest = Blake2bDigest(256)
        digest.update(data, 0, data.size)
        val out = ByteArray(32)
        digest.doFinal(out, 0)
        return out
    }

    internal fun chunkCountFor(plaintextLength: Long, chunkSize: Int): Long {
        if (plaintextLength == 0L) return 1L
        return (plaintextLength + chunkSize.toLong() - 1L) / chunkSize.toLong()
    }

    internal fun expectedEncryptedFileSize(plaintextLength: Long, chunkSize: Int): Long {
        val chunks = chunkCountFor(plaintextLength, chunkSize)
        return PREAMBLE_BYTES.toLong() + plaintextLength + chunks * AEAD_TAG_BYTES.toLong()
    }

    private fun readExact(input: InputStream, buffer: ByteArray, length: Int) {
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read < 0) {
                throw SfEncAuthenticationException("Unexpected EOF while reading stream")
            }
            offset += read
        }
    }
}

/**
 * Random-access verified reader for SFENC v1 files.
 * Enables ExoPlayer / Media3 to seek and play encrypted MP4 videos directly in RAM
 * without writing any unencrypted plaintext file to storage.
 */
class SfEncRandomAccessReader private constructor(
    private val raf: RandomAccessFile,
    val header: SfEncHeader,
    private val preambleHash: ByteArray,
    private val fileKey: ByteArray
) : AutoCloseable {

    val totalChunks: Long = SfEncFileCrypto.chunkCountFor(header.plaintextLength, header.chunkPlaintextSize)
    val plaintextLength: Long get() = header.plaintextLength

    private var cachedChunkIndex: Long = -1L
    private var cachedChunkPlaintext: ByteArray = ByteArray(0)

    /**
     * Reads and authenticates [chunkIndex] from disk into RAM.
     */
    @Synchronized
    fun readChunkVerified(chunkIndex: Long): ByteArray {
        if (chunkIndex < 0L || chunkIndex >= totalChunks) {
            throw SfEncAuthenticationException("Chunk index out of bounds: $chunkIndex")
        }
        if (chunkIndex == cachedChunkIndex) {
            return cachedChunkPlaintext
        }

        val chunkPlainSize = header.chunkPlaintextSize.toLong()
        val isFinal = (chunkIndex == totalChunks - 1L)
        val expectedPlainLen = if (header.plaintextLength == 0L) {
            0
        } else if (isFinal) {
            val rem = header.plaintextLength % chunkPlainSize
            if (rem == 0L) header.chunkPlaintextSize else rem.toInt()
        } else {
            header.chunkPlaintextSize
        }

        val encryptedChunkLen = expectedPlainLen + SfEncFileCrypto.AEAD_TAG_BYTES
        val fileOffset = SfEncFileCrypto.PREAMBLE_BYTES.toLong() +
            chunkIndex * (chunkPlainSize + SfEncFileCrypto.AEAD_TAG_BYTES.toLong())

        val encryptedChunk = ByteArray(encryptedChunkLen)
        raf.seek(fileOffset)
        raf.readFully(encryptedChunk)

        val nonce = SfEncFileCrypto.deriveChunkNonce(header.bodyBaseNonce, chunkIndex)
        val aad = SfEncFileCrypto.buildChunkAad(preambleHash, chunkIndex, isFinal, header.plaintextLength)
        val plaintext = SfEncFileCrypto.xChaChaDecrypt(fileKey, nonce, encryptedChunk, aad)

        cachedChunkPlaintext.fill(0)
        cachedChunkIndex = chunkIndex
        cachedChunkPlaintext = plaintext
        return plaintext
    }

    /**
     * Reads plaintext bytes at [position] into [dest], verifying every touched chunk via XChaCha20-Poly1305.
     */
    @Synchronized
    fun readAt(position: Long, dest: ByteArray, offset: Int, length: Int): Int {
        if (position >= header.plaintextLength || length <= 0) return -1
        val toRead = min(length.toLong(), header.plaintextLength - position).toInt()
        var copied = 0
        var curPos = position
        val chunkSize = header.chunkPlaintextSize.toLong()

        while (copied < toRead) {
            val chunkIdx = curPos / chunkSize
            val inChunkOff = (curPos % chunkSize).toInt()
            val chunk = readChunkVerified(chunkIdx)
            val avail = chunk.size - inChunkOff
            val step = min(avail, toRead - copied)
            System.arraycopy(chunk, inChunkOff, dest, offset + copied, step)
            copied += step
            curPos += step
        }
        return copied
    }

    fun readAllVerified(): ByteArray {
        require(header.plaintextLength <= Int.MAX_VALUE) { "File too large for byte array" }
        val out = ByteArray(header.plaintextLength.toInt())
        var pos = 0
        for (i in 0L until totalChunks) {
            val chunk = readChunkVerified(i)
            System.arraycopy(chunk, 0, out, pos, chunk.size)
            pos += chunk.size
        }
        return out
    }

    @Synchronized
    override fun close() {
        cachedChunkPlaintext.fill(0)
        cachedChunkPlaintext = ByteArray(0)
        cachedChunkIndex = -1L
        fileKey.fill(0)
        runCatching { raf.close() }
    }

    companion object {
        fun openWithPassphrase(file: File, passphrase: CharArray): SfEncRandomAccessReader {
            val raf = RandomAccessFile(file, "r")
            try {
                val preamble = readAndValidatePreamble(raf, file.length())
                val passphraseKey = SfEncFileCrypto.deriveArgon2idKey(
                    passphrase = passphrase,
                    salt = preamble.header.salt,
                    config = preamble.header.argon2
                )
                val fileKey = try {
                    SfEncFileCrypto.unwrapPassphraseSlot(
                        slot1Bytes = preamble.slot1Bytes,
                        passphraseKey = passphraseKey,
                        headerBytes = preamble.headerBytes
                    )
                } finally {
                    passphraseKey.fill(0)
                }
                val reader = SfEncRandomAccessReader(raf, preamble.header, preamble.preambleHash, fileKey)
                // Immediately verify chunk 0 and the final chunk so tampered headers/slots/truncation fail fast
                reader.readChunkVerified(0L)
                if (reader.totalChunks > 1L) {
                    reader.readChunkVerified(reader.totalChunks - 1L)
                }
                return reader
            } catch (t: Throwable) {
                runCatching { raf.close() }
                if (t is SfEncAuthenticationException) throw t
                throw SfEncAuthenticationException("Failed to open encrypted file with passphrase", t)
            }
        }

        fun openWithMasterKey(file: File, masterPrivateKey: HybridMasterPrivateKey): SfEncRandomAccessReader {
            val raf = RandomAccessFile(file, "r")
            try {
                val preamble = readAndValidatePreamble(raf, file.length())
                var recoveredKey: ByteArray? = null
                // Try slots 2..4 in order; only the real slot passes AEAD verification
                for (slotIdx in 0 until SfEncFileCrypto.PK_SLOT_COUNT) {
                    val candidate = SfEncFileCrypto.tryUnwrapPublicKeySlot(
                        slotBytes = preamble.pkSlots[slotIdx],
                        masterPrivateKey = masterPrivateKey,
                        slotIndex = slotIdx,
                        headerBytes = preamble.headerBytes
                    )
                    if (candidate != null && recoveredKey == null) {
                        recoveredKey = candidate
                    } else {
                        candidate?.fill(0)
                    }
                }
                val fileKey = recoveredKey
                    ?: throw SfEncAuthenticationException("Master key could not unlock any key slot")
                val reader = SfEncRandomAccessReader(raf, preamble.header, preamble.preambleHash, fileKey)
                reader.readChunkVerified(0L)
                if (reader.totalChunks > 1L) {
                    reader.readChunkVerified(reader.totalChunks - 1L)
                }
                return reader
            } catch (t: Throwable) {
                runCatching { raf.close() }
                if (t is SfEncAuthenticationException) throw t
                throw SfEncAuthenticationException("Failed to open encrypted file with master key", t)
            }
        }

        private class ParsedPreamble(
            val header: SfEncHeader,
            val headerBytes: ByteArray,
            val slot1Bytes: ByteArray,
            val pkSlots: Array<ByteArray>,
            val preambleHash: ByteArray
        )

        private fun readAndValidatePreamble(raf: RandomAccessFile, fileLength: Long): ParsedPreamble {
            if (fileLength < SfEncFileCrypto.PREAMBLE_BYTES.toLong()) {
                throw SfEncAuthenticationException("Truncated SFENC file")
            }
            val preambleBytes = ByteArray(SfEncFileCrypto.PREAMBLE_BYTES)
            raf.seek(0L)
            raf.readFully(preambleBytes)

            val headerBytes = preambleBytes.copyOfRange(0, SfEncHeader.HEADER_BYTES)
            val header = SfEncHeader.decode(headerBytes)

            val expectedSize = SfEncFileCrypto.expectedEncryptedFileSize(
                header.plaintextLength,
                header.chunkPlaintextSize
            )
            if (fileLength != expectedSize) {
                throw SfEncAuthenticationException(
                    "File length mismatch (possible truncation or trailing data): actual=$fileLength expected=$expectedSize"
                )
            }

            var off = SfEncHeader.HEADER_BYTES
            val slot1Bytes = preambleBytes.copyOfRange(off, off + SfEncFileCrypto.PASSPHRASE_SLOT_BYTES)
            off += SfEncFileCrypto.PASSPHRASE_SLOT_BYTES

            val pkSlots = Array(SfEncFileCrypto.PK_SLOT_COUNT) {
                val slice = preambleBytes.copyOfRange(off, off + SfEncFileCrypto.PK_SLOT_BYTES)
                off += SfEncFileCrypto.PK_SLOT_BYTES
                slice
            }

            val preambleHash = SfEncFileCrypto.blake2b256(preambleBytes)
            return ParsedPreamble(header, headerBytes, slot1Bytes, pkSlots, preambleHash)
        }
    }
}

/**
 * One-way Argon2id verifier used optionally on-device to detect passphrase typos
 * BEFORE encrypting a new recording, without ever storing the plaintext passphrase.
 */
object PassphraseVerifier {
    private val VERIFIER_DOMAIN = "SFENC-V1-PASSPHRASE-VERIFIER".toByteArray(Charsets.US_ASCII)

    fun createVerifierToken(
        passphrase: CharArray,
        config: Argon2Config = Argon2Config(),
        random: SecureRandom = SecureRandom()
    ): String {
        val salt = ByteArray(32).also { random.nextBytes(it) }
        val derived = SfEncFileCrypto.deriveArgon2idKey(passphrase, salt, config)
        val digest = SfEncFileCrypto.blake2b256(VERIFIER_DOMAIN + derived)
        derived.fill(0)
        val b64 = Base64.getEncoder()
        return "v1:${config.memoryKiB}:${config.iterations}:${config.parallelism}:${b64.encodeToString(salt)}:${b64.encodeToString(digest)}"
    }

    fun verify(passphrase: CharArray, token: String): Boolean {
        val parts = token.split(":")
        if (parts.size != 6 || parts[0] != "v1") return false
        return runCatching {
            val config = Argon2Config(
                memoryKiB = parts[1].toInt(),
                iterations = parts[2].toInt(),
                parallelism = parts[3].toInt()
            )
            val salt = Base64.getDecoder().decode(parts[4])
            val expected = Base64.getDecoder().decode(parts[5])
            val derived = SfEncFileCrypto.deriveArgon2idKey(passphrase, salt, config)
            val actual = SfEncFileCrypto.blake2b256(VERIFIER_DOMAIN + derived)
            derived.fill(0)
            MessageDigest.isEqual(actual, expected)
        }.getOrDefault(false)
    }
}
