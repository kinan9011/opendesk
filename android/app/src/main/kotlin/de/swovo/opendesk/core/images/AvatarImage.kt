package de.swovo.opendesk.core.images

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * A photo chosen from the picker, made ready to upload: refused above 8192 px a side before it is decoded, decoded at a reduced size, cut to a
 * centred square of at most 512 px and written again as a JPEG (so no location or other EXIF data goes with it), and refused over 5 MB. Bytes in
 * memory only: nothing is written to a file. Anything that is not an image the system can decode is null.
 */
object AvatarImage {
    const val MAX_SIDE_IN = 8192
    const val SIDE_OUT = 512
    const val MAX_BYTES = 5 * 1024 * 1024
    private const val QUALITY = 86

    /** At most this many bytes are read from the picker; a larger file is refused. */
    const val MAX_READ = 25 * 1024 * 1024

    fun prepare(resolver: ContentResolver, uri: Uri): ByteArray? = try {
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n); if (out.size() > MAX_READ) return null }
            out.toByteArray()
        }
        bytes?.let(::prepare)
    } catch (_: IOException) { null } catch (_: SecurityException) { null } catch (_: RuntimeException) { null }

    /** The first bytes of a PNG, JPEG, GIF or WebP: the types the server takes. Anything else is refused before it is decoded. */
    fun looksLikeAnImage(b: ByteArray): Boolean {
        fun at(i: Int, vararg v: Int) = b.size > i + v.size && v.indices.all { (b[i + it].toInt() and 0xFF) == v[it] }
        return at(0, 0x89, 0x50, 0x4E, 0x47) || at(0, 0xFF, 0xD8, 0xFF) || at(0, 0x47, 0x49, 0x46, 0x38) || (at(0, 0x52, 0x49, 0x46, 0x46) && at(8, 0x57, 0x45, 0x42, 0x50))
    }

    fun prepare(bytes: ByteArray): ByteArray? = if (looksLikeAnImage(bytes)) prepare(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))) else null

    private fun prepare(source: ImageDecoder.Source): ByteArray? = try {
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val w = info.size.width; val h = info.size.height
            if (w <= 0 || h <= 0 || w > MAX_SIDE_IN || h > MAX_SIDE_IN) throw IOException("too large")
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val shortSide = minOf(w, h)
            if (shortSide > SIDE_OUT * 2) decoder.setTargetSampleSize(shortSide / (SIDE_OUT * 2))
        }
        val side = minOf(bitmap.width, bitmap.height)
        val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        val out = if (side > SIDE_OUT) Bitmap.createScaledBitmap(square, SIDE_OUT, SIDE_OUT, true) else square
        val bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
        bytes.takeIf { it.isNotEmpty() && it.size <= MAX_BYTES }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}
