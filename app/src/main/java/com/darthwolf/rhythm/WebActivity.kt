package com.darthwolf.rhythm

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

/** Shows the full Darthwolf Rhythm game exactly as designed, and gives it the music on this phone. */
class WebActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var files: ValueCallback<Array<Uri>>? = null

    private val chooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val picked = mutableListOf<Uri>()
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val clip = data.clipData
            if (clip != null) for (i in 0 until clip.itemCount) picked.add(clip.getItemAt(i).uri)
            else data.data?.let { picked.add(it) }
        }
        files?.onReceiveValue(picked.toTypedArray())
        files = null
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) web.reload()
    }
    private val audio get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.setBackgroundColor(0xFF090A12.toInt())
        setContentView(web)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        val loader = WebViewAssetLoader.Builder().addPathHandler("/", WebViewAssetLoader.PathHandler { path -> serve(path) }).build()
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
                files?.onReceiveValue(null)
                files = callback
                val intent = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
                return runCatching { chooser.launch(intent) }.onFailure { files = null }.isSuccess
            }
        }
        web.addJavascriptInterface(Bridge(), "DarthwolfNative")
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else moveTaskToBack(true) }
        })
        web.loadUrl("https://appassets.androidplatform.net/index.html")
        if (checkSelfPermission(audio) != PackageManager.PERMISSION_GRANTED) {
            permissions.launch(if (Build.VERSION.SDK_INT >= 33) arrayOf(audio, Manifest.permission.POST_NOTIFICATIONS) else arrayOf(audio))
        }
    }

    private fun reply(mime: String, bytes: ByteArray) = WebResourceResponse(mime, "utf-8", ByteArrayInputStream(bytes))

    private fun serve(path: String): WebResourceResponse? = runCatching {
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        when {
            path == "index.html" -> WebResourceResponse("text/html", "utf-8", assets.open("index.html"))
            path == "songs/songs.json" -> {
                val list = JSONArray()
                if (checkSelfPermission(audio) == PackageManager.PERMISSION_GRANTED) {
                    contentResolver.query(base, arrayOf("_id", "_display_name", "_size", "date_modified"), "is_music != 0", null, "_display_name")?.use {
                        while (it.moveToNext()) {
                            val name = (it.getString(1) ?: "Song").replace("/", "_")
                            list.put(JSONObject().put("file", it.getString(0) + "/" + name).put("size", it.getLong(2)).put("modified", it.getLong(3) * 1000))
                        }
                    }
                }
                reply("application/json", list.toString().toByteArray())
            }
            path.startsWith("songs/") -> {
                val uri = Uri.withAppendedPath(base, path.split("/")[1])
                WebResourceResponse(contentResolver.getType(uri) ?: "audio/mpeg", null, contentResolver.openInputStream(uri))
            }
            else -> WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
    }.getOrElse { WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0))) }

    inner class Bridge {
        @JavascriptInterface
        fun openPlayer() = runOnUiThread { startActivity(Intent(this@WebActivity, MainActivity::class.java)) }
    }

    override fun onDestroy() { web.destroy(); super.onDestroy() }
}
