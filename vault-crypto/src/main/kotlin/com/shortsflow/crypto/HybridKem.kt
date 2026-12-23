package com.shortsflow.crypto

import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.generators.MLKEMKeyPairGenerator
import org.bouncycastle.crypto.generators.X25519KeyPairGenerator
import org.bouncycastle.crypto.kems.MLKEMExtractor
import org.bouncycastle.crypto.kems.MLKEMGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.MLKEMKeyGenerationParameters
import org.bouncycastle.crypto.params.MLKEMParameters
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.Base64

/**
 * Hybrid Post-Quantum Public Key combining X25519 (32 bytes) + FIPS 203 ML-KEM-768 (1184 bytes).
 * Safe to embed in the app; can only encapsulate (encrypt), never decrypt.
 */
class HybridMasterPublicKey(
    val x25519PublicBytes: ByteArray,
    val mlKem768PublicBytes: ByteArray
) {
    init {
        require(x25519PublicBytes.size == X25519_KEY_BYTES) {
            "Invalid X25519 public key size: ${x25519PublicBytes.size}"
        }
        require(mlKem768PublicBytes.size == MLKEM768_PUB_BYTES) {
            "Invalid ML-KEM-768 public key size: ${mlKem768PublicBytes.size}"
        }
    }

    fun toEncodedBytes(): ByteArray {
        val out = ByteArrayOutputStream(MAGIC_PUB.size + 4 + x25519PublicBytes.size + mlKem768PublicBytes.size)
        out.write(MAGIC_PUB)
        val lengths = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
            .putShort(x25519PublicBytes.size.toShort())
            .putShort(mlKem768PublicBytes.size.toShort())
            .array()
        out.write(lengths)
        out.write(x25519PublicBytes)
        out.write(mlKem768PublicBytes)
        return out.toByteArray()
    }

    fun toBase64(): String = Base64.getEncoder().encodeToString(toEncodedBytes())

    companion object {
        private val MAGIC_PUB = "SFPK0001".toByteArray(Charsets.US_ASCII)
        const val X25519_KEY_BYTES = 32
        const val MLKEM768_PUB_BYTES = 1184

        fun fromEncodedBytes(bytes: ByteArray): HybridMasterPublicKey {
            val expectedLen = MAGIC_PUB.size + 4 + X25519_KEY_BYTES + MLKEM768_PUB_BYTES
            require(bytes.size == expectedLen) {
                "Invalid encoded master public key length: ${bytes.size}"
            }
            for (i in MAGIC_PUB.indices) {
                require(bytes[i] == MAGIC_PUB[i]) { "Invalid master public key magic" }
            }
            val buf = ByteBuffer.wrap(bytes, MAGIC_PUB.size, 4).order(ByteOrder.BIG_ENDIAN)
            val xLen = buf.short.toInt() and 0xFFFF
            val pqLen = buf.short.toInt() and 0xFFFF
            require(xLen == X25519_KEY_BYTES && pqLen == MLKEM768_PUB_BYTES) {
                "Unexpected key lengths: x25519=$xLen mlkem768=$pqLen"
            }
            val xOff = MAGIC_PUB.size + 4
            val pqOff = xOff + xLen
            return HybridMasterPublicKey(
                x25519PublicBytes = bytes.copyOfRange(xOff, pqOff),
                mlKem768PublicBytes = bytes.copyOfRange(pqOff, pqOff + pqLen)
            )
        }

        fun fromBase64OrNull(base64: String?): HybridMasterPublicKey? {
            val trimmed = base64?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            return runCatching {
                fromEncodedBytes(Base64.getDecoder().decode(trimmed))
            }.getOrNull()
        }
    }
}

/**
 * Hybrid Post-Quantum Master Private Key (X25519 + FIPS 203 ML-KEM-768).
 * Must be kept strictly offline by the operator; never bundled into the Android app or servers.
 */
