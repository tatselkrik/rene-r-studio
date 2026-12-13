package com.idphoto.printing.image

import android.content.ContentValues
import android.content.ContentUris
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Save the untouched camera JPEG, including its orientation, to Downloads before editing it. */
object GalleryPhotoStore {
    const val LOCATION = "Downloads"

    private val saves = Mutex()

    // A previous activity may finish the write after its UI was destroyed. Serialize
    // retries and reuse only a completed copy of our unique camera file.
    suspend fun save(context: Context, source: File): Uri =
        withContext(Dispatchers.IO + NonCancellable) {
            saves.withLock { publish(context.applicationContext, source) }
        }

    private fun publish(context: Context, source: File): Uri {
        require(source.isFile && source.length() > 0) { "The camera photo is unavailable." }
        return if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val existing = resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ? " +
                    "AND ${MediaStore.MediaColumns.IS_PENDING} = 0 AND ${MediaStore.MediaColumns.SIZE} = ? " +
                    "AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?",
                arrayOf(source.name, "${Environment.DIRECTORY_DOWNLOADS}/", source.length().toString(), context.packageName),
                null)?.use { cursor ->
                if (cursor.moveToFirst()) ContentUris.withAppendedId(collection, cursor.getLong(0)) else null
            }
            if (existing != null) return existing
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) {
                "Downloads could not be opened."
            }
            try {
                requireNotNull(resolver.openOutputStream(uri, "w")).use { output ->
                    source.inputStream().use { it.copyTo(output) }
                }
                check(resolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null) == 1) { "The saved photo could not be made visible in the gallery." }
                uri
            } catch (error: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw error
            }
        } else {
            @Suppress("DEPRECATION")
            val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            check(directory.isDirectory || directory.mkdirs()) { "Downloads could not be created." }
            val destination = File(directory, source.name)
            if (destination.isFile && destination.length() == source.length() &&
                destination.inputStream().buffered().use { a -> source.inputStream().buffered().use { b ->
                    val left = ByteArray(65536)
                    val right = ByteArray(65536)
                    var equal = true
                    while (equal) {
                        val count = a.read(left)
                        if (count != b.read(right)) equal = false
                        else if (count < 0) break
                        else equal = left.contentEquals(right)
                    }
                    equal
                } }) return Uri.fromFile(destination)
            // A unique camera filename prevents replacing an earlier original.
            check(destination.createNewFile()) { "A photo with this name already exists." }
            try {
                source.inputStream().use { input -> destination.outputStream().use { input.copyTo(it) } }
                MediaScannerConnection.scanFile(context, arrayOf(destination.path), arrayOf("image/jpeg"), null)
                Uri.fromFile(destination)
            } catch (error: Exception) {
                destination.delete()
                throw error
            }
        }
    }
}
