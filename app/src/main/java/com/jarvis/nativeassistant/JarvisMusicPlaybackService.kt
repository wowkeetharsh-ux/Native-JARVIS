package com.jarvis.nativeassistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.Log

class JarvisMusicPlaybackService : Service() {
    private var player: MediaPlayer? = null
    private var queue: List<JarvisMusicLibraryStore.Track> = emptyList()
    private var index = 0
    private var looping = false
    private var currentTitle = "JARVIS Music"

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "JARVIS Music", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_LIBRARY -> {
                val name = intent.getStringExtra(EXTRA_LIBRARY).orEmpty()
                queue = JarvisMusicLibraryStore.tracks(this, name)
                index = 0
                looping = false
                if (queue.isEmpty()) {
                    stopWithMessage("Music library '$name' खाली है।")
                    return START_NOT_STICKY
                }
                currentTitle = name
                startForeground(NOTIFICATION_ID, notification("Library: $name"))
                playIndex()
            }
            ACTION_PLAY_TRACK -> {
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                val uri = intent.getStringExtra(EXTRA_URI).orEmpty()
                if (uri.isBlank()) { stopWithMessage("Audio track नहीं मिली।"); return START_NOT_STICKY }
                queue = listOf(JarvisMusicLibraryStore.Track(title, uri))
                index = 0
                looping = false
                currentTitle = title
                startForeground(NOTIFICATION_ID, notification("Playing: $title"))
                playIndex()
            }
            ACTION_PLAY_LATEST -> {
                val uri = JarvisMusicLibraryStore.latestRecording(this)
                if (uri == null) { stopWithMessage("Latest recording नहीं मिली।"); return START_NOT_STICKY }
                queue = listOf(JarvisMusicLibraryStore.Track("Latest JARVIS Recording", uri.toString()))
                index = 0
                looping = false
                currentTitle = "Latest JARVIS Recording"
                startForeground(NOTIFICATION_ID, notification(currentTitle))
                playIndex()
            }
            ACTION_NEXT -> {
                if (queue.isEmpty()) { stopSelf(startId); return START_NOT_STICKY }
                if (index + 1 < queue.size) { index++; playIndex() }
                else if (looping) { index = 0; playIndex() }
                else { releasePlayer(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId); return START_NOT_STICKY }
            }
            ACTION_PREVIOUS -> {
                if (queue.isEmpty()) { stopSelf(startId); return START_NOT_STICKY }
                if (index > 0) { index--; playIndex() }
                else if (looping) { index = queue.lastIndex; playIndex() }
                else playIndex()
            }
            ACTION_PAUSE -> if (player == null) { stopSelf(startId); return START_NOT_STICKY } else player?.pause()
            ACTION_RESUME -> if (player == null) { stopSelf(startId); return START_NOT_STICKY } else runCatching { player?.start() }
            ACTION_TOGGLE -> if (player == null) { stopSelf(startId); return START_NOT_STICKY } else if (player?.isPlaying == true) player?.pause() else runCatching { player?.start() }
            ACTION_STOP -> { releasePlayer(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId); return START_NOT_STICKY }
        }
        return START_STICKY
    }

    private fun playIndex() {
        releasePlayer()
        val track = queue.getOrNull(index) ?: return
        currentTitle = track.title
        try {
            val next = MediaPlayer()
            player = next
            next.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            next.setDataSource(this, Uri.parse(track.uri))
            next.setOnPreparedListener {
                it.start()
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification("Playing: ${track.title}"))
            }
            next.setOnCompletionListener {
                if (index + 1 < queue.size) {
                    index++
                    playIndex()
                } else if (looping) {
                    index = 0
                    playIndex()
                } else {
                    releasePlayer()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            next.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "Music playback error $what/$extra")
                if (queue.size > 1) { index = (index + 1) % queue.size; playIndex() }
                else { releasePlayer(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
                true
            }
            next.prepareAsync()
        } catch (error: Exception) {
            Log.e(TAG, "Could not play ${track.title}", error)
            releasePlayer()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notification(message: String): Notification {
        val open = PendingIntent.getActivity(this, 950, Intent(this, MusicLibraryActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 951,
            Intent(this, JarvisMusicPlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("J.A.R.V.I.S Music")
            .setContentText(message)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "Stop", stop).build())
            .setOngoing(true).build()
    }

    private fun stopWithMessage(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releasePlayer() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }

    override fun onDestroy() { releasePlayer(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "JarvisMusicPlayback"
        private const val CHANNEL = "jarvis_music_playback"
        private const val NOTIFICATION_ID = 9500
        private const val EXTRA_LIBRARY = "library"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_URI = "uri"
        const val ACTION_PLAY_LIBRARY = "com.jarvis.nativeassistant.MUSIC_PLAY_LIBRARY"
        const val ACTION_PLAY_TRACK = "com.jarvis.nativeassistant.MUSIC_PLAY_TRACK"
        const val ACTION_PLAY_LATEST = "com.jarvis.nativeassistant.MUSIC_PLAY_LATEST"
        const val ACTION_NEXT = "com.jarvis.nativeassistant.MUSIC_NEXT"
        const val ACTION_PREVIOUS = "com.jarvis.nativeassistant.MUSIC_PREVIOUS"
        const val ACTION_PAUSE = "com.jarvis.nativeassistant.MUSIC_PAUSE"
        const val ACTION_RESUME = "com.jarvis.nativeassistant.MUSIC_RESUME"
        const val ACTION_TOGGLE = "com.jarvis.nativeassistant.MUSIC_TOGGLE"
        const val ACTION_STOP = "com.jarvis.nativeassistant.MUSIC_STOP"

        private fun start(context: Context, action: String, extras: Intent.() -> Unit = {}) {
            val intent = Intent(context, JarvisMusicPlaybackService::class.java).setAction(action).apply(extras)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: Exception) { Log.e(TAG, "Could not start music service", e) }
        }

        fun playLibrary(context: Context, name: String) =
            start(context, ACTION_PLAY_LIBRARY) { putExtra(EXTRA_LIBRARY, name) }

        fun playTrack(context: Context, track: JarvisMusicLibraryStore.Track) =
            start(context, ACTION_PLAY_TRACK) { putExtra(EXTRA_TITLE, track.title); putExtra(EXTRA_URI, track.uri) }

        fun playLatest(context: Context) = start(context, ACTION_PLAY_LATEST)
        fun control(context: Context, action: String) {
            val intent = Intent(context, JarvisMusicPlaybackService::class.java).setAction(action)
            try { context.startService(intent) }
            catch (e: Exception) { Log.e(TAG, "Could not send music control", e) }
        }
    }
}
