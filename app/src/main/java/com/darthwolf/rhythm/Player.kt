package com.darthwolf.rhythm

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

private val PRESETS = linkedMapOf(
    "Normal" to listOf(0, 0, 0, 0, 0), "Bass Boost" to listOf(8, 5, 1, 0, 0), "Vocal" to listOf(-2, 0, 4, 3, 0),
    "Rock" to listOf(5, 2, -1, 2, 5), "Dance" to listOf(6, 1, 1, 4, 2), "Pop" to listOf(-1, 3, 3, 0, 2)
)

private fun findLyrics(title: String, artist: String, seconds: Float): String? = runCatching {
    val query = Uri.encode("$artist $title".replace(Regex("\\(.*?\\)|\\[.*?]|_"), " ").trim())
    val link = URL("https://lrclib.net/api/search?q=$query").openConnection() as HttpURLConnection
    link.connectTimeout = 8000; link.readTimeout = 8000
    val list = JSONArray(link.inputStream.bufferedReader().use { it.readText() })
    (0 until list.length()).map { list.getJSONObject(it) }
        .filter { kotlin.math.abs(it.optDouble("duration") - seconds) < 8 }
        .firstNotNullOfOrNull { o -> listOf("syncedLyrics", "plainLyrics").firstNotNullOfOrNull { k -> if (o.isNull(k)) null else o.optString(k).ifBlank { null } } }
}.getOrNull()

/** Returns each line with its start time in seconds, or null for plain text. */
private fun parseLyrics(text: String): List<Pair<Float?, String>> = text.lines().map { line ->
    val m = Regex("^\\[(\\d+):(\\d+(?:\\.\\d+)?)](.*)").find(line)
    if (m == null) null to line else (m.groupValues[1].toInt() * 60 + m.groupValues[2].toFloat()) to m.groupValues[3]
}

@Composable
fun NowPlaying(modifier: Modifier) {
    val c = LocalContext.current
    var tab by remember { mutableStateOf("Player") }
    var position by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { if (!dragging) position = Deck.position; delay(300) } }
    val song = Deck.current
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf("Player", "Lyrics", "EQ", "Sound", "Queue").forEach { name -> Glass(if (tab == name) "● $name" else name) { tab = name } }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            if (song == null) Text("Nothing playing", color = Color.White) else when (tab) {
                "Lyrics" -> Lyrics(song, position)
                "EQ" -> Equalizer()
                "Sound" -> Sound()
                "Queue" -> LazyColumn(Modifier.fillMaxSize()) {
                    items(Deck.queued.size) { n -> val s = Deck.queued[n]; NeonCard(s.name, s.artist, if (s == song) Cyan else Purple, Modifier.fillMaxWidth()) { Deck.jump(n) } }
                }
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(painterResource(R.drawable.dw_logo), "Darthwolf logo", Modifier.weight(1f, false).aspectRatio(1f).clip(RoundedCornerShape(24.dp)))
                    Text(song.name, color = Color.White, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artist.ifEmpty { "Unknown artist" }, color = Cyan)
                    Row {
                        Glass(if (song.uri.toString() in Store.favorites) "♥ Liked" else "♡ Like") { Store.favorite(c, song) }
                        AddToPlaylist(song)
                    }
                }
            }
        }
        val length = maxOf(1f, Deck.duration)
        Slider(position.coerceIn(0f, length), { dragging = true; position = it }, valueRange = 0f..length, onValueChangeFinished = { Deck.seek(position); dragging = false })
        Text("${clock(position)} / ${clock(Deck.duration)}", color = Color.White)
        Row { Glass("↺10") { Deck.skip(-10) }; Glass("⏮") { Deck.previous() }; Glass(if (Deck.playing) "Pause" else "Play") { Deck.toggle() }; Glass("⏭") { Deck.next() }; Glass("10↻") { Deck.skip(10) } }
        Row { Glass(if (Deck.shuffle) "Shuffle on" else "Shuffle off") { Deck.toggleShuffle() }; Glass(if (Deck.repeat) "Repeat one" else "Repeat all") { Deck.toggleRepeat() } }
    }
}

@Composable
private fun AddToPlaylist(song: Song) {
    val c = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    Glass("+ Playlist") { open = true }
    if (open) AlertDialog(onDismissRequest = { open = false }, confirmButton = { TextButton({ open = false }) { Text("Done") } }, title = { Text("Playlists") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Store.playlists.forEach { (list, ids) -> TextButton({ Store.toggle(c, list, song) }) { Text((if (song.uri.toString() in ids) "✓ " else "+ ") + list) } }
            OutlinedTextField(name, { name = it }, label = { Text("New playlist") }, singleLine = true)
            TextButton({ val n = name.trim(); if (n.isNotEmpty()) { Store.create(c, n); if (song.uri.toString() !in (Store.playlists[n] ?: emptyList())) Store.toggle(c, n, song); name = "" } }) { Text("Create and add") }
        }
    })
}

