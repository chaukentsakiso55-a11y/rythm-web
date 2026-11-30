package com.darthwolf.rhythm

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

val Cyan = Color(0xFF19D3FF); val Purple = Color(0xFFA855F7); val Pink = Color(0xFFFF3DCB)

class MainActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContent { MaterialTheme(darkColorScheme()) { App() } }
    }
    override fun onStop() {
        super.onStop()
        if (Deck.gaming || !getSharedPreferences("dwr", Context.MODE_PRIVATE).getBoolean("background", true)) Deck.pause()
    }
}

@Composable
fun Glass(label: String, modifier: Modifier = Modifier, click: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(modifier.padding(4.dp).clip(shape).background(Color(0x1AFFFFFF)).border(1.dp, Color(0x44FFFFFF), shape).clickable(onClick = click).padding(14.dp), Alignment.Center) {
        Text(label, color = Color.White)
    }
}

@Composable
fun Logo(size: Dp) = Image(painterResource(R.drawable.dw_logo), "Darthwolf logo", Modifier.size(size).clip(CircleShape))

@Composable
fun Background() {
    val a by rememberInfiniteTransition(label = "bg").animateFloat(0f, 1f, infiniteRepeatable(tween(9000), RepeatMode.Reverse), label = "orb")
    Canvas(Modifier.fillMaxSize().background(Color(0xFF090A12))) {
        listOf(Cyan to Offset(size.width * a, size.height * .2f), Purple to Offset(size.width * (1 - a), size.height * .55f), Pink to Offset(size.width * .5f, size.height * (.7f + .3f * a))).forEach { (c, p) ->
            drawCircle(Brush.radialGradient(listOf(c.copy(alpha = .25f), Color.Transparent), p, size.width * .8f), size.width * .8f, p)
        }
    }
}

@Composable
fun NeonCard(title: String, sub: String, color: Color, modifier: Modifier = Modifier, click: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.padding(5.dp).clip(shape).background(Brush.linearGradient(listOf(color.copy(alpha = .35f), Color(0x66100828)))).border(1.dp, color, shape).clickable(onClick = click).padding(16.dp)) {
        Text(title, color = Color.White, fontWeight = FontWeight.Bold)
        if (sub.isNotEmpty()) Text(sub, color = Color(0xBBFFFFFF), fontSize = 12.sp)
    }
}

@Composable
fun Toggle(label: String, value: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Color.White); Switch(value, change)
    }

fun clock(s: Float) = "%d:%02d".format(s.toInt() / 60, s.toInt() % 60)

