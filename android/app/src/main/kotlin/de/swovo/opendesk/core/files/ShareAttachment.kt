package de.swovo.opendesk.core.files

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider

/**
 * A saved attachment handed to another app: `ACTION_SEND` through the system chooser, with a read grant on a
 * `FileProvider` URI and the type this app decided ([AttachmentPolicy.shareType]). Nothing is opened by an
 * activity chosen from the file's own claims: there is no `ACTION_VIEW` for attachments.
 */
object ShareAttachment {
    fun authority(context: Context) = context.packageName + ".files"

    fun intent(context: Context, saved: SavedAttachment, uriFor: (File: java.io.File, name: String) -> Uri = { f, n -> FileProvider.getUriForFile(context, authority(context), f, n) }): Intent {
        val uri = uriFor(saved.file, saved.displayName)
        val send = Intent(Intent.ACTION_SEND)
            .setType(AttachmentPolicy.shareType(saved.safe))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(saved.displayName, uri)
        return Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
