package com.jarvis.nativeassistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/**
 * Native collection-first music library.
 * A collection is an editable album; opening it shows only its own tracks.
 * Existing playlist preferences and content are preserved.
 */
class MusicLibraryActivity : Activity() {
    private var selectedPlaylist = ""
    private var screen = Screen.COLLECTIONS
    private var pendingImportName = ""

    private enum class Screen { COLLECTIONS, TRACKS }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!JarvisSubscriptionManager.isPremium(this)) { startActivity(Intent(this, JarvisSubscriptionActivity::class.java)); finish(); return }
        JarvisMusicLibraryStore.ensureStarterCollections(this)
        selectedPlaylist = savedInstanceState?.getString(STATE_SELECTED).orEmpty()
        screen = runCatching {
            Screen.valueOf(savedInstanceState?.getString(STATE_SCREEN).orEmpty())
        }.getOrDefault(Screen.COLLECTIONS)
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_SELECTED, selectedPlaylist)
        outState.putString(STATE_SCREEN, screen.name)
        super.onSaveInstanceState(outState)
    }

    override fun onBackPressed() {
        if (screen == Screen.TRACKS) {
            screen = Screen.COLLECTIONS
            render()
        } else {
            super.onBackPressed()
        }
    }

    private fun render() {
        if (screen == Screen.TRACKS && JarvisMusicLibraryStore.playlists(this).none { it.name == selectedPlaylist }) {
            selectedPlaylist = ""
            screen = Screen.COLLECTIONS
        }
        if (screen == Screen.TRACKS) renderTracks() else renderCollections()
    }

    private fun renderCollections() {
        val collections = JarvisMusicLibraryStore.playlists(this)
        val totalTracks = collections.sumOf { it.tracks.size }
        val body = pageRoot()
        body.addView(topBar("MUSIC", "YOUR COLLECTIONS") { finish() })
        body.addView(text("Your sound. Your space.", 25f, WHITE, true), margins(top = 8))
        body.addView(text("Albums, moods and playlists — all in one library.", 12f, MUTED, false), margins(top = 4, bottom = 16))

        val hero = panel()
        hero.addView(text("YOUR MUSIC LIBRARY", 10f, CYAN, true))
        hero.addView(text("$totalTracks tracks  •  ${collections.size} collections", 19f, WHITE, true), margins(top = 7))
        hero.addView(text("Create a collection, open it, then add as many songs as you like.", 11f, MUTED, false), margins(top = 4))
        body.addView(hero, margins(bottom = 14))

        body.addView(actionButton("＋  CREATE COLLECTION", true) { showCreateCollectionDialog() }, margins(bottom = 16))
        body.addView(sectionHeading("YOUR COLLECTIONS", "${collections.size} ALBUMS"), margins(bottom = 8))

        if (collections.isEmpty()) {
            val empty = panel()
            empty.addView(text("Your library is waiting.", 17f, WHITE, true))
            empty.addView(text("Create your first collection and add songs inside it.", 12f, MUTED, false), margins(top = 6))
            body.addView(empty)
        } else {
            collections.chunked(2).forEach { pair ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                pair.forEachIndexed { index, playlist ->
                    row.addView(collectionCard(playlist), LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (index == 0) marginEnd = dp(7) else marginStart = dp(7)
                    })
                }
                if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, dp(1), 1f))
                body.addView(row, margins(bottom = 14))
            }
        }

        body.addView(sectionHeading("MORE FROM JARVIS", "LOCAL AUDIO"), margins(top = 3, bottom = 8))
        val recordings = panel()
        recordings.orientation = LinearLayout.HORIZONTAL
        recordings.gravity = Gravity.CENTER_VERTICAL
        recordings.addView(AlbumArtView(this, "Recordings", 4), LinearLayout.LayoutParams(dp(68), dp(68)))
        val copy = column()
        copy.addView(text("JARVIS RECORDINGS", 13f, WHITE, true))
        copy.addView(text("Listen to your saved five-minute audio segments.", 10f, MUTED, false), margins(top = 3))
        recordings.addView(copy, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        recordings.addView(actionButton("OPEN", false) {
            startActivity(Intent(this, VoiceCodeRecordingActivity::class.java).putExtra("show_recordings", true))
        })
        body.addView(recordings, margins(bottom = 16))
        body.addView(playerControls(), margins(bottom = 18))
        showBody(body)
    }

    private fun collectionCard(playlist: JarvisMusicLibraryStore.Playlist): View {
        val card = column().apply {
            background = rounded(CARD, 18, LINE, 1)
            setPadding(dp(8), dp(8), dp(8), dp(11))
            isClickable = true
            isFocusable = true
            contentDescription = "Open collection ${playlist.name}, ${playlist.tracks.size} tracks"
            setOnClickListener {
                selectedPlaylist = playlist.name
                screen = Screen.TRACKS
                render()
            }
        }
        card.addView(AlbumArtView(this, playlist.name, paletteFor(playlist.name)),
            LinearLayout.LayoutParams(-1, dp(142)))
        card.addView(text(playlist.name, 14f, WHITE, true), margins(top = 9, left = 4, right = 4))
        card.addView(text(
            if (playlist.tracks.isEmpty()) "Empty collection" else "${playlist.tracks.size} tracks",
            10f, MUTED, false
        ), margins(top = 3, left = 4, right = 4))
        return card
    }

    private fun renderTracks() {
        val playlist = JarvisMusicLibraryStore.playlists(this).firstOrNull { it.name == selectedPlaylist }
        if (playlist == null) {
            screen = Screen.COLLECTIONS
            renderCollections()
            return
        }
        val body = pageRoot()
        body.addView(topBar("COLLECTION", "MUSIC LIBRARY") {
            screen = Screen.COLLECTIONS
            render()
        })
        body.addView(AlbumArtView(this, playlist.name, paletteFor(playlist.name)),
            LinearLayout.LayoutParams(-1, dp(218)).apply {
                topMargin = dp(10)
                bottomMargin = dp(13)
            })
        body.addView(text(playlist.name, 27f, WHITE, true))
        body.addView(text(
            "${playlist.tracks.size} songs  •  Personal collection",
            12f, MUTED, false
        ), margins(top = 4, bottom = 14))

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(actionButton("▶  PLAY ALL", true) { playCollection(playlist.name) },
            LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(4) })
        controls.addView(actionButton("＋  ADD SONGS", false) { chooseAudio() },
            LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginStart = dp(4) })
        body.addView(controls, margins(bottom = 13))

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(actionButton("DELETE COLLECTION", false) { confirmDelete(playlist.name) },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(4) })
        actions.addView(actionButton("BACK TO ALBUMS", false) {
            screen = Screen.COLLECTIONS
            render()
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(4) })
        body.addView(actions, margins(bottom = 18))

        body.addView(sectionHeading("TRACK LIST", "${playlist.tracks.size} TRACKS"), margins(bottom = 7))
        if (playlist.tracks.isEmpty()) {
            val empty = panel()
            empty.addView(text("This collection is empty", 16f, WHITE, true))
            empty.addView(text("Add music from your device. Selected songs will appear here and nowhere else.", 11f, MUTED, false),
                margins(top = 6, bottom = 12))
            empty.addView(actionButton("＋  ADD YOUR FIRST SONG", true) { chooseAudio() })
            body.addView(empty)
        } else {
            playlist.tracks.forEachIndexed { index, track ->
                body.addView(trackRow(playlist.name, index, track), margins(bottom = 7))
            }
        }
        body.addView(playerControls(), margins(top = 15, bottom = 18))
        showBody(body)
    }

    private fun trackRow(
        collection: String,
        index: Int,
        track: JarvisMusicLibraryStore.Track
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(8), dp(9))
            background = rounded(CARD, 14, LINE, 1)
        }
        val number = text(String.format(Locale.getDefault(), "%02d", index + 1), 12f, CYAN, true).apply {
            gravity = Gravity.CENTER
            background = rounded(DARK, 10, Color.TRANSPARENT, 0)
        }
        row.addView(number, LinearLayout.LayoutParams(dp(42), dp(42)))
        val labels = column()
        val display = track.title.substringBeforeLast('.', track.title)
        val format = track.title.substringAfterLast('.', "").uppercase(Locale.ROOT)
        labels.addView(text(display, 13f, WHITE, true))
        labels.addView(text(format.ifBlank { "AUDIO TRACK" }, 9f, MUTED, false), margins(top = 3))
        row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        row.addView(actionButton("PLAY", false) {
            JarvisMusicPlaybackService.playTrack(this, track.title, track.uri)
            Toast.makeText(this, "Playing ${track.title}", Toast.LENGTH_SHORT).show()
        })
        row.addView(actionButton("⋯", false) {
            AlertDialog.Builder(this)
                .setTitle(track.title)
                .setItems(arrayOf("Play this song", "Remove from collection")) { _, choice ->
                    if (choice == 0) JarvisMusicPlaybackService.playTrack(this, track.title, track.uri)
                    else confirmRemoveTrack(collection, track)
                }.show()
        }, LinearLayout.LayoutParams(dp(48), dp(44)).apply { marginStart = dp(5) })
        return row
    }

    private fun playerControls(): View {
        val box = panel()
        box.addView(text("NOW PLAYING CONTROLS", 10f, CYAN, true), margins(bottom = 9))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        row.addView(actionButton("PREVIOUS", false) {
            JarvisMusicPlaybackService.control(this@MusicLibraryActivity, JarvisMusicPlaybackService.ACTION_PREVIOUS)
        }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(4) })
        row.addView(actionButton("PAUSE / RESUME", true) {
            JarvisMusicPlaybackService.control(this@MusicLibraryActivity, JarvisMusicPlaybackService.ACTION_TOGGLE)
        }, LinearLayout.LayoutParams(0, dp(46), 1.25f).apply { marginStart = dp(4); marginEnd = dp(4) })
        row.addView(actionButton("NEXT", false) {
            JarvisMusicPlaybackService.control(this@MusicLibraryActivity, JarvisMusicPlaybackService.ACTION_NEXT)
        }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(4) })
        box.addView(row)
        box.addView(actionButton("STOP PLAYBACK", false) {
            JarvisMusicPlaybackService.control(this@MusicLibraryActivity, JarvisMusicPlaybackService.ACTION_STOP)
        }, margins(top = 7))
        return box
    }

    private fun showCreateCollectionDialog() {
        val input = EditText(this).apply {
            hint = "e.g. Road Trip, Workout, Hindi Hits"
            setSingleLine(true)
            textSize = 15f
            setTextColor(WHITE)
            setHintTextColor(MUTED)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(DARK, 12, LINE, 1)
        }
        val wrapper = column().apply {
            setPadding(dp(18), dp(8), dp(18), dp(4))
            addView(input, LinearLayout.LayoutParams(-1, dp(52)))
        }
        AlertDialog.Builder(this)
            .setTitle("Create a new collection")
            .setMessage("Give your album a name. You can add songs after opening it.")
            .setView(wrapper)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CREATE", null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val name = input.text?.toString().orEmpty()
                        if (JarvisMusicLibraryStore.createPlaylist(this, name)) {
                            selectedPlaylist = name.trim().take(40)
                            screen = Screen.TRACKS
                            dialog.dismiss()
                            render()
                        } else {
                            input.error = "Enter a unique collection name"
                        }
                    }
                }
                dialog.show()
            }
    }

    private fun confirmDelete(name: String) {
        AlertDialog.Builder(this)
            .setTitle("Delete $name?")
            .setMessage("This removes the collection and its track list from JARVIS. Original audio files on your device are not deleted.")
            .setNegativeButton("KEEP", null)
            .setPositiveButton("DELETE") { _, _ ->
                JarvisMusicLibraryStore.deletePlaylist(this, name)
                selectedPlaylist = ""
                screen = Screen.COLLECTIONS
                render()
            }.show()
    }

    private fun confirmRemoveTrack(collection: String, track: JarvisMusicLibraryStore.Track) {
        AlertDialog.Builder(this)
            .setTitle("Remove song?")
            .setMessage("${track.title} will be removed from $collection. The original file will stay on your device.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("REMOVE") { _, _ ->
                JarvisMusicLibraryStore.removeTrack(this, collection, track.uri)
                render()
            }.show()
    }

    private fun chooseAudio() {
        if (selectedPlaylist.isBlank()) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/mp4"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_AUDIO)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_AUDIO || resultCode != RESULT_OK || data == null) return
        val uris = linkedSetOf<Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) uris.add(clip.getItemAt(index).uri)
        }
        if (uris.isEmpty()) return
        var added = 0
        var duplicates = 0
        uris.forEach { uri ->
            runCatching {
                val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                contentResolver.takePersistableUriPermission(uri, flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val title = JarvisMusicLibraryStore.displayName(this, uri)
                if (JarvisMusicLibraryStore.addTrack(this, selectedPlaylist, title, uri)) added++ else duplicates++
            }.onFailure {
                Toast.makeText(this, "Could not add one item: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
        Toast.makeText(
            this,
            when {
                added > 0 -> "$added song(s) added" + if (duplicates > 0) " • $duplicates already existed" else ""
                else -> "No new songs were added"
            },
            Toast.LENGTH_LONG
        ).show()
        render()
    }

    private fun playCollection(name: String) {
        val playlist = JarvisMusicLibraryStore.playlists(this).firstOrNull { it.name == name } ?: return
        if (playlist.tracks.isEmpty()) {
            Toast.makeText(this, "Add songs to this collection first.", Toast.LENGTH_LONG).show()
            return
        }
        JarvisMusicPlaybackService.playLibrary(this, name)
        Toast.makeText(this, "Playing $name", Toast.LENGTH_SHORT).show()
    }

    private fun pageRoot(): LinearLayout = column().apply {
        setPadding(dp(16), dp(13), dp(16), dp(22))
        setBackgroundColor(DARK)
    }

    private fun topBar(title: String, subtitle: String, onBack: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(actionButton("‹", false, 48) { onBack() })
        val titleCol = column()
        titleCol.addView(text("J.A.R.V.I.S", 14f, WHITE, true))
        titleCol.addView(text(title, 9f, CYAN, true), margins(top = 2))
        row.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        row.addView(text(subtitle, 9f, MUTED, true))
        return row
    }

    private fun sectionHeading(title: String, trailing: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(text(title, 11f, CYAN, true), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text(trailing, 9f, MUTED, true))
        return row
    }

    private fun panel() = column().apply {
        setPadding(dp(13), dp(12), dp(13), dp(13))
        background = rounded(CARD, 17, LINE, 1)
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun text(value: String, size: Float, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }

    private fun actionButton(label: String, primary: Boolean, size: Int = -1, click: () -> Unit): Button =
        (if (primary) JarvisUi.primaryButton(this, label, click) else JarvisUi.secondaryButton(this, label, click)).apply {
            if (size > 0) layoutParams = LinearLayout.LayoutParams(dp(size), dp(46))
            else minHeight = dp(46)
        }

    private fun showBody(body: LinearLayout) {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(body)
            setBackgroundColor(DARK)
        }
        JarvisUi.styleTree(body)
        setContentView(scroll)
    }

    private fun rounded(fill: Int, radius: Int, stroke: Int, strokeWidth: Int) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(strokeWidth), stroke)
        }

    private fun margins(top: Int = 0, bottom: Int = 0, left: Int = 0, right: Int = 0) =
        LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(top); bottomMargin = dp(bottom)
            leftMargin = dp(left); rightMargin = dp(right)
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun paletteFor(name: String): Int {
        val value = name.lowercase(Locale.ROOT)
        return when {
            value.contains("happy") || value.contains("party") -> 1
            value.contains("chill") || value.contains("relax") -> 2
            value.contains("focus") || value.contains("study") -> 3
            value.contains("record") -> 4
            value.contains("favorite") || value.contains("love") -> 5
            else -> (name.hashCode().ushr(1) % 6)
        }
    }

    private inner class AlbumArtView(
        context: android.content.Context,
        private val title: String,
        private val palette: Int
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val palettes = arrayOf(
            intArrayOf(Color.rgb(13, 61, 86), Color.rgb(39, 157, 176)),
            intArrayOf(Color.rgb(120, 48, 84), Color.rgb(245, 137, 94)),
            intArrayOf(Color.rgb(16, 76, 93), Color.rgb(31, 164, 156)),
            intArrayOf(Color.rgb(38, 42, 87), Color.rgb(110, 104, 206)),
            intArrayOf(Color.rgb(37, 60, 94), Color.rgb(67, 144, 183)),
            intArrayOf(Color.rgb(88, 42, 83), Color.rgb(190, 101, 149))
        )

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val colors = palettes[Math.floorMod(palette, palettes.size)]
            val bounds = RectF(0f, 0f, w, h)
            paint.shader = LinearGradient(0f, 0f, w, h, colors[0], colors[1], Shader.TileMode.CLAMP)
            canvas.drawRoundRect(bounds, dp(14).toFloat(), dp(14).toFloat(), paint)
            paint.shader = null

            paint.color = Color.argb(34, 255, 255, 255)
            canvas.drawCircle(w * 0.78f, h * 0.22f, minOf(w, h) * 0.42f, paint)
            paint.color = Color.argb(28, 5, 12, 24)
            canvas.drawCircle(w * 0.2f, h * 0.94f, minOf(w, h) * 0.5f, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1).toFloat() * 1.2f
            paint.color = Color.argb(110, 235, 248, 255)
            val cx = w * 0.72f
            val cy = h * 0.43f
            val radius = minOf(w, h) * 0.22f
            canvas.drawCircle(cx, cy, radius, paint)
            canvas.drawCircle(cx, cy, radius * 0.65f, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(185, 245, 251, 255)
            canvas.drawCircle(cx, cy, radius * 0.1f, paint)

            paint.textAlign = Paint.Align.LEFT
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            paint.textSize = dp(10).toFloat()
            paint.color = Color.argb(210, 255, 255, 255)
            canvas.drawText("J.A.R.V.I.S  •  AUDIO", dp(13).toFloat(), dp(21).toFloat(), paint)
            paint.textSize = minOf(dp(22).toFloat(), w * 0.105f)
            paint.color = Color.WHITE
            val lines = title.chunked(17).take(2)
            lines.forEachIndexed { index, line ->
                canvas.drawText(line, dp(13).toFloat(), h - dp(16 + (lines.size - 1 - index) * 25).toFloat(), paint)
            }
            paint.style = Paint.Style.FILL
        }
    }

    companion object {
        private const val REQUEST_AUDIO = 9501
        private const val STATE_SELECTED = "selected_collection"
        private const val STATE_SCREEN = "music_screen"
        private const val DARK = 0xff07111f.toInt()
        private const val CARD = 0xff101e34.toInt()
        private const val LINE = 0xff294d67.toInt()
        private const val WHITE = 0xffedf6ff.toInt()
        private const val MUTED = 0xff9bafc5.toInt()
        private const val CYAN = 0xff53ddf4.toInt()
    }
}
