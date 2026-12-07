package com.trydent.files.core.cloud.drive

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

/** Loads [DriveThumb]s for Coil through the account's [DriveFileSystem] (signed request, disk cache). */
class DriveThumbFetcher(private val thumb: DriveThumb, private val options: Options, private val fss: FileSystems) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val fs = fss.find(thumb.fsId) as? DriveFileSystem ?: throw FsException("Drive account not connected")
        val px = maxOf(options.size.width.pxOrElse { 512 }, options.size.height.pxOrElse { 512 })
        val file = fs.thumbnail(thumb, px)
        return SourceFetchResult(ImageSource(file.toOkioPath(), FileSystem.SYSTEM), null, DataSource.DISK)
    }

    class Factory(private val fss: () -> FileSystems) : Fetcher.Factory<DriveThumb> {
        override fun create(data: DriveThumb, options: Options, imageLoader: ImageLoader): Fetcher =
            DriveThumbFetcher(data, options, fss())
    }
}

/** Memory-cache key: the file and its version (the link changes every few hours, the picture doesn't). */
class DriveThumbKeyer : Keyer<DriveThumb> {
    override fun key(data: DriveThumb, options: Options) = "drive:${data.fileId}:${data.version}"
}
