@file:OptIn(UnstableApi::class)

package com.trydent.files.core.video

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import com.trydent.files.core.vfs.FileSystems
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException

/**
 * Streams a file through the FileSystem interface (SMB, SFTP, Drive, root), starting wherever
 * ExoPlayer seeks to. Runs on the player's loading thread, so waiting here shows as buffering.
 */
class FsDataSource(private val fileSystems: FileSystems) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var input: InputStream? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var started = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val location = StreamUri.location(dataSpec.uri) ?: throw IOException("Unknown file")
        val size = StreamUri.size(dataSpec.uri)
        if (size > 0 && dataSpec.position >= size) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        input = try {
            runBlocking { fileSystems[location].openInput(location.path, dataSpec.position) }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e.message ?: "Couldn't read the file", e)
        }
        remaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            size > 0 -> size - dataSpec.position
            else -> C.LENGTH_UNSET.toLong()
        }
        started = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val want = if (remaining == C.LENGTH_UNSET.toLong()) length else minOf(remaining, length.toLong()).toInt()
        val n = input!!.read(buffer, offset, want)
        if (n < 0) return C.RESULT_END_OF_INPUT
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            input?.close()
        } finally {
            input = null
            uri = null
            if (started) {
                started = false
                transferEnded()
            }
        }
    }
}

/** Our streaming source for [StreamUri]s, the stock one (files, http) for everything else. */
class VideoDataSourceFactory(context: Context, private val fileSystems: FileSystems) : DataSource.Factory {
    private val stock = DefaultDataSource.Factory(context)

    override fun createDataSource(): DataSource = object : DataSource {
        private val own = FsDataSource(fileSystems)
        private val other = stock.createDataSource()
        private var active: DataSource? = null

        override fun addTransferListener(listener: TransferListener) {
            own.addTransferListener(listener)
            other.addTransferListener(listener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val source = if (dataSpec.uri.scheme == StreamUri.SCHEME) own else other
            active = source
            return source.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = active!!.read(buffer, offset, length)
        override fun getUri(): Uri? = active?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()
        override fun close() {
            try { active?.close() } finally { active = null }
        }
    }
}
