package com.idphoto.printing.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts

/** Select one image, starting beside newly saved camera originals rather than a stale gallery folder. */
class OpenPhotoContract : ActivityResultContract<Unit, Uri?>() {
    private val documents = ActivityResultContracts.OpenDocument()

    override fun createIntent(context: Context, input: Unit): Intent =
        documents.createIntent(context, arrayOf("image/*")).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri("com.android.providers.downloads.documents", "downloads"))
            }
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        documents.parseResult(resultCode, intent)
}
