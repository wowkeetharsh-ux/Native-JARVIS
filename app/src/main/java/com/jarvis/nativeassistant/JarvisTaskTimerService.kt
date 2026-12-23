package com.jarvis.nativeassistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.io.File
import java.util.ArrayDeque
import java.util.Locale

class JarvisTaskTimerService : Service(), TextToSpeech.OnInitListener {
    private data class Run(val id: Int, val title: String, val audioPath: String, val countdown: Boolean)
    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Run>()
    private var current: Run? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsInitFailed = false
    private var remaining = 10
    private var countdownStartedAt = 0L
    private var processing = false
    private var player: MediaPlayer? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        try {
            tts = TextToSpeech(this, this)
        } catch (error: Exception) {
            Log.e(TAG, "Text-to-Speech could not be created; timer will continue without spoken countdown", error)
            ttsInitFailed = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val taskIntent = intent
        val id = taskIntent?.getIntExtra(EXTRA_TASK_ID, -1) ?: -1
        if (taskIntent == null || id < 0) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification("Task timer alert ready"))
        } catch (error: Exception) {
            Log.e(TAG, "Task timer foreground service could not start", error)
            showFallbackTaskNotification(taskIntent.getStringExtra(EXTRA_TASK_TITLE).orEmpty())
            JarvisTaskScheduler.markCompleted(this, id)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        queue.addLast(
            Run(
                id,
                taskIntent.getStringExtra(EXTRA_TASK_TITLE).orEmpty().ifBlank { "Task" },
                taskIntent.getStringExtra(EXTRA_AUDIO_PATH).orEmpty(),
                taskIntent.action == ACTION_COUNTDOWN
            )
        )
        if (!processing && ttsReady) processNext()
        else if (!processing && ttsInitFailed) processNextWithoutVoice()
        return START_NOT_STICKY
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            ttsInitFailed = true
            if (queue.isNotEmpty()) processNextWithoutVoice()
            return
        }
        try {
            tts?.setLanguage(Locale.US)
            tts?.setSpeechRate(1.0f)
            tts?.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                handler.post {
                    if (utteranceId?.startsWith("task-count-") == true) {
                        remaining--
                        if (remaining >= 1) {
                            val dueAt = countdownStartedAt + (10L - remaining) * 1000L
                            handler.postDelayed({ speakNextNumber() }, (dueAt - System.currentTimeMillis()).coerceAtLeast(0L))
                        } else {
                            val dueAt = countdownStartedAt + 10_000L
                            handler.postDelayed({ playCompletion() }, (dueAt - System.currentTimeMillis()).coerceAtLeast(0L))
                        }
                    } else if (utteranceId == "task-complete") finishCurrent()
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handler.post {
                    if (utteranceId?.startsWith("task-count-") == true) {
                        remaining--
                        if (remaining >= 1) {
                            val dueAt = countdownStartedAt + (10L - remaining) * 1000L
                            handler.postDelayed({ speakNextNumber() }, (dueAt - System.currentTimeMillis()).coerceAtLeast(0L))
                        } else {
                            val dueAt = countdownStartedAt + 10_000L
                            handler.postDelayed({ playCompletion() }, (dueAt - System.currentTimeMillis()).coerceAtLeast(0L))
                        }
                    } else finishCurrent()
                }
            }
            })
            ttsReady = true
            if (queue.isNotEmpty()) processNext()
        } catch (error: Exception) {
            Log.e(TAG, "Text-to-Speech configuration failed; continuing without voice", error)
            ttsInitFailed = true
            ttsReady = false
            if (queue.isNotEmpty()) processNextWithoutVoice()
        }
    }

    private fun showFallbackTaskNotification(title: String) {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java)
            val fallbackChannel = "jarvis_task_timer_fallback_v1"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val alarmUri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM)
                    ?: android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                manager.createNotificationChannel(
                    NotificationChannel(fallbackChannel, "JARVIS task timer fallback alerts", NotificationManager.IMPORTANCE_HIGH)
                        .apply {
                            setSound(alarmUri, audioAttributes)
                            enableVibration(true)
                        }
                )
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                Notification.Builder(this, fallbackChannel)
            else @Suppress("DEPRECATION") Notification.Builder(this)
            manager.notify(NOTIFICATION_ID, builder
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("J.A.R.V.I.S • TASK COMPLETE")
                .setContentText((title.ifBlank { "Task" }) + ": timer completed")
                .setCategory(Notification.CATEGORY_ALARM)
                .setAutoCancel(true)
                .setDefaults(Notification.DEFAULT_ALL)
                .build())
        }.onFailure { Log.e(TAG, "Could not publish task fallback notification", it) }
    }

    private fun processNextWithoutVoice() {
        if (processing || queue.isEmpty()) return
        processing = true
        current = queue.removeFirst()
        handler.postDelayed({ playCompletion() }, if (current?.countdown == true) 10_000L else 0L)
    }

    private fun processNext() {
        if (processing || queue.isEmpty() || !ttsReady) return
        processing = true
        current = queue.removeFirst()
        val task = current ?: return
        if (task.countdown) {
            remaining = 10
            countdownStartedAt = System.currentTimeMillis()
            updateNotification("${task.title}: 10-second countdown")
            speakNextNumber()
        } else playCompletion()
    }

    private fun speakNextNumber() {
        if (current == null) return
        val value = remaining.toString()
        val result = tts?.speak(value, TextToSpeech.QUEUE_FLUSH, null, "task-count-$value") ?: TextToSpeech.ERROR
        if (result == TextToSpeech.ERROR) {
            remaining--
            if (remaining >= 1) handler.postDelayed({ speakNextNumber() }, 900)
            else playCompletion()
        }
    }

    private fun playCompletion() {
        val task = current ?: return
        val audio = File(task.audioPath)
        if (task.audioPath.isNotBlank() && audio.isFile && audio.length() > 0L) {
            try {
                player?.release()
                player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                    )
                    setDataSource(audio.absolutePath)
                    setOnCompletionListener { finishCurrent() }
                    setOnErrorListener { _, what, extra ->
                        Log.w(TAG, "Task completion audio error: $what/$extra")
                        speakCompletionLine(task)
                        true
                    }
                    setOnPreparedListener { it.start() }
                    prepareAsync()
                }
                updateNotification("${task.title}: playing saved completion audio")
                return
            } catch (error: Exception) {
                Log.e(TAG, "Could not play completion audio", error)
            }
        }
        speakCompletionLine(task)
    }

    private fun speakCompletionLine(task: Run) {
        if (!ttsReady) {
            showFallbackTaskNotification(task.title)
            finishCurrent()
            return
        }
        updateNotification("${task.title}: mission complete")
        val result = runCatching {
            tts?.speak(
                "Boss, timer finished. Mission task complete. ${task.title}.",
                TextToSpeech.QUEUE_FLUSH, null, "task-complete"
            ) ?: TextToSpeech.ERROR
        }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) {
            showFallbackTaskNotification(task.title)
            finishCurrent()
        }
    }

    private fun finishCurrent() {
        val task = current ?: return
        try { player?.release() } catch (_: Exception) {}
        player = null
        JarvisTaskScheduler.markCompleted(this, task.id)
        current = null
        processing = false
        if (queue.isNotEmpty()) processNext()
        else { stopForegroundCompat(); stopSelf() }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "JARVIS Task Timers", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Task countdown and mission-complete alerts"
                setSound(null, null)
                enableVibration(true)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("J.A.R.V.I.S • TASK")
            .setContentText(message).setOngoing(true)
            .setCategory(Notification.CATEGORY_ALARM).build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message))
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { player?.stop(); player?.release() } catch (_: Exception) {}
        player = null
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
        tts = null
        stopForegroundCompat()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_COUNTDOWN = "com.jarvis.nativeassistant.TASK_COUNTDOWN"
        const val ACTION_COMPLETE = "com.jarvis.nativeassistant.TASK_COMPLETE"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_TASK_TITLE = "task_title"
        const val EXTRA_AUDIO_PATH = "audio_path"
        private const val CHANNEL_ID = "jarvis_task_timer_v1"
        private const val NOTIFICATION_ID = 8890
        private const val TAG = "JarvisTaskTimer"
    }
}