class HybridMasterPrivateKey(
    private val x25519PrivateBytes: ByteArray,
    private val mlKem768PrivateBytes: ByteArray
) : AutoCloseable {

    val x25519PublicBytes: ByteArray by lazy {
        X25519PrivateKeyParameters(x25519PrivateBytes, 0).generatePublicKey().encoded
    }

    internal fun createX25519PrivateParams(): X25519PrivateKeyParameters =
        X25519PrivateKeyParameters(x25519PrivateBytes, 0)

    internal fun createMlKemPrivateParams(): MLKEMPrivateKeyParameters =
        MLKEMPrivateKeyParameters(MLKEMParameters.ml_kem_768, mlKem768PrivateBytes)

    fun toEncodedBytes(): ByteArray {
        val out = ByteArrayOutputStream(MAGIC_PRIV.size + 4 + x25519PrivateBytes.size + mlKem768PrivateBytes.size)
        out.write(MAGIC_PRIV)
        val lengths = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
            .putShort(x25519PrivateBytes.size.toShort())
            .putShort(mlKem768PrivateBytes.size.toShort())
            .array()
        out.write(lengths)
        out.write(x25519PrivateBytes)
        out.write(mlKem768PrivateBytes)
        return out.toByteArray()
    }

    fun toBase64(): String = Base64.getEncoder().encodeToString(toEncodedBytes())

    override fun close() {
        x25519PrivateBytes.fill(0)
        mlKem768PrivateBytes.fill(0)
    }

    companion object {
        private val MAGIC_PRIV = "SFSK0001".toByteArray(Charsets.US_ASCII)

        fun fromEncodedBytes(bytes: ByteArray): HybridMasterPrivateKey {
            require(bytes.size > MAGIC_PRIV.size + 4) { "Truncated master private key" }
            for (i in MAGIC_PRIV.indices) {
                require(bytes[i] == MAGIC_PRIV[i]) { "Invalid master private key magic" }
            }
            val buf = ByteBuffer.wrap(bytes, MAGIC_PRIV.size, 4).order(ByteOrder.BIG_ENDIAN)
            val xLen = buf.short.toInt() and 0xFFFF
            val pqLen = buf.short.toInt() and 0xFFFF
            val xOff = MAGIC_PRIV.size + 4
            val pqOff = xOff + xLen
            require(bytes.size == pqOff + pqLen) { "Invalid master private key length" }
            return HybridMasterPrivateKey(
                x25519PrivateBytes = bytes.copyOfRange(xOff, pqOff),
                mlKem768PrivateBytes = bytes.copyOfRange(pqOff, pqOff + pqLen)
            )
        }

        fun fromBase64(base64: String): HybridMasterPrivateKey =
            fromEncodedBytes(Base64.getDecoder().decode(base64.trim()))
    }
}

data class HybridMasterKeyPair(
    val publicKey: HybridMasterPublicKey,
    val privateKey: HybridMasterPrivateKey
)

data class HybridEncapsulationResult(
    val ephemeralX25519Public: ByteArray,
    val mlKemCiphertext: ByteArray,
    val sharedWrapKey: ByteArray
)

/**
 * X25519 + FIPS 203 ML-KEM-768 hybrid KEM combiner using HKDF-SHA256 with transcript binding.
 */
object HybridKem {
    const val X25519_PUB_BYTES = 32
    const val MLKEM768_CT_BYTES = 1088
    const val SHARED_KEY_BYTES = 32

    private val KDF_INFO = "SFENC-V1-HYBRID-X25519-MLKEM768".toByteArray(Charsets.US_ASCII)
    private val KDF_SALT = "SFENC-V1-KEM-SALT".toByteArray(Charsets.US_ASCII)

    fun generateKeyPair(random: SecureRandom = SecureRandom()): HybridMasterKeyPair {
        val xGen = X25519KeyPairGenerator()
        xGen.init(X25519KeyGenerationParameters(random))
        val xPair: AsymmetricCipherKeyPair = xGen.generateKeyPair()
        val xPub = (xPair.public as X25519PublicKeyParameters).encoded
        val xPriv = (xPair.private as X25519PrivateKeyParameters).encoded

        val pqGen = MLKEMKeyPairGenerator()
        pqGen.init(MLKEMKeyGenerationParameters(random, MLKEMParameters.ml_kem_768))
        val pqPair: AsymmetricCipherKeyPair = pqGen.generateKeyPair()
        val pqPub = (pqPair.public as MLKEMPublicKeyParameters).encoded
        val pqPriv = (pqPair.private as MLKEMPrivateKeyParameters).encoded

        return HybridMasterKeyPair(
            publicKey = HybridMasterPublicKey(xPub, pqPub),
            privateKey = HybridMasterPrivateKey(xPriv, pqPriv)
        )
    }

