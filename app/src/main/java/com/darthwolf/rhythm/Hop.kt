package com.darthwolf.rhythm

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*
import kotlin.random.Random

private class Hop(val t: Float, val x: Float, var done: Boolean = false)

@Composable
fun HopScreen(songs: List<Song>, random: Boolean, exit: () -> Unit) {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("dwr", Context.MODE_PRIVATE) }
    val difficulty = remember { prefs.getString("difficulty", "Normal")!! }
    var index by remember { mutableIntStateOf(if (random) songs.indices.random() else 0) }
    var cycle by remember { mutableIntStateOf(1) }
    var run by remember { mutableIntStateOf(0) }
    var tiles by remember { mutableStateOf<List<Hop>>(emptyList()) }
    var ball by remember { mutableFloatStateOf(0f) }
    var time by remember { mutableFloatStateOf(-1f) }
    var speed by remember { mutableFloatStateOf(1f) }
    var score by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("Preparing the beat…") }
    var over by remember { mutableStateOf(false) }
    var landed by remember { mutableStateOf(-9f) }
    var hits by remember { mutableIntStateOf(0) }
    val ballStyle = remember { prefs.getString("ball", "Glass")!! }

    LaunchedEffect(cycle, run) {
        Deck.stop(); tiles = emptyList(); time = -1f; message = "Preparing the beat…"
        val song = songs[index]
        val beats = withContext(Dispatchers.Default) { runCatching { detectBeats(c, song.uri) }.getOrNull() }
        if (beats.isNullOrEmpty()) { message = "Couldn’t read this song."; return@LaunchedEffect }
        speed = maxOf(speed, minOf(1.6f, 1f + .06f * (cycle - 1)))
        val gap = when (difficulty) { "Easy" -> .5f; "Hard" -> .32f; "Insane" -> .26f; "Chaos" -> .3f; else -> .4f }
        var x = 0f
        tiles = spacedBeats(beats, gap * speed).map { b -> x = (x + Random.nextFloat() - .5f).coerceIn(-.85f, .85f); Hop(b.t, x) }
        message = ""
        Deck.play(c, song, speed) { if (random && songs.size > 1) index = songs.indices.filter { it != index }.random(); cycle++ }
    }
    LaunchedEffect(Unit) {
        var last = 0L; var rise = 0f
        while (true) withFrameNanos { now ->
            val dt = if (last == 0L) 0f else (now - last) / 1e9f
            last = now
            if (Deck.playing && tiles.isNotEmpty() && !over) {
                time = Deck.position
                val next = tiles.firstOrNull { !it.done }
                if (next != null && time >= next.t) {
                    next.done = true
                    // the first tile is a free landing
                    if (next === tiles.first() || abs(ball - next.x) < .5f) {
                        score += if (abs(ball - next.x) < .2f) 100 else 60
                        message = if (abs(ball - next.x) < .2f) "PERFECT" else "GREAT"
                        landed = next.t; hits++
                        if (score > prefs.getInt("hopBest", 0)) prefs.edit().putInt("hopBest", score).apply()
                    } else { over = true; message = "You fell!"; Deck.pause() }
                }
                if (difficulty == "Insane" || difficulty == "Chaos") {
                    rise += dt
                    if (rise >= 5f) { rise = 0f; speed = minOf(1.7f, speed + if (difficulty == "Chaos") .05f else .01f); Deck.speed(speed) }
                }
            }
        }
    }
    DisposableEffect(Unit) { Deck.gaming = true; onDispose { Deck.gaming = false; Deck.stop() } }

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.filter { it.pressed }.forEach { p ->
                    ball = ((p.position.x - size.width / 2f) / (size.width * .26f)).coerceIn(-1.2f, 1.2f)
                }
            }
        }) {
            val sp = size.width * .34f; val horizon = size.height * .33f; val base = size.height * .68f
            val camera = ball * .25f; val now = time
            val look = 1.9f / (speed * speed)
            fun k(z: Float) = 1f / (1f + max(-.24f, z) * 3.2f)
            fun px(x: Float, z: Float) = size.width / 2 + (x - camera) * sp * k(z)
            fun py(z: Float) = horizon + (base - horizon) * k(z)
            val tint = listOf(Color(0xFF16D957), Color(0xFF13CFE0), Color(0xFFD51CFF), Color(0xFFFF3B22), Color(0xFFFF9F12))[(hits / 20) % 5]
            drawRect(Brush.verticalGradient(listOf(Color(0xFF05040C), tint.copy(alpha = .5f), Color(0xFF06050F), tint.copy(alpha = .25f))))
            drawCircle(Color(0xCCFFFFFF), size.width * .16f, Offset(size.width / 2, horizon - size.width * .1f))
            val hills = Path().apply {
                moveTo(0f, horizon + 4)
                for (m in 0..14) lineTo(m * size.width / 14, horizon - size.height * (if (m % 2 == 1) .02f else .05f + .045f * ((m * 7) % 3)) * (if (abs(m - 7) < 2) .35f else 1f))
                lineTo(size.width, horizon + 4); close()
            }
            drawPath(hills, Color(0xFF08061A))
            for (n in tiles.asReversed()) {
                val z = (n.t - now) / speed / look
                if (z > 2f || z < -.23f) continue
                fun corner(side: Float, depth: Float) = Offset(px(n.x, z + depth) + side * sp * .41f * k(z + depth), py(z + depth))
                val shape = Path().apply {
                    val a = corner(-1f, .075f); val b = corner(1f, .075f); val d = corner(1f, -.075f); val e = corner(-1f, -.075f)
                    moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(d.x, d.y); lineTo(e.x, e.y); close()
                }
                drawPath(shape, tint.copy(alpha = if (n.done) 1f else .8f))
                drawPath(shape, Color.White, style = Stroke(max(2f, 8f * k(z))))
                if (!n.done) drawCircle(Color.White, sp * .06f * k(z), Offset(px(n.x, z), py(z)))
                val age = now - landed
                if (n.t == landed && age < .5f) drawCircle(Color.White.copy(alpha = (1f - age * 2).coerceIn(0f, 1f)), sp * (.45f + age), Offset(px(n.x, 0f), base), style = Stroke(6f))
            }
            val i = tiles.indexOfFirst { !it.done }
            val progress = if (i > 0) ((now - tiles[i - 1].t) / (tiles[i].t - tiles[i - 1].t)).coerceIn(0f, 1f) else .5f
            val radius = size.width * .06f
            val y = if (over) base + size.height * .2f else base - radius - sin(progress * PI.toFloat()) * size.height * .12f
            drawBall(ballStyle, Offset(px(ball, 0f), y), radius, now)
        }
        Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row { Glass("Exit") { exit() }; if (!over) Glass(if (Deck.playing) "Pause" else "Resume") { Deck.toggle() } }
            Text("$score", color = Color.White, fontSize = 40.sp)
            Text("Best ${prefs.getInt("hopBest", 0)}", color = Cyan)
            Text(message, color = Pink, fontSize = 24.sp)
            if (over) Glass("Play again") { over = false; hits = 0; score = 0; speed = 1f; cycle = 1; run++ }
        }
    }
}
