package com.smartnotes.tablet.audio

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * Native Android Audio Recorder & Player synchronized with stroke timestamps (audioOffsetMs).
 */
class AudioRecorderPlayer(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var player: MediaPlayer? = null
    private var recordingFile: File? = null
    private var recordingStartEpochMs: Long = 0L

    var isRecording: Boolean = false
        private set

    var isPlaying: Boolean = false
        private set

    fun audioFileForDocument(documentId: String): File {
        val dir = File(context.filesDir, "audio").apply { mkdirs() }
        return File(dir, "$documentId.m4a")
    }

    fun startRecording(documentId: String): Result<Long> = runCatching {
        stopPlayback()
        val file = audioFileForDocument(documentId)
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        rec.setAudioSource(MediaRecorder.AudioSource.MIC)
        rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        rec.setAudioEncodingBitRate(128_000)
        rec.setAudioSamplingRate(44_100)
        rec.setOutputFile(file.absolutePath)
        rec.prepare()
        rec.start()

        recorder = rec
        recordingFile = file
        recordingStartEpochMs = System.currentTimeMillis()
        isRecording = true
        recordingStartEpochMs
    }

    fun stopRecording(): File? {
        runCatching {
            recorder?.stop()
            recorder?.release()
        }
        recorder = null
        isRecording = false
        return recordingFile
    }

    fun currentRecordingOffsetMs(): Long? =
        if (isRecording) (System.currentTimeMillis() - recordingStartEpochMs).coerceAtLeast(0L) else null

    fun seekAndPlay(documentId: String, offsetMs: Long): Boolean {
        val file = audioFileForDocument(documentId)
        if (!file.exists()) return false
        return runCatching {
            if (player == null) {
                player = MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                    setOnCompletionListener { this@AudioRecorderPlayer.isPlaying = false }
                }
            }
            player?.seekTo(offsetMs.toInt().coerceAtLeast(0))
            player?.start()
            isPlaying = true
            true
        }.getOrDefault(false)
    }

    fun stopPlayback() {
        runCatching {
            player?.stop()
            player?.release()
        }
        player = null
        isPlaying = false
    }

    fun release() {
        stopRecording()
        stopPlayback()
    }
}