    /**
     * Generates a fresh ephemeral X25519 + ML-KEM-768 encapsulation against [recipientPublicKey].
     * Combines both shared secrets and public transcript via HKDF-SHA256.
     */
    fun encapsulate(
        recipientPublicKey: HybridMasterPublicKey,
        random: SecureRandom = SecureRandom()
    ): HybridEncapsulationResult {
        // 1. Ephemeral X25519 ECDH
        val ephGen = X25519KeyPairGenerator()
        ephGen.init(X25519KeyGenerationParameters(random))
        val ephPair = ephGen.generateKeyPair()
        val ephPriv = ephPair.private as X25519PrivateKeyParameters
        val ephPubBytes = (ephPair.public as X25519PublicKeyParameters).encoded

        val recipientXPub = X25519PublicKeyParameters(recipientPublicKey.x25519PublicBytes, 0)
        val agreement = X25519Agreement()
        agreement.init(ephPriv)
        val xShared = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(recipientXPub, xShared, 0)

        // 2. ML-KEM-768 encapsulation
        val recipientPqPub = MLKEMPublicKeyParameters(
            MLKEMParameters.ml_kem_768,
            recipientPublicKey.mlKem768PublicBytes
        )
        val pqGenerator = MLKEMGenerator(random)
        val encapsulated = pqGenerator.generateEncapsulated(recipientPqPub)
        val pqCiphertext = encapsulated.encapsulation
        val pqShared = encapsulated.secret

        // 3. Mix both shared secrets + public transcript with HKDF-SHA256
        val wrapKey = combineSecrets(
            pqShared = pqShared,
            xShared = xShared,
            ephemeralX25519Pub = ephPubBytes,
            recipientX25519Pub = recipientPublicKey.x25519PublicBytes,
            pqCiphertext = pqCiphertext
        )

        xShared.fill(0)
        pqShared.fill(0)

        return HybridEncapsulationResult(
            ephemeralX25519Public = ephPubBytes,
            mlKemCiphertext = pqCiphertext,
            sharedWrapKey = wrapKey
        )
    }

    /**
     * Decapsulates a hybrid public-key slot using the operator's [recipientPrivateKey].
     * Uses ML-KEM implicit rejection so invalid ciphertexts yield a pseudorandom key without leaking structure.
     */
    fun decapsulate(
        recipientPrivateKey: HybridMasterPrivateKey,
        ephemeralX25519Public: ByteArray,
        mlKemCiphertext: ByteArray
    ): ByteArray {
        require(ephemeralX25519Public.size == X25519_PUB_BYTES) { "Invalid ephemeral X25519 pub size" }
        require(mlKemCiphertext.size == MLKEM768_CT_BYTES) { "Invalid ML-KEM-768 ciphertext size" }

        val xPriv = recipientPrivateKey.createX25519PrivateParams()
        val ephPub = X25519PublicKeyParameters(ephemeralX25519Public, 0)
        val agreement = X25519Agreement()
        agreement.init(xPriv)
        val xShared = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(ephPub, xShared, 0)

        val pqPriv = recipientPrivateKey.createMlKemPrivateParams()
        val extractor = MLKEMExtractor(pqPriv)
        val pqShared = extractor.extractSecret(mlKemCiphertext)

        val wrapKey = combineSecrets(
            pqShared = pqShared,
            xShared = xShared,
            ephemeralX25519Pub = ephemeralX25519Public,
            recipientX25519Pub = recipientPrivateKey.x25519PublicBytes,
            pqCiphertext = mlKemCiphertext
        )

        xShared.fill(0)
        pqShared.fill(0)
        runCatching { pqPriv.destroy() }

        return wrapKey
    }

    private fun combineSecrets(
        pqShared: ByteArray,
        xShared: ByteArray,
        ephemeralX25519Pub: ByteArray,
        recipientX25519Pub: ByteArray,
        pqCiphertext: ByteArray
    ): ByteArray {
        val ikm = ByteArrayOutputStream(
            pqShared.size + xShared.size + ephemeralX25519Pub.size + recipientX25519Pub.size + pqCiphertext.size
        )
        ikm.write(pqShared)
        ikm.write(xShared)
        ikm.write(ephemeralX25519Pub)
        ikm.write(recipientX25519Pub)
        ikm.write(pqCiphertext)
        val ikmBytes = ikm.toByteArray()

        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(ikmBytes, KDF_SALT, KDF_INFO))
        val out = ByteArray(SHARED_KEY_BYTES)
        hkdf.generateBytes(out, 0, out.size)
        ikmBytes.fill(0)
        return out
    }
}
