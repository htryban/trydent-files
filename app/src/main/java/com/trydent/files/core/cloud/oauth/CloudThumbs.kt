package com.trydent.files.core.cloud.oauth

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import coil3.size.pxOrElse
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsException
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File

/** A thumbnail of a cloud file for Coil; [version] changes with the file so old ones aren't reused. */
data class CloudThumb(val fsId: String, val path: String, val version: Long)

/** A file system that can make thumbnails (Dropbox, OneDrive). */
interface CloudThumbSource {
    suspend fun thumbnail(t: CloudThumb, px: Int): File
}

class CloudThumbFetcher(private val thumb: CloudThumb, private val options: Options, private val fss: FileSystems) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val fs = fss.find(thumb.fsId) as? CloudThumbSource ?: throw FsException("Account not connected")
        val px = maxOf(options.size.width.pxOrElse { 512 }, options.size.height.pxOrElse { 512 })
        return SourceFetchResult(ImageSource(fs.thumbnail(thumb, px).toOkioPath(), FileSystem.SYSTEM), null, DataSource.DISK)
    }

    class Factory(private val fss: () -> FileSystems) : Fetcher.Factory<CloudThumb> {
        override fun create(data: CloudThumb, options: Options, imageLoader: ImageLoader): Fetcher = CloudThumbFetcher(data, options, fss())
    }
}

class CloudThumbKeyer : Keyer<CloudThumb> {
    override fun key(data: CloudThumb, options: Options) = "cloud:${data.fsId}:${data.path}:${data.version}"
}

/** Cache file name for a thumbnail. */
fun CloudThumb.cacheName(size: Int): String {
    val h = java.security.MessageDigest.getInstance("SHA-1").digest("$fsId\u0000$path".toByteArray()).joinToString("") { "%02x".format(it) }
    return "$h-$version-$size"
}
