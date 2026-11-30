package com.darthwolf.rhythm

import android.content.Context
import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject

/** Favorites and playlists, saved on this phone. */
object Store {
    var favorites by mutableStateOf(setOf<String>())
        private set
    var playlists by mutableStateOf(mapOf<String, List<String>>())
        private set

    private fun prefs(c: Context) = c.getSharedPreferences("dwr", Context.MODE_PRIVATE)

    fun load(c: Context) {
        favorites = prefs(c).getStringSet("favorites", emptySet())!!.toSet()
        playlists = runCatching {
            val json = JSONObject(prefs(c).getString("playlists", "{}")!!)
            json.keys().asSequence().associateWith { name -> val a = json.getJSONArray(name); List(a.length()) { a.getString(it) } }
        }.getOrDefault(emptyMap())
    }
    fun favorite(c: Context, s: Song) {
        val id = s.uri.toString()
        favorites = if (id in favorites) favorites - id else favorites + id
        prefs(c).edit().putStringSet("favorites", favorites).apply()
    }
    private fun save(c: Context, next: Map<String, List<String>>) {
        playlists = next
        val json = JSONObject()
        next.forEach { (name, ids) -> json.put(name, JSONArray(ids)) }
        prefs(c).edit().putString("playlists", json.toString()).apply()
    }
    fun create(c: Context, name: String) { if (name.isNotBlank() && name !in playlists) save(c, playlists + (name to emptyList())) }
    fun delete(c: Context, name: String) = save(c, playlists - name)
    fun toggle(c: Context, name: String, s: Song) {
        val id = s.uri.toString()
        val list = playlists[name] ?: emptyList()
        save(c, playlists + (name to if (id in list) list - id else list + id))
    }
}
