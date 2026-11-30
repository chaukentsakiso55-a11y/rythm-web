package com.darthwolf.rhythm

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import java.nio.ByteOrder
import kotlin.math.sqrt

data class Beat(val t: Float, val strength: Float, val hold: Float)
data class Song(val uri: Uri, val name: String, val size: Long, val modified: Long, val artist: String = "")

fun phoneSongs(c: Context): List<Song> {
    val out = mutableListOf<Song>()
    val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf("_id", "title", "_size", "date_modified", "artist")
    c.contentResolver.query(base, cols, "is_music != 0", null, null)?.use {
        while (it.moveToNext()) out += Song(Uri.withAppendedPath(base, it.getString(0)), it.getString(1) ?: "Unknown", it.getLong(2), it.getLong(3), it.getString(4)?.takeUnless { a -> a == "<unknown>" } ?: "")
    }
    return out
}

fun importedSong(c: Context, uri: Uri): Song? = runCatching {
    c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst()) Song(uri, it.getString(0).substringBeforeLast('.'), it.getLong(1), 0) else null
    }
}.getOrNull()

object Deck {
    private var player: MediaController? = null
    private var connecting = false
    private var waiting: (() -> Unit)? = null
    private var done: (() -> Unit)? = null
    private var queue = listOf<Song>()
    val queued get() = queue
    var gaming = false
    var current by mutableStateOf<Song?>(null)
    var playing by mutableStateOf(false)
    var shuffle by mutableStateOf(false)
    var repeat by mutableStateOf(false)
    val position get() = (player?.currentPosition ?: 0L) / 1000f
    val duration get() = maxOf(0L, player?.duration ?: 0L) / 1000f

    fun connect(c: Context) {
        if (player != null || connecting) return
        connecting = true
        val app = c.applicationContext
        val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
        future.addListener({
            connecting = false
            val p = runCatching { future.get() }.getOrNull() ?: return@addListener
            player = p
            p.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    playing = player.isPlaying
                    shuffle = player.shuffleModeEnabled
                    repeat = player.repeatMode == Player.REPEAT_MODE_ONE
                    current = queue.firstOrNull { it.uri.toString() == player.currentMediaItem?.mediaId }
                }
                override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) done?.invoke() }
            })
            waiting?.invoke(); waiting = null
        }, ContextCompat.getMainExecutor(app))
    }

    private fun item(s: Song) = MediaItem.Builder().setMediaId(s.uri.toString()).setUri(s.uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(s.name).setArtist(s.artist.ifBlank { "Darthwolf Rhythm" }).build()).build()

    fun playList(c: Context, songs: List<Song>, index: Int, speed: Float = 1f, onEnd: (() -> Unit)? = null) {
        if (songs.isEmpty()) return
        val action: () -> Unit = {
            player?.let { p ->
                queue = songs; done = onEnd; current = songs[index]
                p.setMediaItems(songs.map { item(it) }, index, 0L)
                p.repeatMode = if (onEnd == null) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
                if (onEnd != null) p.shuffleModeEnabled = false
                val prefs = c.applicationContext.getSharedPreferences("dwr", Context.MODE_PRIVATE)
                p.playbackParameters = if (onEnd == null) PlaybackParameters(prefs.getFloat("speed", 1f), prefs.getFloat("pitch", 1f)) else PlaybackParameters(speed, 1f)
                p.prepare(); p.play()
            }
        }
        if (player == null) { waiting = action; connect(c) } else action()
    }
    fun play(c: Context, s: Song, speed: Float = 1f, onEnd: () -> Unit = {}) = playList(c, listOf(s), 0, speed, onEnd)
    fun jump(index: Int) { player?.let { if (index < it.mediaItemCount) { it.seekTo(index, 0L); it.play() } } }
    fun params(speed: Float, pitch: Float) { player?.playbackParameters = PlaybackParameters(speed, pitch) }
    fun speed(value: Float) { player?.setPlaybackSpeed(value) }
    fun toggle() { player?.let { if (it.isPlaying) it.pause() else it.play() } }
    fun pause() { player?.pause() }
    fun next() { player?.seekToNextMediaItem() }
    fun previous() { player?.seekToPrevious() }
    fun skip(seconds: Int) { player?.let { it.seekTo(maxOf(0L, it.currentPosition + seconds * 1000L)) } }
    fun seek(sec: Float) { player?.seekTo((sec * 1000).toLong()) }
    fun toggleShuffle() { player?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    fun toggleRepeat() { player?.let { it.repeatMode = if (it.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_ONE } }
    fun stop() { done = null; waiting = null; player?.stop(); player?.clearMediaItems(); current = null; playing = false }
}

/** Decodes the file and returns the times (seconds) where the sound energy jumps. */
fun detectBeats(c: Context, uri: Uri): List<Beat> {
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        ex.setDataSource(c, uri, null)
        val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        ex.selectTrack(track)
        val format = ex.getTrackFormat(track)
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val d = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec = d
        d.configure(format, null, null, 0); d.start()
        val flux = ArrayList<Float>()
        val energy = ArrayList<Float>()
        var sum = 0.0; var n = 0; var last = 0f
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var idle = 0
        while (idle < 500) {
            if (!inputDone) {
                val i = d.dequeueInputBuffer(5000)
                if (i >= 0) {
                    val len = ex.readSampleData(d.getInputBuffer(i)!!, 0)
                    if (len < 0) { d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                    else { d.queueInputBuffer(i, 0, len, ex.sampleTime, 0); ex.advance() }
                }
            }
            val o = d.dequeueOutputBuffer(info, 5000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                rate = d.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = d.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else if (o >= 0) {
                idle = 0
                val b = d.getOutputBuffer(o)!!
                b.position(info.offset); b.limit(info.offset + info.size)
                val pcm = b.order(ByteOrder.nativeOrder()).asShortBuffer()
                var j = 0
                while (j < pcm.limit()) {
                    val v = pcm.get(j) / 32768.0
                    sum += v * v
                    if (++n == 1024) { val e = sqrt(sum / n).toFloat(); flux.add(maxOf(0f, e - last)); energy.add(e); last = e; sum = 0.0; n = 0 }
                    j += channels
                }
                d.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            } else idle++
        }
        val fps = rate / 1024f
        val found = ArrayList<Pair<Int, Float>>()
        for (f in 2 until flux.size - 2) {
            val from = maxOf(0, f - 40); val to = minOf(flux.size, f + 40)
            var mean = 0f; for (k in from until to) mean += flux[k]; mean /= (to - from)
            if (flux[f] > mean * 1.4f && flux[f] > .004f && (f - 2..f + 2).all { flux[f] >= flux[it] }) found.add(f to (flux[f] - mean))
        }
        return found.mapIndexed { index, (frame, strength) ->
            // a sound that stays loud until the next hit becomes a hold tile
            val end = if (index + 1 < found.size) found[index + 1].first - 5 else energy.size - 1
            val reference = energy[minOf(energy.size - 1, frame + 4)]
            var k = frame + 4
            while (k < end && energy[k] > reference * .6f && k - frame < fps * 2.5f) k++
            val length = (k - frame) / fps
            Beat(frame / fps, strength, if (length >= .45f && reference > .03f) length else 0f)
        }
    } finally { codec?.release(); ex.release() }
}
