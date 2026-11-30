package com.darthwolf.rhythm

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

val DIFFICULTIES = listOf("Easy", "Normal", "Hard", "Insane", "Chaos")
fun tileGap(difficulty: String) = when (difficulty) { "Easy" -> .46f; "Hard" -> .21f; "Insane" -> .12f; "Chaos" -> .17f; else -> .32f }
/** Keeps beats that are at least [gap] seconds apart. */
fun spacedBeats(beats: List<Beat>, gap: Float): List<Beat> { var free = 1.5f; return beats.filter { b -> (b.t >= free).also { if (it) free = b.t + gap + b.hold } } }

private class Note(val t: Float, val lane: Int, val hold: Float = 0f, val to: Int = lane, var done: Boolean = false) {
    var finger: Long? = null
    var fingerLane = lane
    var end = 0f
}

@Composable
fun GameScreen(songs: List<Song>, random: Boolean, exit: () -> Unit) {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("dwr", Context.MODE_PRIVATE) }
    val difficulty = remember { prefs.getString("difficulty", "Normal")!! }
    val catching = remember { prefs.getString("style", "Catch") == "Catch" }
    var index by remember { mutableIntStateOf(if (random) songs.indices.random() else 0) }
    var cycle by remember { mutableIntStateOf(1) }
    var notes by remember { mutableStateOf<List<Note>?>(null) }
    var score by remember { mutableIntStateOf(0) }
    var combo by remember { mutableIntStateOf(0) }
    var hits by remember { mutableIntStateOf(0) }
    var misses by remember { mutableIntStateOf(0) }
    var judge by remember { mutableStateOf("") }
    var time by remember { mutableFloatStateOf(-1f) }
    var speed by remember { mutableFloatStateOf(1f) }
    val approach = 1.5f / minOf(3f, speed * speed)

    LaunchedEffect(cycle) {
        notes = null; Deck.stop(); time = -1f
        val song = songs[index]
        val beats = withContext(Dispatchers.Default) { runCatching { detectBeats(c, song.uri) }.getOrNull() }
        if (beats.isNullOrEmpty()) { judge = "Couldn’t read this song. Go back and choose another."; return@LaunchedEffect }
        speed = maxOf(speed, minOf(1.6f, 1f + .06f * (cycle - 1)))
        var lane = 0
        val insane = difficulty == "Insane" || difficulty == "Chaos"
        val chosen = spacedBeats(beats, tileGap(difficulty) * speed)
        val big = chosen.map { it.strength }.sortedDescending().getOrElse(chosen.size / 10) { 0f }
        notes = chosen.flatMapIndexed { i, b ->
            lane = (lane + (1..3).random()) % 4
            val to = if (insane && b.hold > 0f && i % 2 == 0) { if (lane == 3) 2 else lane + 1 } else lane
            val note = Note(b.t, lane, b.hold, to)
            if (insane && b.hold == 0f && b.strength >= big) listOf(note, Note(b.t, (lane + 2) % 4)) else listOf(note)
        }
        Deck.play(c, song, speed) {
            if (random && songs.size > 1) index = songs.indices.filter { it != index }.random()
            cycle++
        }
    }
    fun finish(n: Note, success: Boolean) {
        n.done = true; n.finger = null
        if (success) {
            hits++; combo++; judge = if (n.hold > 0f) "Held!" else judge
            score += (if (n.hold > 0f) 200 else if (judge == "Perfect") 100 else 60) * (50 + minOf(combo, 50)) / 50
            if (score > prefs.getInt("best", 0)) prefs.edit().putInt("best", score).apply()
        } else { misses++; combo = 0; judge = "Miss" }
    }
    LaunchedEffect(Unit) {
        var last = 0L; var rise = 0f
        while (true) withFrameNanos { now ->
            val dt = if (last == 0L) 0f else (now - last) / 1e9f
            last = now
            val list = notes
            if (list != null && Deck.playing) {
                time = Deck.position
                val late = if (catching) 0f else .16f
                list.filter { !it.done && it.finger == null && (time - it.t) / speed > late }.forEach { it.done = true; misses++; combo = 0; judge = "Miss" }
                list.filter { !it.done && it.finger != null && time >= it.end }.forEach { finish(it, it.fingerLane == it.to) }
                // Insane and Chaos only ever get faster
                if (difficulty == "Insane" || difficulty == "Chaos") {
                    rise += dt
                    if (rise >= 5f) { rise = 0f; speed = minOf(1.7f, speed + if (difficulty == "Chaos") listOf(.02f, .08f).random() else .01f); Deck.speed(speed) }
                }
            }
        }
    }
    DisposableEffect(Unit) { Deck.gaming = true; onDispose { Deck.gaming = false; Deck.stop() } }

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { p ->
                    val l = (p.position.x / (size.width / 4f)).toInt().coerceIn(0, 3)
                    val a = 1.5f / minOf(3f, speed * speed)
                    if (p.changedToDown() && Deck.playing) {
                        val n = notes?.firstOrNull { val ahead = (it.t - time) / speed; !it.done && it.finger == null && it.lane == l && (if (catching) ahead > 0f && ahead < a else abs(ahead) < .16f) }
                        if (n != null) {
                            val ahead = (n.t - time) / speed
                            judge = if (if (catching) ahead < a * .4f else abs(ahead) < .07f) "Perfect" else "Good"
                            if (n.hold > 0f) { n.finger = p.id.value; n.fingerLane = l; n.end = (if (catching) time else n.t) + n.hold } else finish(n, true)
                        }
                    } else {
                        val held = notes?.firstOrNull { !it.done && it.finger == p.id.value }
                        if (held != null) {
                            if (p.pressed) held.fingerLane = l
                            else finish(held, time >= held.end - .18f && held.fingerLane == held.to)
                        }
                    }
                }
            }
        }) {
            val w = size.width / 4; val line = size.height * .82f
            val tall = if (catching) 190f else 110f
            drawRect(Color(0x88000000))
            for (i in 1..3) drawLine(Color(0x33FFFFFF), Offset(i * w, 0f), Offset(i * w, size.height))
            drawRect(Pink, Offset(0f, line), Size(size.width, 8f))
            val now = time
            notes?.forEach { n ->
                val y = line - (n.t - now) / speed / approach * line
                val bottom = if (catching) y else y + tall / 2
                val head = if (n.finger != null) line else bottom
                val length = if (n.hold > 0f) maxOf(if (n.finger != null) 0f else tall * 1.6f, ((if (n.finger != null) n.end - now else n.hold) / speed / approach) * line) else tall
                val top = head - length
                if (!n.done && head > -100 && top < size.height) {
                    val color = if (n.finger != null) Pink else if (n.lane % 2 == 0) Cyan else Purple
                    if (n.to != n.lane) {
                        drawLine(color.copy(alpha = .8f), Offset((n.lane + .5f) * w, head - 40), Offset((n.to + .5f) * w, top + 40), w * .5f)
                        drawCircle(Color.White, w * .22f, Offset((n.to + .5f) * w, top + 40))
                    }
                    drawRoundRect(color.copy(alpha = .3f), Offset(n.lane * w, top - 12), Size(w, length + 24), CornerRadius(40f))
                    drawRoundRect(color.copy(alpha = if (n.hold > 0f) .7f else 1f), Offset(n.lane * w + 12, top), Size(w - 24, length), CornerRadius(30f))
                    drawRoundRect(Color(0x66FFFFFF), Offset(n.lane * w + 30, top + 15), Size(w - 60, 22f), CornerRadius(12f))
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row { Glass("Exit") { exit() }; Glass(if (Deck.playing) "Pause" else "Resume") { Deck.toggle() } }
            Text("$score", color = Color.White, fontSize = 36.sp)
            val total = hits + misses
            Text("Combo $combo   ${if (total == 0) 100 else hits * 100 / total}%   Best ${prefs.getInt("best", 0)}", color = Color.White)
            Text("${songs[index].name}, cycle $cycle", color = Cyan, maxLines = 1)
            Text(if (notes == null && judge.isEmpty()) "Preparing the beat…" else judge, color = Pink, fontSize = 22.sp)
        }
    }
}
