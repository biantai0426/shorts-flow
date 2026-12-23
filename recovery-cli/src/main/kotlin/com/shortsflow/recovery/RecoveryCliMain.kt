package com.shortsflow.recovery

import com.shortsflow.crypto.HybridKem
import com.shortsflow.crypto.HybridMasterPrivateKey
import com.shortsflow.crypto.HybridMasterPublicKey
import com.shortsflow.crypto.SfEncFileCrypto
import java.io.File
import kotlin.system.exitProcess

/**
 * Offline operator tool for SFENC v1 hybrid post-quantum keys & recovery.
 *
 * Usage:
 *   keygen <out-public.b64> <out-private.b64>
 *   decrypt-master <private.b64> <input.sfenc> <output-file>
 *   decrypt-pass <passphrase> <input.sfenc> <output-file>
 *   inspect <input.sfenc>
 */
fun main(args: Array<String>) {
    if (args.isEmpty()) {
        printUsage()
        exitProcess(1)
    }

    when (args[0]) {
        "keygen" -> {
            if (args.size != 3) {
                println("Usage: keygen <out-public.b64> <out-private.b64>")
                exitProcess(1)
            }
            val pubFile = File(args[1])
            val privFile = File(args[2])
            val keyPair = HybridKem.generateKeyPair()
            try {
                val pubB64 = keyPair.publicKey.toBase64()
                val privB64 = keyPair.privateKey.toBase64()
                pubFile.parentFile?.mkdirs()
                privFile.parentFile?.mkdirs()
                pubFile.writeText(pubB64 + "\n")
                privFile.writeText(privB64 + "\n")
                println("Generated X25519 + ML-KEM-768 master keypair.")
                println("  Public key  -> ${pubFile.absolutePath} (safe to set as RECOVERY_MASTER_PUBLIC_KEY_B64)")
                println("  Private key -> ${privFile.absolutePath} (KEEP STRICTLY OFFLINE!)")
            } finally {
                keyPair.privateKey.close()
            }
        }

        "decrypt-master" -> {
            if (args.size != 4) {
                println("Usage: decrypt-master <private.b64> <input.sfenc> <output-file>")
                exitProcess(1)
            }
            val privKey = HybridMasterPrivateKey.fromBase64(File(args[1]).readText())
            try {
                SfEncFileCrypto.decryptFileWithMasterKey(
                    inputFile = File(args[2]),
                    outputFile = File(args[3]),
                    masterPrivateKey = privKey
                )
                println("Recovered successfully using master private key -> ${args[3]}")
            } finally {
                privKey.close()
            }
        }

        "decrypt-pass" -> {
            if (args.size != 4) {
                println("Usage: decrypt-pass <passphrase> <input.sfenc> <output-file>")
                exitProcess(1)
            }
            val passChars = args[1].toCharArray()
            try {
                SfEncFileCrypto.decryptFileWithPassphrase(
                    inputFile = File(args[2]),
                    outputFile = File(args[3]),
                    passphrase = passChars
                )
                println("Decrypted successfully using passphrase -> ${args[3]}")
            } finally {
                passChars.fill('\u0000')
            }
        }

        "inspect" -> {
            if (args.size != 2) {
                println("Usage: inspect <input.sfenc>")
                exitProcess(1)
            }
            val file = File(args[1])
            val header = SfEncFileCrypto.inspectHeader(file)
            println("SFENC Header:")
            println("  Version:         ${header.version}")
            println("  Suite:           ${header.suiteId} (XChaCha20-Poly1305 + Argon2id + X25519+ML-KEM-768)")
            println("  Argon2id:        memory=${header.argon2.memoryKiB} KiB, iterations=${header.argon2.iterations}, parallelism=${header.argon2.parallelism}")
            println("  Chunk size:      ${header.chunkPlaintextSize} bytes")
            println("  Plaintext size:  ${header.plaintextLength} bytes")
            println("  File size:       ${file.length()} bytes")
            println("  Key slots:       4 (1 passphrase + 3 uniform hybrid PK slots; master key presence intentionally concealed)")
        }

        "verify-pub" -> {
            if (args.size != 2) {
                println("Usage: verify-pub <public.b64>")
                exitProcess(1)
            }
            val pub = HybridMasterPublicKey.fromBase64OrNull(File(args[1]).readText())
            if (pub == null) {
                println("Invalid public key")
                exitProcess(2)
            }
            println("Valid X25519 + ML-KEM-768 public key (${pub.toEncodedBytes().size} bytes).")
        }

        else -> {
            printUsage()
            exitProcess(1)
        }
    }
}

private fun printUsage() {
    println(
        """
        ShortsFlow SFENC v1 Offline Recovery CLI
        Commands:
          keygen <out-public.b64> <out-private.b64>
          decrypt-master <private.b64> <input.sfenc> <output-file>
          decrypt-pass <passphrase> <input.sfenc> <output-file>
          inspect <input.sfenc>
          verify-pub <public.b64>
        """.trimIndent()
    )
}