@Composable
fun App() {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("dwr", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var screen by remember { mutableStateOf("load") }
    var gameKind by remember { mutableStateOf("endless") }
    val songs = remember { mutableStateListOf<Song>() }
    val picked = remember { mutableStateListOf<Song>() }
    var query by remember { mutableStateOf("") }
    var hop by remember { mutableStateOf(false) }
    var ball by remember { mutableStateOf(prefs.getString("ball", "Glass")!!) }
    var difficulty by remember { mutableStateOf(prefs.getString("difficulty", "Normal")!!) }
    var style by remember { mutableStateOf(prefs.getString("style", "Catch")!!) }
    var sort by remember { mutableIntStateOf(0) }
    var background by remember { mutableStateOf(prefs.getBoolean("background", true)) }
    var mix by remember { mutableStateOf(prefs.getBoolean("mix", false)) }
    val sorts = listOf("A to Z", "Z to A", "Biggest", "Smallest", "Newest", "Oldest")
    val audio = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    val wanted = if (Build.VERSION.SDK_INT >= 33) arrayOf(audio, Manifest.permission.POST_NOTIFICATIONS) else arrayOf(audio)
    fun allowed() = c.checkSelfPermission(audio) == android.content.pm.PackageManager.PERMISSION_GRANTED
    fun add(list: List<Song>) { val known = songs.mapTo(HashSet()) { it.uri }; songs.addAll(list.filter { known.add(it.uri) }) }
    // Scanning runs off the main thread so screens never freeze
    fun scan() = scope.launch {
        val found = withContext(Dispatchers.IO) {
            val imports = prefs.getStringSet("imports", emptySet())!!.mapNotNull { importedSong(c, android.net.Uri.parse(it)) }
            imports + if (allowed()) runCatching { phoneSongs(c) }.getOrDefault(emptyList()) else emptyList()
        }
        add(found)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { scan() }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { runCatching { c.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        prefs.edit().putStringSet("imports", prefs.getStringSet("imports", emptySet())!! + uris.map { it.toString() }).apply()
        scan()
    }
    LaunchedEffect(Unit) {
        Deck.connect(c)
        Store.load(c)
        if (!prefs.getBoolean("asked", false)) { prefs.edit().putBoolean("asked", true).apply(); ask.launch(wanted) } else scan()
        delay(600); screen = "choose"
    }
    fun back() {
        screen = when (screen) { "choose", "menu", "music" -> "choose"; "game" -> "menu"; "pick" -> "menu"; else -> "music" }
    }
    BackHandler(screen != "choose" && screen != "load") { back() }
    val shown = remember(songs.size, query, sort) {
        val f = songs.filter { it.name.contains(query, true) || it.artist.contains(query, true) }
        when (sort) { 0 -> f.sortedBy { it.name.lowercase() }; 1 -> f.sortedByDescending { it.name.lowercase() }; 2 -> f.sortedByDescending { it.size }; 3 -> f.sortedBy { it.size }; 4 -> f.sortedByDescending { it.modified }; else -> f.sortedBy { it.modified } }
    }
    val wide = Modifier.fillMaxWidth()

    Box(Modifier.fillMaxSize()) {
        Background()
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (screen !in listOf("load", "choose", "game")) Row(wide) { Glass(if (screen == "music") "← Start screen" else "← Back") { back() } }
            when (screen) {
                "load" -> { Spacer(Modifier.weight(1f)); Logo(220.dp); Text("Darthwolf Rhythm", fontSize = 30.sp, color = Color.White); Spacer(Modifier.weight(1f)) }
                "choose" -> {
                    Spacer(Modifier.weight(1f)); Logo(220.dp); Text("Darthwolf Rhythm", fontSize = 32.sp, color = Color.White); Text("Created by Darthwolf", color = Cyan)
                    Spacer(Modifier.height(24.dp))
                    NeonCard("♫  Music Player", "Play, organize, enjoy", Cyan, wide) { screen = "music" }
                    NeonCard("●  Game", "Play to the rhythm", Pink, wide) { screen = "menu" }
                    Spacer(Modifier.weight(1f))
                }
                "music" -> {
                    Text("Darthwolf Rhythm", color = Color.White); Text("Music Player", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.White); Text("Play • Organize • Enjoy", color = Cyan)
                    Spacer(Modifier.height(12.dp)); Logo(150.dp); Spacer(Modifier.height(12.dp))
                    Row(wide) { NeonCard("All Songs", "${songs.size} songs", Cyan, Modifier.weight(1f)) { screen = "library" }; NeonCard("Shuffle", "Play everything", Purple, Modifier.weight(1f)) { if (songs.isNotEmpty()) { val l = songs.shuffled(); Deck.playList(c, l, 0); screen = "player" } } }
                    Row(wide) { NeonCard("Now Playing", Deck.current?.name?.take(18) ?: "Nothing yet", Pink, Modifier.weight(1f)) { if (Deck.current != null) screen = "player" }; NeonCard("Settings", "Background and sound", Purple, Modifier.weight(1f)) { screen = "settings" } }
                    NeonCard("Playlists and Favorites", "${Store.playlists.size} playlists", Cyan, wide) { screen = "playlists" }
                }
                "library", "pick" -> {
                    val picking = screen == "pick"
                    OutlinedTextField(query, { query = it }, wide, label = { Text("Search your music") }, singleLine = true)
                    Row { Glass("Allow / rescan") { ask.launch(wanted) }; Glass("Import") { import.launch(arrayOf("audio/*", "video/*")) }; Glass(sorts[sort]) { sort = (sort + 1) % sorts.size } }
                    if (picking) Glass("Shuffle play", wide) { if (shown.isNotEmpty()) { picked.clear(); picked.addAll(shown); gameKind = "random"; Deck.stop(); screen = "game" } }
                    if (songs.isEmpty()) Text("No songs found. Allow music access or import files.", color = Color.White)
                    LazyColumn(Modifier.weight(1f)) {
                        items(shown.size, key = { shown[it].uri.toString() }) { n ->
                            val s = shown[n]
                            NeonCard(s.name, s.artist.ifEmpty { "Unknown artist" }, if (Deck.current == s) Cyan else Purple, wide) {
                                if (picking) { picked.clear(); picked.add(s); gameKind = "endless"; Deck.stop(); screen = "game" }
                                else { Deck.playList(c, shown, n); screen = "player" }
                            }
                        }
                    }
                }
                "player" -> NowPlaying(Modifier.weight(1f))
                "playlists" -> Playlists(songs, Modifier.weight(1f)) { list -> if (list.isNotEmpty()) { Deck.playList(c, list, 0); screen = "player" } }
                "settings" -> {
                    Text("Settings", fontSize = 28.sp, color = Color.White)
                    Toggle("Keep music playing in the background", background) { background = it; prefs.edit().putBoolean("background", it).apply() }
                    Toggle("Play alongside other apps", mix) { mix = it; prefs.edit().putBoolean("mix", it).apply() }
                    Glass("Allow music and notifications", wide) { ask.launch(wanted) }
                }
                "menu" -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    Logo(200.dp); Text("Darthwolf Rhythm", fontSize = 30.sp, color = Color.White); Spacer(Modifier.height(16.dp))
                    NeonCard("▶  Play", "Choose a song, endless", Cyan, wide) { hop = false; screen = "pick" }
                    NeonCard("●  Hop Tiles", "Steer the ball", Pink, wide) { hop = true; screen = "pick" }
                    NeonCard("Ball: $ball", "Tap to change", Cyan, wide) { ball = BALLS[(BALLS.indexOf(ball) + 1) % BALLS.size]; prefs.edit().putString("ball", ball).apply() }
                    Canvas(Modifier.size(70.dp)) { drawBall(ball, center, size.minDimension * .35f, 0f) }
                    NeonCard("Difficulty: $difficulty", "Tap to change", Purple, wide) {
                        difficulty = DIFFICULTIES[(DIFFICULTIES.indexOf(difficulty) + 1) % DIFFICULTIES.size]; prefs.edit().putString("difficulty", difficulty).apply()
                    }
                    NeonCard("Tile style: $style", "Tap to change", Purple, wide) {
                        style = if (style == "Catch") "Line" else "Catch"; prefs.edit().putString("style", style).apply()
                    }
                }
                else -> if (hop) HopScreen(picked.toList(), gameKind == "random") { screen = "menu" }
                    else GameScreen(picked.toList(), gameKind == "random") { screen = "menu" }
            }
        }
    }
}
