package de.swovo.opendesk.core.files

import android.content.ContentResolver
import android.provider.OpenableColumns
import androidx.core.net.toUri
import java.io.IOException
import java.io.InputStream

/** Files the person picked, read through the system's content resolver: the name and size they say, and the bytes. */
class ContentResolverSource(private val resolver: ContentResolver) : AttachmentSource {
    /** Only what the system's picker hands over (`content:`): a `file:` or any other address the picked app returned is never read. */
    private fun contentUri(uri: String): android.net.Uri? = uri.toUri().takeIf { it.scheme == "content" }

    private fun column(uri: String, name: String): String? {
        val target = contentUri(uri) ?: return null
        return resolver.query(target, arrayOf(name), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }

    override fun name(uri: String): String = column(uri, OpenableColumns.DISPLAY_NAME) ?: "file"
    override fun size(uri: String): Long? = column(uri, OpenableColumns.SIZE)?.toLongOrNull()
    override fun open(uri: String): InputStream = (contentUri(uri)?.let { resolver.openInputStream(it) }) ?: throw IOException("no stream")
}
