package com.shortsflow.app.camera

import android.content.Context
import android.net.Uri
import com.shortsflow.app.BuildConfig
import com.shortsflow.app.data.local.ShortsDatabase
import com.shortsflow.app.data.local.VaultRecordingEntity
import com.shortsflow.crypto.Argon2Config
import com.shortsflow.crypto.HybridMasterPublicKey
import com.shortsflow.crypto.SfEncFileCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Manages app-private encrypted recordings (.sfenc) inside internal filesDir/vault/.
 * Files stored here are hidden from system MediaStore / Google Photos galleries.
 */
class VaultRepository(private val context: Context) {

    val database: ShortsDatabase
        get() = ShortsDatabase.getInstance(context)

    private val vaultDir: File
        get() = File(context.filesDir, "vault").apply {
            if (!exists()) mkdirs()
            val nomedia = File(this, ".nomedia")
            if (!nomedia.exists()) runCatching { nomedia.createNewFile() }
        }

    private val tempRecordDir: File
        get() = File(context.cacheDir, "rec_tmp").apply {
            if (!exists()) mkdirs()
        }

    val masterPublicKey: HybridMasterPublicKey? by lazy {
        HybridMasterPublicKey.fromBase64OrNull(BuildConfig.RECOVERY_MASTER_PUBLIC_KEY_B64)
    }

    fun createTempRecordingFile(): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(tempRecordDir, "tmp_$stamp.mp4")
    }

    suspend fun encryptAndSaveRecording(
        tempPlainMp4: File,
        passphrase: CharArray,
        quality: com.shortsflow.app.camera.CameraQuality? = null
    ): VaultRecordingItem = withContext(Dispatchers.IO) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(vaultDir, "rec_$stamp.sfenc")
        try {
            SfEncFileCrypto.encryptFile(
                inputFile = tempPlainMp4,
                outputFile = outFile,
                passphrase = passphrase,
                masterPublicKey = masterPublicKey,
                argon2Config = Argon2Config()
            )
            val item = VaultRecordingItem(
                fileName = outFile.name,
                filePath = outFile.absolutePath,
                sizeBytes = outFile.length(),
                lastModifiedMs = outFile.lastModified()
            )
            val entity = VaultRecordingEntity.fromVaultRecordingItem(item, quality ?: com.shortsflow.app.camera.CameraQuality.P720)
            database.vaultRecordingDao().upsert(entity)
            item
        } finally {
            secureDelete(tempPlainMp4)
        }
    }

    suspend fun listRecordings(): List<VaultRecordingItem> = withContext(Dispatchers.IO) {
        vaultDir.listFiles { file -> file.isFile && file.name.endsWith(".sfenc") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                VaultRecordingItem(
                    fileName = file.name,
                    filePath = file.absolutePath,
                    sizeBytes = file.length(),
                    lastModifiedMs = file.lastModified()
                )
            }
            ?: emptyList()
    }

    suspend fun deleteRecording(filePath: String): Boolean = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists()) return@withContext false
        secureDelete(file)
        database.vaultRecordingDao().deleteByFilePath(filePath)
        true
    }

    /**
     * Explicitly exports a decrypted MP4 to a user-selected Document URI (manual backup only).
     */
    suspend fun exportDecryptedToUri(
        encryptedFile: File,
        destinationUri: Uri,
        passphrase: CharArray
    ) = withContext(Dispatchers.IO) {
        val tempExport = File(tempRecordDir, "export_${System.currentTimeMillis()}.mp4")
        try {
            SfEncFileCrypto.decryptFileWithPassphrase(
                inputFile = encryptedFile,
                outputFile = tempExport,
                passphrase = passphrase
            )
            context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                tempExport.inputStream().use { input ->
                    input.copyTo(out)
                }
                out.flush()
            } ?: error("出力先ファイルを開けませんでした")
        } finally {
            secureDelete(tempExport)
        }
    }

    fun cleanupLeftoverTempFiles() {
        tempRecordDir.listFiles()?.forEach { file ->
            secureDelete(file)
        }
    }

    private fun secureDelete(file: File) {
        if (!file.exists()) return
        runCatching {
            val len = file.length()
            if (len > 0 && len <= 128L * 1024L * 1024L) {
                RandomAccessFile(file, "rws").use { raf ->
                    val zeros = ByteArray(65_536)
                    var remaining = len
                    raf.seek(0L)
                    while (remaining > 0L) {
                        val step = minOf(remaining, zeros.size.toLong()).toInt()
                        raf.write(zeros, 0, step)
                        remaining -= step
                    }
                }
            }
        }
        file.delete()
    }
}
