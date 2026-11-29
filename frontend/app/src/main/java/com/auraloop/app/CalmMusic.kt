package com.auraloop.app

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.SystemClock

/** Plays res/raw/calm_music during the music activity only. */
@Suppress("DEPRECATION", "DiscouragedApi")
class CalmMusic(private val context: Context, private val onChange: (String) -> Unit) {
    private var player: MediaPlayer? = null
    private var active = false
    private var paused = false       // paused by the button or by another app
    private var background = false
    private var missing = false
    private var endsAt = 0L
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focus = AudioManager.OnAudioFocusChangeListener { change ->
        // A call or another app took the sound: wait for a tap to play again.
        if (change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            paused = true
            player?.pause()
            tell()
        }
    }

    /** Called with every status from the backend. */
    fun update(on: Boolean, secondsLeft: Int?) {
        if (!on) return stop()
        if (!active) {
            active = true
            paused = false
            missing = false
            load()
            play()
        }
        if (secondsLeft != null) {
            endsAt = SystemClock.elapsedRealtime() + secondsLeft * 1000L
            // Fade out over the last 5 seconds.
            val volume = (secondsLeft / 5f).coerceIn(0.1f, 1f)
            player?.setVolume(volume, volume)
        }
        tell()
    }

    /** Called every second, so music ends even if the server stops answering. */
    fun tick() {
        if (active && endsAt > 0 && SystemClock.elapsedRealtime() > endsAt + 1000) {
            player?.pause()
        }
    }

    fun toggle() {
        if (!active || player == null) return
        if (player?.isPlaying == true) {
            paused = true
            player?.pause()
        } else {
            paused = false
            play()
        }
        tell()
    }

    fun stop() {
        if (!active && player == null) return
        active = false
        endsAt = 0L
        player?.release()
        player = null
        audio.abandonAudioFocus(focus)
    }

    fun toBackground() {
        background = true
        player?.pause()
    }

    fun toForeground() {
        background = false
        if (active && !paused &&
            (endsAt == 0L || SystemClock.elapsedRealtime() < endsAt)) play()
        if (active) tell()
    }

    private fun load() {
        val id = context.resources.getIdentifier("calm_music", "raw", context.packageName)
        player = if (id == 0) null else MediaPlayer.create(context, id)
        player?.isLooping = true     // short tracks repeat until the activity ends
        missing = player == null
    }

    private fun play() {
        val ready = player ?: return
        if (paused || background) return
        val granted = audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) ready.start() else paused = true
    }

    private fun tell() {
        onChange(when {
            missing -> "Music file could not be played"
            player?.isPlaying == true -> "Pause music"
            else -> "Play music"
        })
    }
}
