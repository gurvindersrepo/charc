package com.campus.charcoal.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedImage(
    val localPath: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String
)

/**
 * Manages local on-disk storage, compression, and SHA-256 integrity verification
 * for offline image messages. Stores files inside app-private storage (`filesDir/images`)
 * so NO storage permissions are required and large bytes are never stored in Room.
 */
class ImageStorageHelper(context: Context) {

    private val appContext = context.applicationContext
    val imagesDir: File = File(appContext.filesDir, "images").apply { mkdirs() }
    val tempDir: File = File(imagesDir, "tmp").apply { mkdirs() }
    val avatarsDir: File = File(appContext.filesDir, "avatars").apply { mkdirs() }
    val cameraCacheDir: File = File(appContext.cacheDir, "camera").apply { mkdirs() }

    /**
     * Creates a temp JPEG file inside cacheDir/camera for ActivityResultContracts.TakePicture.
     */
    fun createCameraTempFile(prefix: String = "cap"): File {
        cameraCacheDir.mkdirs()
        return File(cameraCacheDir, "${prefix}_${System.currentTimeMillis()}.jpg")
    }

    /**
     * Compresses a selected/captured profile picture to a lightweight 320px JPEG
     * for fast offline caching and Bluetooth avatar sync.
     */
    suspend fun prepareProfileAvatar(uri: Uri, ownerKey: String = "self"): PreparedImage? =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = appContext.contentResolver
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

                val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, AVATAR_DIMENSION_PX)
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val decoded = resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: return@runCatching null

                val scaled = scaleDownIfNeeded(decoded, AVATAR_DIMENSION_PX)
                val safeKey = ownerKey.replace(Regex("[^a-zA-Z0-9_]"), "_").lowercase()
                val outFile = File(avatarsDir, "avatar_$safeKey.jpg")
                FileOutputStream(outFile).use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, AVATAR_JPEG_QUALITY, out)
                    out.flush()
                }
                if (scaled !== decoded) {
                    decoded.recycle()
                }
                scaled.recycle()

                val digest = computeSha256(outFile)
                PreparedImage(
                    localPath = outFile.absolutePath,
                    fileName = outFile.name,
                    mimeType = "image/jpeg",
                    sizeBytes = outFile.length(),
                    sha256 = digest
                )
            }.getOrNull()
        }

    fun avatarFileForPeer(peerAddress: String): File {
        avatarsDir.mkdirs()
        val safeKey = peerAddress.replace(":", "").lowercase()
        return File(avatarsDir, "avatar_peer_$safeKey.jpg")
    }

    fun verifyAndCommitAvatarTempFile(transferId: String, peerAddress: String, expectedSha256: String): PreparedImage? {
        val partFile = tempFileFor(transferId)
        if (!partFile.exists() || partFile.length() <= 0L) {
            partFile.delete()
            return null
        }

        val actualSha256 = runCatching { computeSha256(partFile) }.getOrNull()
        if (actualSha256 == null || !actualSha256.equals(expectedSha256, ignoreCase = true)) {
            partFile.delete()
            return null
        }

        val finalFile = avatarFileForPeer(peerAddress)
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }

        return PreparedImage(
            localPath = finalFile.absolutePath,
            fileName = finalFile.name,
            mimeType = "image/jpeg",
            sizeBytes = finalFile.length(),
            sha256 = actualSha256
        )
    }

    /**
     * Reads an image selected via the modern Photo Picker or SAF, resizes it cleanly
     * so Bluetooth transfers complete quickly, writes it to app-private storage, and
     * computes its SHA-256 digest.
     */
    suspend fun prepareOutgoingImage(uri: Uri, messageId: String): PreparedImage? =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = appContext.contentResolver
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

                val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_DIMENSION_PX)
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val decoded = resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: return@runCatching null

                val scaled = scaleDownIfNeeded(decoded, MAX_DIMENSION_PX)
                val outFile = File(imagesDir, "$messageId.jpg")
                FileOutputStream(outFile).use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                    out.flush()
                }
                if (scaled !== decoded) {
                    decoded.recycle()
                }
                scaled.recycle()

                val digest = computeSha256(outFile)
                PreparedImage(
                    localPath = outFile.absolutePath,
                    fileName = outFile.name,
                    mimeType = "image/jpeg",
                    sizeBytes = outFile.length(),
                    sha256 = digest
                )
            }.getOrNull()
        }

    fun tempFileFor(transferId: String): File {
        tempDir.mkdirs()
        return File(tempDir, "$transferId.part")
    }

    fun finalFileFor(transferId: String, mimeType: String = "image/jpeg"): File {
        imagesDir.mkdirs()
        val ext = if (mimeType.startsWith("audio/", ignoreCase = true) || transferId.startsWith("aud-")) {
            "m4a"
        } else {
            "jpg"
        }
        return File(imagesDir, "$transferId.$ext")
    }

    fun verifyAndCommitTempFile(
        transferId: String,
        expectedSha256: String,
        mimeType: String = "image/jpeg"
    ): PreparedImage? {
        val partFile = tempFileFor(transferId)
        if (!partFile.exists() || partFile.length() <= 0L) {
            partFile.delete()
            return null
        }

        val actualSha256 = runCatching { computeSha256(partFile) }.getOrNull()
        if (actualSha256 == null || !actualSha256.equals(expectedSha256, ignoreCase = true)) {
            partFile.delete()
            return null
        }

        val finalMime = if (mimeType.startsWith("audio/", ignoreCase = true) || transferId.startsWith("aud-")) {
            mimeType.ifBlank { "audio/mp4" }
        } else {
            mimeType.ifBlank { "image/jpeg" }
        }
        val finalFile = finalFileFor(transferId, finalMime)
        if (finalFile.exists()) {
            partFile.delete()
        } else if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }

        return PreparedImage(
            localPath = finalFile.absolutePath,
            fileName = finalFile.name,
            mimeType = finalMime,
            sizeBytes = finalFile.length(),
            sha256 = actualSha256
        )
    }

    fun deleteTempFile(transferId: String) {
        runCatching {
            val partFile = tempFileFor(transferId)
            if (partFile.exists()) partFile.delete()
        }
    }

    /**
     * Deletes only abandoned temporary partial files older than [maxAgeMillis]
     * so potentially recoverable recent transfers are never wiped on restart.
     */
    fun cleanupStaleTempFiles(maxAgeMillis: Long = ABANDONED_TEMP_MAX_AGE_MS) {
        val cutoff = System.currentTimeMillis() - maxAgeMillis
        runCatching {
            tempDir.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) {
                    file.delete()
                }
            }
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val largest = max(bitmap.width, bitmap.height)
        if (largest <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / largest.toFloat()
        val width = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        val matrix = Matrix().apply {
            postScale(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        val largest = max(width, height)
        while (largest / sample > maxEdge * 2) {
            sample *= 2
        }
        return sample
    }

    companion object {
        private const val MAX_DIMENSION_PX = 1280
        private const val JPEG_QUALITY = 80
        private const val AVATAR_DIMENSION_PX = 320
        private const val AVATAR_JPEG_QUALITY = 78
        private const val ABANDONED_TEMP_MAX_AGE_MS = 24L * 60L * 60L * 1000L

        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(16 * 1024)
            FileInputStream(file).use { input ->
                var read = input.read(buffer)
                while (read != -1) {
                    digest.update(buffer, 0, read)
                    read = input.read(buffer)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
