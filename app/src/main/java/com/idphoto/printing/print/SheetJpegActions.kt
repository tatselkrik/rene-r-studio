package com.idphoto.printing.print

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** A granted URI must keep referring to the same photo when another customer is processed. */
internal fun createShareJpeg(directory: File, prefix: String): File {
    check(directory.isDirectory || directory.mkdirs()) { "The share folder could not be created." }
    pruneExports(directory)
    return File.createTempFile(prefix, ".jpg", directory)
}

object SheetJpegActions {
    fun share(context: Context, jpeg: File, title: String = "Share 5 x 7 ID photo sheet") {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            jpeg,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = DirectPrinterProfile.JPEG_MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(jpeg.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, title))
    }
}

// Recent shares may still be in use by an external reader. Never recycle their paths.
internal fun pruneExports(directory: File, now: Long = System.currentTimeMillis()) {
    val hour = 3_600_000L
    var retained = 0L
    directory.listFiles()?.filter { it.isFile && it.extension == "jpg" &&
        (it.name.startsWith("job-") || it.name.startsWith("asa-") ||
            it.name.startsWith("landscape-") || it.name.startsWith("id-photo-5x7-")) }
        ?.sortedByDescending { it.lastModified() }?.forEach { file ->
            val age = now - file.lastModified()
            val size = file.length()
            if (age >= 24 * hour || (age >= hour && retained + size > 128L * 1024 * 1024)) {
                file.delete()
            } else retained += size
        }
}

internal inline fun <T> withPrintFile(cache: File, block: (File) -> T): T {
    val directory = File(cache, "jobs")
    check(directory.isDirectory || directory.mkdirs())
    val file = File.createTempFile("job-", ".jpg", directory)
    return try { block(file) } finally { file.delete() }
}
