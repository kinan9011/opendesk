package de.swovo.opendesk.core.files

import de.swovo.opendesk.core.model.Attachment
import de.swovo.opendesk.core.net.ApiClient
import java.io.InputStream
import java.util.UUID

/** Where a picked file comes from: the content resolver in the app, a fake in tests. */
interface AttachmentSource {
    fun name(uri: String): String
    fun size(uri: String): Long?
    fun open(uri: String): InputStream
}

sealed interface UploadResult {
    data class Done(val attachment: Attachment) : UploadResult
    data class Refused(val reason: Reason) : UploadResult
    enum class Reason(val message: String) {
        TooLarge("This file is too large. Files can be up to 25 MB."),
        TooMany("A message can have up to 20 files."),
        Executable("This kind of file can't be sent."),
        Unreadable("This file couldn't be read."),
    }
}

/**
 * Uploads a picked file (`POST /v1/attachments`). Everything is judged before a byte leaves the phone: size (at most 25 MB, 20
 * files and 25 MB in all per message), programs by name and by their first bytes, and the name is cleaned. The part's type is
 * always opaque. One call per upload, each with its own `Idempotency-Key`.
 */
class AttachmentUploader(private val api: ApiClient, private val source: AttachmentSource, private val newKey: () -> String = { UUID.randomUUID().toString() }) {
    suspend fun upload(uri: String, alreadyAttached: Int, totalSoFar: Long): UploadResult {
        val name = source.name(uri)
        val bytes = try {
            source.open(uri).use { readLimited(it) } ?: return UploadResult.Refused(UploadResult.Reason.TooLarge)
        } catch (_: java.io.IOException) {
            return UploadResult.Refused(UploadResult.Reason.Unreadable)
        }
        val declared = source.size(uri)
        if (declared != null && declared > AttachmentPolicy.MAX_BYTES) return UploadResult.Refused(UploadResult.Reason.TooLarge)
        val head = bytes.copyOf(minOf(bytes.size, AttachmentPolicy.HEAD_BYTES))
        return when (val verdict = AttachmentPolicy.checkUpload(name, bytes.size.toLong(), head, alreadyAttached, totalSoFar)) {
            is AttachmentPolicy.Upload.Ok -> UploadResult.Done(api.upload("v1/attachments", verdict.name, bytes, Attachment.serializer(), newKey()))
            AttachmentPolicy.Upload.TooLarge -> UploadResult.Refused(UploadResult.Reason.TooLarge)
            AttachmentPolicy.Upload.TooMany -> UploadResult.Refused(UploadResult.Reason.TooMany)
            AttachmentPolicy.Upload.Executable -> UploadResult.Refused(UploadResult.Reason.Executable)
        }
    }

    /** The bytes, or null when there are more than the limit: the stream is not read past it. */
    private fun readLimited(stream: InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > AttachmentPolicy.MAX_BYTES) return null
        }
        return out.toByteArray()
    }
}
