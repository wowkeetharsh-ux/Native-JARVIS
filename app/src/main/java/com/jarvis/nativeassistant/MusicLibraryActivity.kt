package com.jarvis.nativeassistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.*

class MusicLibraryActivity : Activity() {
    private lateinit var playlistSpinner: Spinner
    private lateinit var playlistName: EditText
    private lateinit var tracksContainer: LinearLayout
    private var selectedPlaylist = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            setBackgroundColor(0xff07101f.toInt())
        }
        root.addView(TextView(this).apply {
            text = "J.A.R.V.I.S • MUSIC LIBRARY"
            textSize = 20f; setTextColor(0xffe8f3ff.toInt())
        })
        root.addView(TextView(this).apply {
            text = "अपनी downloaded audio या MP4 files को Sad, Happy, Romantic जैसी playlists में रखें। Voice Code से पूरी playlist चलाएँ।"
            textSize = 12f; setTextColor(0xffa9bbd2.toInt()); setPadding(0, 8, 0, 12)
        })
        playlistName = EditText(this).apply {
            hint = "New library name (e.g. Sad, Happy, Romantic)"
            setSingleLine(true); setTextColor(0xff101820.toInt())
        }
        root.addView(playlistName)
        root.addView(Button(this).apply {
            text = "CREATE MUSIC LIBRARY"
            setOnClickListener {
                val name = playlistName.text.toString()
                if (JarvisMusicLibraryStore.createPlaylist(this@MusicLibraryActivity, name)) {
                    playlistName.text.clear()
                    refresh()
                    Toast.makeText(this@MusicLibraryActivity, "Music library बन गई।", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this@MusicLibraryActivity, "नाम खाली या पहले से मौजूद है।", Toast.LENGTH_SHORT).show()
            }
        })
        playlistSpinner = Spinner(this)
        root.addView(playlistSpinner)
        root.addView(Button(this).apply {
            text = "＋ ADD DOWNLOADED SONG / MP4"
            setOnClickListener { chooseAudio() }
        })
        root.addView(Button(this).apply {
            text = "▶ PLAY SELECTED LIBRARY"
            setOnClickListener { playSelectedLibrary() }
        })
        root.addView(Button(this).apply {
            text = "DELETE SELECTED LIBRARY"
            setOnClickListener {
                val name = selectedPlaylist
                if (name.isNotBlank()) AlertDialog.Builder(this@MusicLibraryActivity)
                    .setTitle("Delete $name library?")
                    .setNegativeButton("CANCEL", null)
                    .setPositiveButton("DELETE") { _, _ ->
                        JarvisMusicLibraryStore.deletePlaylist(this@MusicLibraryActivity, name)
                        refresh()
                    }.show()
            }
        })
        root.addView(TextView(this).apply {
            text = "SONGS IN SELECTED LIBRARY"
            setTextColor(0xff63d7ee.toInt()); setPadding(0, 16, 0, 6)
        })
        tracksContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(tracksContainer)
        root.addView(Button(this).apply {
            text = "NEXT TRACK"
            setOnClickListener { JarvisMusicPlaybackService.control(this@MusicLibraryActivity, JarvisMusicPlaybackService.ACTION_NEXT) }
        })
        root.addView(Button(this).apply {
            text = "PAUSE / RESUME"
            setOnClickListener { JarvisMusicPlaybackService.control(this@MusicLibraryActivity, JarvisMusicPlaybackService.ACTION_TOGGLE) }
        })
        root.addView(Button(this).apply {
            text = "STOP MUSIC"
            setOnClickListener { JarvisMusicPlaybackService.control(this@MusicLibraryActivity, JarvisMusicPlaybackService.ACTION_STOP) }
        })
        root.addView(Button(this).apply { text = "BACK"; setOnClickListener { finish() } })
        JarvisUi.styleTree(root)
        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    private fun selected(): String = selectedPlaylist.ifBlank {
        playlistSpinner.selectedItem?.toString().orEmpty()
    }

    private fun chooseAudio() {
        if (selected().isBlank()) {
            Toast.makeText(this, "पहले एक Music Library बनाएँ।", Toast.LENGTH_LONG).show()
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/mp4", "video/*"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_AUDIO)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_AUDIO || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            contentResolver.takePersistableUriPermission(uri, flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val added = JarvisMusicLibraryStore.addTrack(this, selected(), JarvisMusicLibraryStore.displayName(this, uri), uri)
            Toast.makeText(this, if (added) "Song library में जोड़ दिया।" else "Song पहले से जोड़ा हुआ है।", Toast.LENGTH_LONG).show()
            refreshTracks()
        }.onFailure {
            Toast.makeText(this, "इस audio file को जोड़ नहीं सके: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun playSelectedLibrary() {
        val name = selected()
        if (name.isBlank()) return
        JarvisMusicPlaybackService.playLibrary(this, name)
    }

    private fun refresh() {
        val names = JarvisMusicLibraryStore.playlists(this).map { it.name }
        playlistSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        if (selectedPlaylist !in names) selectedPlaylist = names.firstOrNull().orEmpty()
        val index = names.indexOf(selectedPlaylist)
        if (index >= 0) playlistSpinner.setSelection(index)
        playlistSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                selectedPlaylist = names.getOrNull(position).orEmpty()
                refreshTracks()
            }
        }
        refreshTracks()
    }

    private fun refreshTracks() {
        tracksContainer.removeAllViews()
        val tracks = JarvisMusicLibraryStore.tracks(this, selected())
        if (tracks.isEmpty()) {
            tracksContainer.addView(TextView(this).apply {
                text = "इस library में अभी कोई song नहीं है।"
                setTextColor(0xffa9bbd2.toInt())
            })
            return
        }
        tracks.forEachIndexed { index, track ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(4, 6, 4, 6)
            }
            row.addView(TextView(this).apply {
                text = "${index + 1}. ${track.title}"
                setTextColor(0xffe4edf9.toInt()); textSize = 13f
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Button(this).apply {
                text = "PLAY"
                setOnClickListener { JarvisMusicPlaybackService.playTrack(this@MusicLibraryActivity, track.title, track.uri) }
            })
            row.addView(Button(this).apply {
                text = "REMOVE"
                setOnClickListener {
                    JarvisMusicLibraryStore.removeTrack(this@MusicLibraryActivity, selected(), track.uri)
                    refreshTracks()
                }
            })
            tracksContainer.addView(row)
        }
    }

    companion object { private const val REQUEST_AUDIO = 9501 }
}
