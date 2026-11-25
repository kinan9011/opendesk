package de.swovo.opendesk.core.files

import de.swovo.opendesk.core.instance.InstanceUrl
import de.swovo.opendesk.core.model.Attachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/** Why a file was not saved; the message is fixed text, never the file's name or any server text. */
class AttachmentRefused(val reason: Reason) : IOException(reason.message) {
    enum class Reason(val message: String) {
        Executable("This kind of file can't be saved or shared from here."),
        TooLarge("This file is too large."),
        Unavailable("This file isn't available."),
    }
}

class SavedAttachment(val file: File, val displayName: String, val safe: AttachmentPolicy.Safe)

/**
 * Attachments saved for sharing: one folder per attachment id under the app's cache, the file named by
 * [AttachmentPolicy.cleanFilename]. The link must point at the instance's own `/v1/attachments/` (it is
 * signed, so no token rides along: no `Authorization` is ever sent), redirects are limited and checked, the
 * stream is cut at [AttachmentPolicy.MAX_BYTES], and a program is deleted as soon as its first bytes show it.
 */
class AttachmentFiles(private val baseDir: File, private val http: OkHttpClient, private val apiOrigin: () -> HttpUrl?) {
    /** One download of a given file at a time: two taps, or two screens, never write the same folder together. */
    private val locks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

    suspend fun download(attachment: Attachment): SavedAttachment {
        if (!ID.matches(attachment.id)) throw AttachmentRefused(AttachmentRefused.Reason.Unavailable)
        return locks.getOrPut(attachment.id) { kotlinx.coroutines.sync.Mutex() }.withLock { downloadLocked(attachment) }
    }

    private suspend fun downloadLocked(attachment: Attachment): SavedAttachment = withContext(Dispatchers.IO) {
        if (!ID.matches(attachment.id)) throw AttachmentRefused(AttachmentRefused.Reason.Unavailable)
        val origin = apiOrigin() ?: throw AttachmentRefused(AttachmentRefused.Reason.Unavailable)
        val start = resolve(attachment.url, origin) ?: throw AttachmentRefused(AttachmentRefused.Reason.Unavailable)
        val name = AttachmentPolicy.cleanFilename(attachment.filename)
        val folder = File(baseDir, attachment.id)
        val target = File(folder, name)
        val base = baseDir.canonicalFile
        if (!target.canonicalFile.path.startsWith(base.path + File.separator)) throw AttachmentRefused(AttachmentRefused.Reason.Unavailable)
        folder.mkdirs()
        // A temporary file of its own: nothing else ever writes the same name.
        val part = File(folder, ".part-" + java.util.UUID.randomUUID())
        try {
            val head = fetch(start, origin, part)
            if (AttachmentPolicy.isExecutable(head, name)) throw AttachmentRefused(AttachmentRefused.Reason.Executable)
            if (!part.renameTo(target)) throw AttachmentRefused(AttachmentRefused.Reason.Unavailable)
            SavedAttachment(target, name, AttachmentPolicy.safeType(attachment.contentType, head, name))
        } finally {
            part.delete()
        }
    }

    private fun fetch(first: HttpUrl, origin: HttpUrl, into: File): ByteArray {
        var url = first
        repeat(MAX_REDIRECTS + 1) {
            val request = Request.Builder().url(url).get().build()
            http.newCall(request).execute().use { response ->
                if (response.isRedirect) {
                    val next = response.header("Location")?.let { response.request.url.resolve(it) }
                    if (next == null || !allowed(next, origin)) throw AttachmentRefused(AttachmentRefused.Reason.Unavailable)
                    url = next
                    return@use
                }
                if (response.code != 200) throw AttachmentRefused(AttachmentRefused.Reason.Unavailable)
                if (response.body.contentLength() > AttachmentPolicy.MAX_BYTES) throw AttachmentRefused(AttachmentRefused.Reason.TooLarge)
                return copy(response.body.byteStream(), into)
            }
        }
        throw AttachmentRefused(AttachmentRefused.Reason.Unavailable)
    }

    private fun copy(stream: java.io.InputStream, into: File): ByteArray {
        val head = java.io.ByteArrayOutputStream()
        var total = 0L
        into.outputStream().use { out ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                total += n
                if (total > AttachmentPolicy.MAX_BYTES) throw AttachmentRefused(AttachmentRefused.Reason.TooLarge)
                if (head.size() < AttachmentPolicy.HEAD_BYTES) head.write(buffer, 0, minOf(n, AttachmentPolicy.HEAD_BYTES - head.size()))
                out.write(buffer, 0, n)
            }
        }
        return head.toByteArray()
    }

    /** The instance's own attachment path; a redirect may also leave for a public https host (a storage link). */
    private fun allowed(url: HttpUrl, origin: HttpUrl): Boolean {
        if (sameOrigin(url, origin)) return true
        return url.isHttps && !InstanceUrl.isNonPublicHost(url.host) && url.username.isEmpty() && url.password.isEmpty()
    }

    fun wipe() { baseDir.deleteRecursively() }

    companion object {
        const val MAX_REDIRECTS = 2
        private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")

        fun sameOrigin(a: HttpUrl, b: HttpUrl) = a.scheme == b.scheme && a.host == b.host && a.port == b.port

        /** The instance's own signed attachment paths: ticket files and Collab mail files. */
        private val PREFIXES = listOf("/v1/attachments/", "/v1/collab/attachments/")

        /** A relative or absolute attachment link, only when it is the instance's own `/v1/attachments/` or `/v1/collab/attachments/`. */
        fun resolve(link: String, origin: HttpUrl): HttpUrl? {
            val url = origin.resolve(link) ?: return null
            if (!sameOrigin(url, origin) || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
            return url.takeIf { u -> PREFIXES.any { u.encodedPath.startsWith(it) } }
        }
    }
}
