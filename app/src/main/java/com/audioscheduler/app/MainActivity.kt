package com.audioscheduler.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.webkit.ValueCallback
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

/** Hosts the scheduler page in a WebView. All scheduling and playback happens natively (see Scheduler / PlayerService). */
class MainActivity : Activity() {

    private lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var voicesWanted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        Thread { Scheduler.rescheduleAll(applicationContext) }.start()

        web = WebView(this)
        setContentView(web)
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.allowFileAccess = false
        web.addJavascriptInterface(Bridge(), "Android")

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (u.host == "app.local") {
                    if (u.path == "/index.html" || u.path == "/" || u.path.isNullOrEmpty()) {
                        return WebResourceResponse("text/html", "UTF-8", assets.open("index.html"))
                    }
                    return WebResourceResponse(
                        "text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0))
                    )
                }
                return super.shouldInterceptRequest(view, request)
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                cb: ValueCallback<Array<Uri>>,
                params: WebChromeClient.FileChooserParams
            ): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try {
                    startActivityForResult(params.createIntent(), 42)
                    true
                } catch (e: Exception) {
                    fileCb = null
                    false
                }
            }
        }
        web.loadUrl("https://app.local/index.html")
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 42) {
            fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCb = null
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    override fun onDestroy() {
        try { tts?.shutdown() } catch (e: Exception) { }
        super.onDestroy()
    }

    private fun vol(): Float =
        getSharedPreferences("prefs", Context.MODE_PRIVATE).getInt("vol", 80).coerceIn(0, 100) / 100f

    private fun ensureTts() {
        if (tts == null) {
            tts = TextToSpeech(applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady && voicesWanted) pushVoices()
            }
        }
    }

    private fun pushVoices() {
        val arr = JSONArray()
        val list = (try { tts?.voices?.toList() } catch (e: Exception) { null }) ?: emptyList()
        list.sortedWith(compareBy({ it.locale.toLanguageTag() }, { it.name })).forEach {
            arr.put(JSONObject().put("name", it.name).put("lang", it.locale.toLanguageTag()))
        }
        val js = "window.onNativeVoices && window.onNativeVoices(" + JSONObject.quote(arr.toString()) + ")"
        runOnUiThread { web.evaluateJavascript(js, null) }
    }

    /** Methods the web page can call as window.Android.xxx(...) */
    inner class Bridge {
        @JavascriptInterface fun getItems(): String = Store.load(applicationContext).toString()

        @JavascriptInterface fun saveFile(id: String, base64: String) {
            Store.audioFile(applicationContext, id).writeBytes(Base64.decode(base64, Base64.DEFAULT))
        }

        @JavascriptInterface fun saveItem(json: String) {
            val o = JSONObject(json)
            Store.upsert(applicationContext, o)
            Scheduler.schedule(applicationContext, o)
        }

        @JavascriptInterface fun deleteItem(id: String) {
            Scheduler.cancel(applicationContext, id)
            Store.delete(applicationContext, id)
        }

        @JavascriptInterface fun getState(): String {
            val o = JSONObject()
            val id = PlayerService.nowId
            if (id != null) {
                val (pos, dur) = PlayerService.position()
                o.put(
                    "now",
                    JSONObject().put("id", id).put("name", PlayerService.nowName)
                        .put("pos", pos / 1000.0).put("dur", dur / 1000.0)
                )
            } else {
                o.put("now", JSONObject.NULL)
            }
            val arr = JSONArray()
            val items = Store.load(applicationContext)
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                arr.put(
                    JSONObject().put("id", item.optString("id"))
                        .put("played", item.optBoolean("played"))
                        .put("lastPlayed", item.optString("lastPlayed"))
                )
            }
            o.put("items", arr)
            return o.toString()
        }

        @JavascriptInterface fun stopPlayback() {
            startService(Intent(applicationContext, PlayerService::class.java).setAction(PlayerService.ACTION_STOP))
        }

        @JavascriptInterface fun seekTo(seconds: Double) {
            PlayerService.seekTo((seconds * 1000).toInt())
        }

        @JavascriptInterface fun setVolume(v: Int) {
            getSharedPreferences("prefs", Context.MODE_PRIVATE).edit().putInt("vol", v.coerceIn(0, 100)).apply()
        }

        @JavascriptInterface fun requestVoices() {
            runOnUiThread {
                voicesWanted = true
                ensureTts()
                if (ttsReady) pushVoices()
            }
        }

        @JavascriptInterface fun speak(text: String, voice: String, rate: Double) {
            runOnUiThread {
                ensureTts()
                val e = tts
                if (e != null && ttsReady) {
                    try {
                        if (voice.isNotEmpty()) e.voices?.firstOrNull { it.name == voice }?.let { e.voice = it }
                        e.setSpeechRate(rate.toFloat())
                        val p = Bundle()
                        p.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, vol())
                        e.speak(text, TextToSpeech.QUEUE_FLUSH, p, "preview")
                    } catch (ex: Exception) { }
                }
            }
        }

        @JavascriptInterface fun openBatterySettings() {
            runOnUiThread {
                try {
                    startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                    )
                } catch (e: Exception) {
                    try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (e2: Exception) { }
                }
            }
        }
    }
}
