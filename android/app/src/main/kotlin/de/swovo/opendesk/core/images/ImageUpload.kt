package de.swovo.opendesk.core.images

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * A logo or favicon chosen from the picker, made ready to upload to a brand (`PUT /v1/brands/{id}/images/{slot}`, which the server fits WHOLE on a transparent square: `images/process.go` `Contain`, so nothing is
 * cropped here, unlike a person's photo in [AvatarImage]). The steps, in this order, are the bounds a hostile or huge file meets: the read is capped at 25 MB; the first bytes must be a PNG, JPEG, GIF or WebP;
 * the SIZE in the header is read before a single pixel is allocated and a picture above 8192 pixels on a side or 50 million pixels is refused (a decompression bomb never decodes); the rest is decoded straight at its final
 * size, scaled so the longer side is at most 1024 (never below 16 on the shorter side, the server's minimum, and never above the server's 4096 and 16 megapixels), and WRITTEN AGAIN: a PNG when a pixel of the picture is
 * transparent, else a JPEG, so no location, camera or other metadata block of the original goes with it. At most 5 MB, else a smaller size is tried and then it is refused. Bytes in memory only: nothing is written to a file.
 */
object ImageUpload {
    const val MAX_SIDE_IN = 8192
    const val MAX_PIXELS_IN = 50_000_000L
    const val SIDE_OUT = 1024
    const val MIN_SIDE = 16
    const val MAX_SIDE_SERVER = 4096
    const val MAX_PIXELS_SERVER = 16L shl 20
    const val MAX_BYTES = 5 * 1024 * 1024
    private const val QUALITY = 86
    private val STEPS = intArrayOf(SIDE_OUT, 768, 512)

    enum class Reason { NotAnImage, TooLarge, BadShape, TooManyBytes, FileTooBig }

    sealed interface Outcome {
        /** [png]: the bytes are a PNG (the picture has transparency), else a JPEG. */
        class Ready(val bytes: ByteArray, val png: Boolean) : Outcome
        class Refused(val reason: Reason) : Outcome
    }

    private class Refusal(val reason: Reason) : IOException(reason.name)

    /** What the person is told: the server's own words where the server has the same rule. */
    fun line(reason: Reason): String = when (reason) {
        Reason.NotAnImage -> "That image can't be used. Pick a PNG, JPEG, GIF or WebP image."
        Reason.TooLarge -> "That picture is too large. Pick one up to $MAX_SIDE_IN pixels on each side and 50 million pixels in all."
        Reason.BadShape -> "Pictures must be at least $MIN_SIDE pixels on each side, and not extremely wide or tall."
        Reason.TooManyBytes -> "Pictures can be at most 5 MB."
        Reason.FileTooBig -> "That file is too large. Pick one up to 25 MB."
    }

    /** Reads at most [AvatarImage.MAX_READ] bytes of [uri] and prepares them; a file that cannot be read is not an image. */
    /** [prepare] on the IO dispatcher: the read, up to three decodes and the write never run on the caller's (the main) thread. */
    suspend fun prepareAsync(resolver: ContentResolver, uri: Uri): Outcome = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { prepare(resolver, uri) }

    fun prepare(resolver: ContentResolver, uri: Uri): Outcome = try {
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n); if (out.size() > AvatarImage.MAX_READ) return Outcome.Refused(Reason.FileTooBig) }
            out.toByteArray()
        }
        if (bytes == null) Outcome.Refused(Reason.NotAnImage) else prepare(bytes)
    } catch (_: IOException) { Outcome.Refused(Reason.NotAnImage) } catch (_: SecurityException) { Outcome.Refused(Reason.NotAnImage) } catch (_: RuntimeException) { Outcome.Refused(Reason.NotAnImage) }

    fun prepare(bytes: ByteArray): Outcome {
        if (bytes.size > AvatarImage.MAX_READ) return Outcome.Refused(Reason.FileTooBig)
        if (!AvatarImage.looksLikeAnImage(bytes)) return Outcome.Refused(Reason.NotAnImage)
        var result: Outcome = Outcome.Refused(Reason.TooManyBytes)
        for (side in STEPS) {
            val decoded = decodeAt(bytes, side)
            if (decoded is Decoded.Refused) return Outcome.Refused(decoded.reason)
            val bitmap = (decoded as Decoded.Picture).bitmap
            val png = hasTransparency(bitmap)
            val out = ByteArrayOutputStream().also { bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, if (png) 100 else QUALITY, it) }.toByteArray()
            bitmap.recycle()
            if (out.isNotEmpty() && out.size <= MAX_BYTES) { result = Outcome.Ready(out, png); break }
        }
        return result
    }

    /** True when some pixel is not fully opaque (a logo with a transparent background): such a picture stays a PNG; anything else is written as a JPEG. Read row by row, so memory stays one row. */
    private fun hasTransparency(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha() && bitmap.config != Bitmap.Config.ARGB_8888) return false
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            for (p in row) if ((p ushr 24) != 0xFF) return true
        }
        return false
    }

    private sealed interface Decoded {
        class Picture(val bitmap: Bitmap) : Decoded
        class Refused(val reason: Reason) : Decoded
    }

    /** One decode, straight to the size [fit] gives for [side]: the header is read first and everything that is refused is refused there, before a pixel is allocated. */
    private fun decodeAt(bytes: ByteArray, side: Int): Decoded = try {
        Decoded.Picture(ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val width = info.size.width; val height = info.size.height
            if (width <= 0 || height <= 0) throw Refusal(Reason.NotAnImage)
            if (width > MAX_SIDE_IN || height > MAX_SIDE_IN || width.toLong() * height > MAX_PIXELS_IN) throw Refusal(Reason.TooLarge)
            if (minOf(width, height) < MIN_SIDE) throw Refusal(Reason.BadShape)
            val (w, h) = fit(width, height, side) ?: throw Refusal(Reason.BadShape)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            if (w != width || h != height) decoder.setTargetSize(w, h)
        })
    } catch (r: Refusal) {
        Decoded.Refused(r.reason)
    } catch (_: IOException) {
        Decoded.Refused(Reason.NotAnImage)
    } catch (_: RuntimeException) {
        Decoded.Refused(Reason.NotAnImage)
    }

    /**
     * The size the picture is written at: the longer side at most [side], never enlarged, the shorter side kept at the server's minimum of 16 (a long banner keeps its length up to the server's 4096), within
     * the server's 16 megapixels. Null when no size satisfies them (the server would refuse it too).
     */
    internal fun fit(w: Int, h: Int, side: Int): Pair<Int, Int>? {
        val longer = maxOf(w, h); val shorter = minOf(w, h)
        var scale = if (longer > side) side.toDouble() / longer else 1.0
        if (shorter * scale < MIN_SIDE) scale = MIN_SIDE.toDouble() / shorter
        if (scale > 1.0) scale = 1.0
        val nw = maxOf(1, Math.round(w * scale).toInt()); val nh = maxOf(1, Math.round(h * scale).toInt())
        if (minOf(nw, nh) < MIN_SIDE || maxOf(nw, nh) > MAX_SIDE_SERVER || nw.toLong() * nh > MAX_PIXELS_SERVER) return null
        return nw to nh
    }
}
