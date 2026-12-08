package com.hacksynth.hgplayer

import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import android.widget.Toast
import okhttp3.Call
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** window.HGNative：WebView 里的宿主脚本通过它调用原生能力。 */
class Bridge(private val act: MainActivity) {
    private val calls = ConcurrentHashMap<String, Call>()

    @JavascriptInterface
    fun request(id: String, json: String) {
        Net.request(json, onCall = { calls[id] = it }) { result ->
            calls.remove(id)
            act.js("window.__hgResolve && window.__hgResolve(${JSONObject.quote(id)}, ${JSONObject.quote(result)})")
        }
    }

    @JavascriptInterface
    fun cancel(id: String) {
        calls.remove(id)?.cancel()
    }

    @JavascriptInterface
    fun play(payload: String) {
        act.launchPlayer(payload)
    }

    @JavascriptInterface
    fun openExternal(url: String) {
        act.runOnUiThread {
            try {
                act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Exception) {
                Toast.makeText(act, "没有可以打开的应用", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @JavascriptInterface
    fun toast(msg: String) {
        act.runOnUiThread { Toast.makeText(act, msg, Toast.LENGTH_SHORT).show() }
    }

    @JavascriptInterface
    fun version(): String = BuildInfo.VERSION
}
