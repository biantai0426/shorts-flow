package com.shortsflow.app.camera

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.shortsflow.crypto.SfEncRandomAccessReader
import java.io.File
import java.io.IOException
import kotlin.math.min

/**
 * Custom Media3 DataSource that decrypts SFENC v1 files on-the-fly in RAM with O(1) chunk seeking.
 * Never writes decrypted plaintext video back to device storage during playback.
 *
 * Uses a shared [Factory]-scoped [SfEncRandomAccessReader] so Argon2id key derivation runs only
 * ONCE per playback session instead of on every MP4 moov probe or ExoPlayer seek.
 */
@OptIn(UnstableApi::class)
class SfEncDataSource(
    private val readerProvider: () -> SfEncRandomAccessReader
) : BaseDataSource(/* isNetwork = */ false) {

    private var reader: SfEncRandomAccessReader? = null
    private var currentUri: Uri? = null
    private var currentPosition: Long = 0L
    private var bytesRemaining: Long = 0L
    private var opened: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        transferInitializing(dataSpec)

        val sharedReader = try {
            readerProvider()
        } catch (t: Throwable) {
            throw IOException("暗号化動画の復号・認証に失敗しました: ${t.message}", t)
        }

        reader = sharedReader
        val totalLength = sharedReader.plaintextLength
        if (dataSpec.position > totalLength) {
            close()
            throw IOException("Seek position beyond EOF: ${dataSpec.position} > $totalLength")
        }

        currentPosition = dataSpec.position
        val available = totalLength - currentPosition
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            min(available, dataSpec.length)
        } else {
            available
        }

        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val activeReader = reader ?: return C.RESULT_END_OF_INPUT
        val toRead = min(bytesRemaining, length.toLong()).toInt()
        val read = try {
            activeReader.readAt(currentPosition, buffer, offset, toRead)
        } catch (t: Throwable) {
            throw IOException("チャンク復号・認証エラー: ${t.message}", t)
        }

        if (read <= 0) return C.RESULT_END_OF_INPUT
        currentPosition += read
        bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        reader = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(
        private val encryptedFile: File,
        private val passphraseProvider: () -> CharArray
    ) : DataSource.Factory, AutoCloseable {

        private val lock = Any()
        private var cachedReader: SfEncRandomAccessReader? = null
        private var closed: Boolean = false

        private fun getOrOpenReader(): SfEncRandomAccessReader {
            synchronized(lock) {
                if (closed) {
                    throw IOException("Playback session closed")
                }
                cachedReader?.let { return it }
                val passCopy = passphraseProvider().copyOf()
                val openedReader = try {
                    SfEncRandomAccessReader.openWithPassphrase(encryptedFile, passCopy)
                } finally {
                    passCopy.fill('\u0000')
                }
                cachedReader = openedReader
                return openedReader
            }
        }

        override fun createDataSource(): DataSource = SfEncDataSource(::getOrOpenReader)

        override fun close() {
            synchronized(lock) {
                closed = true
                cachedReader?.close()
                cachedReader = null
            }
        }
    }
}
