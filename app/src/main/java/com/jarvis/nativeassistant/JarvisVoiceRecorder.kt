package com.jarvis.nativeassistant

import android.content.ContentValues
import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** User-initiated, visible audio recording with one finalized file every five minutes. */
internal class JarvisVoiceRecorder(
    context: Context,
    private val onStatus: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val handler = Handler(Looper.getMainLooper())

    @Volatile var isRecording: Boolean = false
        private set

    private var recorder: MediaRecorder? = null
    private var currentUri: Uri? = null
    private var currentFile: File? = null
    private var currentDescriptor: ParcelFileDescriptor? = null
    private var legacyOutput = false
    private var segmentNumber = 0
    private var savedSegments = 0

    private val rotateTask = object : Runnable {
        override fun run() {
            if (!isRecording) return
            finishCurrentSegment()
            if (isRecording && !startSegment()) {
                isRecording = false
                onStatus("Recording रुक गई: अगली audio segment शुरू नहीं हो सकी।")
            } else if (isRecording) {
                handler.postDelayed(this, SEGMENT_DURATION_MS)
            }
        }
    }

    @Synchronized
    fun start(): Boolean {
        if (isRecording) return true
        segmentNumber = 0
        savedSegments = 0
        if (!startSegment()) return false
        isRecording = true
        handler.removeCallbacks(rotateTask)
        handler.postDelayed(rotateTask, SEGMENT_DURATION_MS)
        onStatus("Recording चालू है। हर 5 मिनट में अलग audio file सेव होगी।")
        return true
    }

    @Synchronized
    fun stop(): Int {
        if (!isRecording && recorder == null) return savedSegments
        isRecording = false
        handler.removeCallbacks(rotateTask)
        finishCurrentSegment()
        onStatus("Recording बंद। $savedSegments audio segment सेव हुई।")
        return savedSegments
    }

    @Synchronized
    private fun startSegment(): Boolean {
        var uri: Uri? = null
        var outputFile: File? = null
        var outputDescriptor: ParcelFileDescriptor? = null
        var newRecorder: MediaRecorder? = null
        var useLegacy = false
        try {
            segmentNumber++
            val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
            val displayName = "JARVIS_${timestamp}_${segmentNumber.toString().padStart(2, '0')}.m4a"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/JARVIS Recordings")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("MediaStore audio file नहीं बना पाया।")
                outputDescriptor = resolver.openFileDescriptor(uri, "w")
                    ?: throw IllegalStateException("Audio file खोल नहीं पाई।")
                newRecorder = MediaRecorder()
                newRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
                newRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                newRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                newRecorder.setAudioSamplingRate(44100)
                newRecorder.setAudioEncodingBitRate(128000)
                newRecorder.setOutputFile(outputDescriptor!!.fileDescriptor)
                newRecorder.prepare()
                newRecorder.start()
            } else {
                useLegacy = true
                val directory = File(appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "JARVIS Recordings")
                if (!directory.exists() && !directory.mkdirs()) {
                    throw IllegalStateException("Recording folder नहीं बन पाया।")
                }
                outputFile = File(directory, displayName)
                newRecorder = MediaRecorder()
                newRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
                newRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                newRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                newRecorder.setAudioSamplingRate(44100)
                newRecorder.setAudioEncodingBitRate(128000)
                newRecorder.setOutputFile(outputFile.absolutePath)
                newRecorder.prepare()
                newRecorder.start()
            }

            recorder = newRecorder
            currentUri = uri
            currentFile = outputFile
            currentDescriptor = outputDescriptor
            legacyOutput = useLegacy
            onStatus("Audio segment #$segmentNumber शुरू हो गई।")
            return true
        } catch (error: Exception) {
            Log.e(TAG, "Could not start recording segment", error)
            runCatching { newRecorder?.release() }
            runCatching { outputDescriptor?.close() }
            if (uri != null) runCatching { resolver.delete(uri, null, null) }
            if (outputFile != null) runCatching { outputFile.delete() }
            recorder = null
            currentUri = null
            currentFile = null
            currentDescriptor = null
            legacyOutput = false
            onStatus("Recording शुरू नहीं हुई: ${error.message ?: "Microphone error"}")
            return false
        }
    }

    @Synchronized
    private fun finishCurrentSegment() {
        val activeRecorder = recorder
        val uri = currentUri
        val outputFile = currentFile
        val outputDescriptor = currentDescriptor
        val wasLegacy = legacyOutput
        recorder = null
        currentUri = null
        currentFile = null
        currentDescriptor = null
        legacyOutput = false
        if (activeRecorder == null) return

        var finalized = false
        try {
            activeRecorder.stop()
            finalized = true
        } catch (error: Exception) {
            Log.w(TAG, "Audio segment was too short or could not be finalized", error)
        } finally {
            runCatching { activeRecorder.reset() }
            runCatching { activeRecorder.release() }
            runCatching { outputDescriptor?.close() }
        }

        if (wasLegacy) {
            if (finalized && outputFile?.isFile == true && outputFile.length() > 0L) {
                savedSegments++
                onStatus("Audio segment सेव हुई: ${outputFile.name}")
            } else {
                runCatching { outputFile?.delete() }
            }
            return
        }

        if (uri != null) {
            if (finalized) {
                val values = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                val updated = runCatching { resolver.update(uri, values, null, null) }.getOrDefault(0)
                if (updated > 0) {
                    savedSegments++
                    onStatus("Audio segment सेव हुई: $savedSegments")
                } else {
                    runCatching { resolver.delete(uri, null, null) }
                    onStatus("एक audio segment सेव नहीं हो सकी।")
                }
            } else {
                runCatching { resolver.delete(uri, null, null) }
            }
        }
    }

    companion object {
        private const val TAG = "JarvisVoiceRecorder"
        private const val SEGMENT_DURATION_MS = 5 * 60 * 1000L
    }
}
