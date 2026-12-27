package com.campus.charcoal.data.storage

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.security.MessageDigest

data class RecordedAudioResult(
    val localPath: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val sha256: String,
    val mimeType: String = "audio/mp4"
)

data class AudioPlaybackState(
    val activeMessageId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
) {
    val progress: Float
        get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}

object AudioFormatUtils {
    const val MIN_DURATION_MS = 500L
    const val MAX_DURATION_MS = 120_000L
    const val MAX_AUDIO_BYTES = 5L * 1024L * 1024L

    fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs.coerceAtLeast(0L) / 1000L).toInt()
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}

/**
 * Compressed AAC (.m4a) voice recorder tailored for low-bandwidth Bluetooth RFCOMM transfers.
 */
class AudioRecorderHelper(context: Context) {
    private val appContext = context.applicationContext
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var startedAtMs: Long = 0L

    val isRecording: Boolean
        get() = recorder != null

    fun startRecording(): Boolean {
        AudioPlayerManager.stop()
        cancelRecording()

        val dir = File(appContext.filesDir, "audio").apply { mkdirs() }
        val file = File(dir, "rec_temp_${System.currentTimeMillis()}.m4a")
        return try {
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(appContext)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(16_000)
            mr.setAudioEncodingBitRate(32_000)
            mr.setAudioChannels(1)
            mr.setMaxDuration(AudioFormatUtils.MAX_DURATION_MS.toInt())
            mr.setOutputFile(file.absolutePath)
            mr.prepare()
            mr.start()

            recorder = mr
            currentFile = file
            startedAtMs = System.currentTimeMillis()
            true
        } catch (_: Throwable) {
            runCatching { file.delete() }
            recorder = null
            currentFile = null
            false
        }
    }

    fun stopRecording(): RecordedAudioResult? {
        val mr = recorder ?: return null
        val file = currentFile ?: return null
        val elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        recorder = null
        currentFile = null

        val stoppedCleanly = runCatching {
            mr.stop()
            true
        }.getOrDefault(false)
        runCatching { mr.reset() }
        runCatching { mr.release() }

        if (!stoppedCleanly || !file.exists() || file.length() <= 0L || elapsedMs < AudioFormatUtils.MIN_DURATION_MS) {
            runCatching { file.delete() }
            return null
        }

        val finalFile = File(file.parentFile, "voice_${System.currentTimeMillis()}.m4a")
        val moved = file.renameTo(finalFile)
        val target = if (moved) finalFile else file

        val durationMs = readDurationMs(target).takeIf { it > 0L } ?: elapsedMs
        val sha256 = sha256Hex(target)
        return RecordedAudioResult(
            localPath = target.absolutePath,
            durationMs = durationMs,
            sizeBytes = target.length(),
            sha256 = sha256,
            mimeType = "audio/mp4"
        )
    }

    fun cancelRecording() {
        val mr = recorder
        val file = currentFile
        recorder = null
        currentFile = null
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.reset() }
            runCatching { mr.release() }
        }
        if (file != null) {
            runCatching { file.delete() }
        }
    }

    private fun readDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8 * 1024)
            var read = input.read(buf)
            while (read != -1) {
                digest.update(buf, 0, read)
                read = input.read(buf)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * Single active MediaPlayer manager so only one voice message plays at a time
 * and playback stops immediately when recording starts.
 */
object AudioPlayerManager {
    private var player: MediaPlayer? = null
    private val _state = MutableStateFlow(AudioPlaybackState())
    val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    fun togglePlayPause(messageId: String, localPath: String, fallbackDurationMs: Long = 0L) {
        val current = _state.value
        val existing = player
        if (current.activeMessageId == messageId && existing != null) {
            if (current.isPlaying) {
                runCatching { existing.pause() }
                _state.value = current.copy(isPlaying = false, positionMs = existing.currentPosition.toLong())
            } else {
                runCatching { existing.start() }
                _state.value = current.copy(isPlaying = true)
            }
            return
        }

        stop()
        val file = File(localPath)
        if (!file.exists() || file.length() <= 0L) return

        val mp = MediaPlayer()
        try {
            mp.setDataSource(localPath)
            mp.prepare()
            val duration = mp.duration.toLong().takeIf { it > 0L } ?: fallbackDurationMs
            mp.setOnCompletionListener {
                _state.value = AudioPlaybackState(
                    activeMessageId = messageId,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = duration
                )
            }
            mp.start()
            player = mp
            _state.value = AudioPlaybackState(
                activeMessageId = messageId,
                isPlaying = true,
                positionMs = 0L,
                durationMs = duration
            )
        } catch (_: Throwable) {
            runCatching { mp.release() }
            _state.value = AudioPlaybackState()
        }
    }

    fun pollProgress() {
        val mp = player ?: return
        val current = _state.value
        if (!current.isPlaying) return
        val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(current.positionMs)
        _state.value = current.copy(positionMs = pos)
    }

    fun stop() {
        val mp = player
        player = null
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) mp.stop()
            }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        _state.value = AudioPlaybackState()
    }
}
