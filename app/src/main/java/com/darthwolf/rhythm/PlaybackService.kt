package com.darthwolf.rhythm

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.*
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** Keeps music playing in the background and provides notification and lock screen controls. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val rewind = SessionCommand("rewind", Bundle.EMPTY)
    private val shuffle = SessionCommand("shuffle", Bundle.EMPTY)
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var soundListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var equalizer: Equalizer? = null
    private var bass: BassBoost? = null
    private val handler = Handler(Looper.getMainLooper())
    private val sleep = Runnable { session?.player?.pause() }

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_LOCAL).build()
        val prefs = getSharedPreferences("dwr", Context.MODE_PRIVATE)
        val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        // "Play alongside other apps" means we do not take audio focus
        fun applyFocus() = player.setAudioAttributes(attributes, !prefs.getBoolean("mix", false))
        applyFocus()
        listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "mix") applyFocus() }
        prefs.registerOnSharedPreferenceChangeListener(listener)

        val audioId = (getSystemService(Context.AUDIO_SERVICE) as AudioManager).generateAudioSessionId()
        player.setAudioSessionId(audioId)
        equalizer = runCatching { Equalizer(0, audioId) }.getOrNull()
        bass = runCatching { BassBoost(0, audioId) }.getOrNull()
        equalizer?.let { eq -> prefs.edit().putString("eqBands", (0 until eq.numberOfBands).joinToString(",") { (eq.getCenterFreq(it.toShort()) / 1000).toString() }).apply() }
        fun applySound() = runCatching {
            val on = prefs.getBoolean("eqOn", false)
            equalizer?.let { eq ->
                val range = eq.bandLevelRange
                for (i in 0 until eq.numberOfBands) eq.setBandLevel(i.toShort(), (prefs.getFloat("eq$i", 0f) * 100).toInt().coerceIn(range[0].toInt(), range[1].toInt()).toShort())
                eq.setEnabled(on)
            }
            bass?.let { it.setStrength(prefs.getFloat("bass", 0f).toInt().toShort()); it.setEnabled(on) }
        }
        fun applySleep() {
            handler.removeCallbacks(sleep)
            val wait = prefs.getLong("sleepAt", 0L) - System.currentTimeMillis()
            if (wait > 0) handler.postDelayed(sleep, wait)
        }
        applySound(); applySleep()
        soundListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != null && (key.startsWith("eq") && key != "eqBands" || key == "bass")) applySound()
            if (key == "sleepAt") applySleep()
        }
        prefs.registerOnSharedPreferenceChangeListener(soundListener)

        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val buttons = ImmutableList.of(
            CommandButton.Builder().setDisplayName("Back 10 seconds").setIconResId(android.R.drawable.ic_media_rew).setSessionCommand(rewind).build(),
            CommandButton.Builder().setDisplayName("Shuffle").setIconResId(android.R.drawable.ic_menu_rotate).setSessionCommand(shuffle).build()
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open).setCustomLayout(buttons)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                    MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(rewind).add(shuffle).build())
                        .build()
                override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
                    Futures.immediateFuture(mediaItems.map { it.buildUpon().setUri(it.mediaId).build() }.toMutableList())
                override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                    val p = session.player
                    if (customCommand.customAction == "rewind") p.seekTo(maxOf(0L, p.currentPosition - 10000L))
                    if (customCommand.customAction == "shuffle") p.shuffleModeEnabled = !p.shuffleModeEnabled
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0 || !getSharedPreferences("dwr", Context.MODE_PRIVATE).getBoolean("background", true)) {
            p?.stop(); stopSelf()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(sleep)
        equalizer?.release(); bass?.release()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}