@Composable
private fun Lyrics(song: Song, position: Float) {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("lyrics", Context.MODE_PRIVATE) }
    val key = song.uri.toString()
    var text by remember(key) { mutableStateOf(prefs.getString(key, null)) }
    var status by remember(key) { mutableStateOf("Searching for lyrics…") }
    var editing by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (text == null) {
            val length = Deck.duration
            val found = withContext(Dispatchers.IO) { findLyrics(song.name, song.artist, length) }
            if (found != null) { text = found; prefs.edit().putString(key, found).apply() } else status = "No lyrics found. You can paste them yourself."
        }
    }
    val lines = remember(text) { parseLyrics(text ?: "") }
    val current = lines.indexOfLast { it.first != null && it.first!! <= position }
    val state = rememberLazyListState()
    LaunchedEffect(current) { if (current > 2) state.animateScrollToItem(current - 2) }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Glass("Paste or edit lyrics") { editing = true }
        if (text.isNullOrBlank()) Text(status, color = Color.White)
        else LazyColumn(state = state, horizontalAlignment = Alignment.CenterHorizontally) {
            items(lines.size) { n -> Text(lines[n].second.ifBlank { "♪" }, Modifier.padding(6.dp), color = if (n == current) Cyan else Color(0xBBFFFFFF), fontSize = if (n == current) 22.sp else 16.sp) }
        }
    }
    if (editing) {
        var draft by remember { mutableStateOf(text ?: "") }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text("Lyrics") },
            text = { OutlinedTextField(draft, { draft = it }, Modifier.height(260.dp)) },
            confirmButton = { TextButton({ text = draft; prefs.edit().putString(key, draft).apply(); editing = false }) { Text("Save") } })
    }
}

@Composable
private fun Equalizer() {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("dwr", Context.MODE_PRIVATE) }
    val bands = remember { prefs.getString("eqBands", "")!!.split(",").mapNotNull { it.toIntOrNull() } }
    var on by remember { mutableStateOf(prefs.getBoolean("eqOn", false)) }
    val levels = remember { mutableStateListOf<Float>().apply { addAll(List(bands.size) { prefs.getFloat("eq$it", 0f) }) } }
    var bass by remember { mutableFloatStateOf(prefs.getFloat("bass", 0f)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)) {
        Toggle("Equalizer", on) { on = it; prefs.edit().putBoolean("eqOn", it).apply() }
        if (bands.isEmpty()) Text("This phone didn’t offer an equalizer.", color = Color.White)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            PRESETS.forEach { (name, curve) -> Glass(name) {
                val edit = prefs.edit()
                levels.indices.forEach { i -> levels[i] = curve[i * 4 / maxOf(1, levels.size - 1)].toFloat(); edit.putFloat("eq$i", levels[i]) }
                on = true; edit.putBoolean("eqOn", true).apply()
            } }
        }
        levels.indices.forEach { i ->
            Text(if (bands[i] >= 1000) "${bands[i] / 1000} kHz" else "${bands[i]} Hz", color = Cyan)
            Slider(levels[i], { levels[i] = it; on = true; prefs.edit().putFloat("eq$i", it).putBoolean("eqOn", true).apply() }, valueRange = -12f..12f)
        }
        Text("Bass boost", color = Cyan)
        Slider(bass, { bass = it; on = true; prefs.edit().putFloat("bass", it).putBoolean("eqOn", true).apply() }, valueRange = 0f..1000f)
    }
}

@Composable
private fun Sound() {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("dwr", Context.MODE_PRIVATE) }
    var speed by remember { mutableFloatStateOf(prefs.getFloat("speed", 1f)) }
    var pitch by remember { mutableFloatStateOf(prefs.getFloat("pitch", 1f)) }
    var timer by remember { mutableStateOf("Off") }
    fun apply() { prefs.edit().putFloat("speed", speed).putFloat("pitch", pitch).apply(); Deck.params(speed, pitch) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)) {
        Text("Speed ${"%.2f".format(speed)}×", color = Color.White)
        Slider(speed, { speed = it }, valueRange = .5f..2f, onValueChangeFinished = { apply() })
        Text("Pitch ${"%.2f".format(pitch)}×", color = Color.White)
        Slider(pitch, { pitch = it }, valueRange = .5f..2f, onValueChangeFinished = { apply() })
        Glass("Reset speed and pitch") { speed = 1f; pitch = 1f; apply() }
        Text("Sleep timer: $timer", color = Color.White)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf(0, 15, 30, 45, 60).forEach { m -> Glass(if (m == 0) "Off" else "$m min") {
                timer = if (m == 0) "Off" else "stops $m minutes after you chose it"
                prefs.edit().putLong("sleepAt", if (m == 0) 0L else System.currentTimeMillis() + m * 60000L).apply()
            } }
        }
    }
}

@Composable
fun Playlists(songs: List<Song>, modifier: Modifier, play: (List<Song>) -> Unit) {
    val c = LocalContext.current
    var name by remember { mutableStateOf("") }
    val byId = remember(songs.size) { songs.associateBy { it.uri.toString() } }
    LazyColumn(modifier.fillMaxWidth()) {
        item { NeonCard("♥ Favorites", "${Store.favorites.size} songs", Pink, Modifier.fillMaxWidth()) { play(Store.favorites.mapNotNull { byId[it] }) } }
        item { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("New playlist name") }, singleLine = true); Glass("Create playlist") { Store.create(c, name.trim()); name = "" } }
        items(Store.playlists.keys.toList()) { list ->
            val ids = Store.playlists[list] ?: emptyList()
            Row(verticalAlignment = Alignment.CenterVertically) {
                NeonCard(list, "${ids.size} songs. Add songs from Now Playing.", Purple, Modifier.weight(1f)) { play(ids.mapNotNull { byId[it] }) }
                Glass("✕") { Store.delete(c, list) }
            }
        }
    }
}
