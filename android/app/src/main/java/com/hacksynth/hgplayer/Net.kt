package com.hacksynth.hgplayer

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import android.webkit.WebResourceResponse
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.JavaNetCookieJar
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URLEncoder
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 宿主网络层：插件的 hg.http.fetch 与图片代理（含 AES-CBC 解密）都走这里。 */
object Net {
    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    lateinit var client: OkHttpClient
        private set

    private val imageCache = object : LruCache<String, ByteArray>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    fun init(context: Context) {
        if (::client.isInitialized) return
        val cookies = CookieManager().apply { setCookiePolicy(CookiePolicy.ACCEPT_ALL) }
        client = OkHttpClient.Builder()
            .cookieJar(JavaNetCookieJar(cookies))
            .cache(Cache(File(context.cacheDir, "http"), 100L * 1024 * 1024))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    // ---- hg.http.fetch ------------------------------------------------------

    /**
     * 请求描述（由 host.js 规范化）：
     * { url, method, headers{}, bodyB64?, timeoutMs, followRedirects, maxBytes }
     * 回调结果：{ ok:true, status, url, headers{}, setCookies[], bodyB64 } 或 { ok:false, code, message }
     */
    fun request(json: String, onCall: (Call) -> Unit, done: (String) -> Unit) {
        val req: JSONObject
        val call: Call
        val maxBytes: Long
        try {
            req = JSONObject(json)
            val url = req.getString("url").toHttpUrlOrNull()
                ?: return done(err("INVALID_ARGUMENT", "地址不合法"))
            val method = req.optString("method", "GET").uppercase()
            val b = Request.Builder().url(url)
            val headers = req.optJSONObject("headers")
            var contentType: String? = null
            if (headers != null) {
                for (k in headers.keys()) {
                    val v = headers.optString(k)
                    if (k.equals("content-type", true)) contentType = v
                    try {
                        b.header(k, v)
                    } catch (_: IllegalArgumentException) {
                        // 非法头名/值直接丢弃
                    }
                }
            }
            if (headers == null || !headers.keys().asSequence().any { it.equals("user-agent", true) }) {
                b.header("User-Agent", DEFAULT_UA)
            }
            val bodyB64 = if (req.isNull("bodyB64")) null else req.optString("bodyB64", null)
            val body = bodyB64?.let {
                Base64.decode(it, Base64.DEFAULT).toRequestBody(contentType?.toMediaTypeOrNull())
            }
            if (method == "GET" || method == "HEAD") b.method(method, null)
            else b.method(method, body ?: ByteArray(0).toRequestBody(contentType?.toMediaTypeOrNull()))

            val timeout = req.optLong("timeoutMs", 15000L).coerceIn(1000L, 30000L)
            val follow = req.optBoolean("followRedirects", true)
            maxBytes = req.optLong("maxBytes", 2L * 1024 * 1024).coerceIn(1L, 8L * 1024 * 1024)
            val c = client.newBuilder()
                .callTimeout(timeout, TimeUnit.MILLISECONDS)
                .followRedirects(follow)
                .followSslRedirects(follow)
                .build()
            call = c.newCall(b.build())
        } catch (e: Exception) {
            return done(err("INVALID_ARGUMENT", e.message ?: "请求不合法"))
        }

        onCall(call)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                done(
                    when {
                        call.isCanceled() -> err("CANCELLED", "已取消")
                        e is SocketTimeoutException || e is InterruptedIOException -> err("TIMEOUT", "请求超时")
                        else -> err("NETWORK", e.message ?: "网络错误")
                    }
                )
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    try {
                        val bytes = readLimited(res, maxBytes)
                            ?: return done(err("UPSTREAM_ERROR", "响应体超过上限"))
                        val hdrs = JSONObject()
                        val cookies = JSONArray()
                        for (name in res.headers.names()) {
                            val lower = name.lowercase()
                            val values = res.headers(name)
                            if (lower == "set-cookie") values.forEach { cookies.put(it) }
                            hdrs.put(lower, values.joinToString(", "))
                        }
                        val out = JSONObject()
                            .put("ok", true)
                            .put("status", res.code)
                            .put("url", res.request.url.toString())
                            .put("headers", hdrs)
                            .put("setCookies", cookies)
                            .put("bodyB64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                        done(out.toString())
                    } catch (e: Exception) {
                        done(
                            if (call.isCanceled()) err("CANCELLED", "已取消")
                            else err("NETWORK", e.message ?: "读取响应失败")
                        )
                    }
                }
            }
        })
    }

    private fun readLimited(res: Response, max: Long): ByteArray? {
        val body = res.body ?: return ByteArray(0)
        val input = body.byteStream()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun err(code: String, message: String) =
        JSONObject().put("ok", false).put("code", code).put("message", message).toString()


    // ---- 媒体代理 -----------------------------------------------------------

    /**
     * /hgmedia?u=<url>&h=<headers json>
     * 给 WebView 里的 <video>/hls.js 取清单、密钥和分片：原生带上 Referer/UA，
     * m3u8 里的地址全部改写回本代理，Range 原样转发。
     */
    fun media(uri: Uri, requestHeaders: Map<String, String>?): WebResourceResponse {
        val url = uri.getQueryParameter("u") ?: return status(400)
        val h = uri.getQueryParameter("h") ?: "{}"
        return try {
            val b = Request.Builder().url(url)
            var hasUa = false
            val o = JSONObject(h)
            for (k in o.keys()) {
                if (k.equals("accept", true) || k.equals("content-type", true)) continue
                if (k.equals("user-agent", true)) hasUa = true
                try {
                    b.header(k, o.optString(k))
                } catch (_: IllegalArgumentException) {
                }
            }
            if (!hasUa) b.header("User-Agent", DEFAULT_UA)
            requestHeaders?.entries?.firstOrNull { it.key.equals("Range", true) }?.let { b.header("Range", it.value) }

            val res = client.newCall(b.build()).execute()
            if (!res.isSuccessful) {
                val code = res.code
                res.close()
                return status(code)
            }
            val head = res.peekBody(16).string()
            if (head.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) {
                val text = res.use { it.body?.string() ?: "" }
                val base = res.request.url
                val out = rewritePlaylist(text, h) { ref -> base.resolve(ref)?.toString() }
                return WebResourceResponse(
                    "application/vnd.apple.mpegurl", "utf-8", 200, "OK",
                    mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store"),
                    ByteArrayInputStream(out.toByteArray())
                )
            }
            val headers = HashMap<String, String>()
            headers["Access-Control-Allow-Origin"] = "*"
            for (name in listOf("Content-Length", "Content-Range", "Accept-Ranges")) {
                res.header(name)?.let { headers[name] = it }
            }
            val ct = res.header("Content-Type")?.substringBefore(';')?.trim()
                ?.takeIf { it.isNotEmpty() && it != "application/octet-stream" && it != "text/plain" }
                ?: if (url.substringBefore('?').endsWith(".ts", true)) "video/mp2t" else "application/octet-stream"
            WebResourceResponse(
                ct, null, res.code, res.message.ifEmpty { "OK" }, headers,
                res.body?.byteStream() ?: ByteArrayInputStream(ByteArray(0))
            )
        } catch (e: Exception) {
            status(502)
        }
    }

    private val uriAttr = Regex("URI=\"([^\"]+)\"")

    private fun rewritePlaylist(text: String, headersJson: String, resolve: (String) -> String?): String {
        val hq = URLEncoder.encode(headersJson, "UTF-8")
        fun proxied(ref: String): String {
            val abs = resolve(ref) ?: return ref
            return "https://${MainActivity.ASSET_HOST}/hgmedia?u=" + URLEncoder.encode(abs, "UTF-8") + "&h=" + hq
        }
        return text.lineSequence().joinToString("\n") { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> line
                line.startsWith("#") -> uriAttr.replace(line) { m -> "URI=\"" + proxied(m.groupValues[1]) + "\"" }
                else -> proxied(line)
            }
        }
    }

    private fun status(code: Int): WebResourceResponse {
        val c = if (code in 400..599) code else 502
        return WebResourceResponse("text/plain", "utf-8", c, "Error", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(ByteArray(0)))
    }

    // ---- 图片代理 -----------------------------------------------------------

    /**
     * /hgimg?u=<url>&h=<headers json>&k=<b64 key>&iv=<b64 iv>&pad=none|pkcs7
     * 在 WebView 的 IO 线程里同步执行。
     */
    fun image(uri: Uri): WebResourceResponse {
        val url = uri.getQueryParameter("u") ?: return notFound()
        val key = uri.getQueryParameter("k")
        val iv = uri.getQueryParameter("iv")
        val pad = uri.getQueryParameter("pad") ?: "pkcs7"
        val cacheKey = "$url|${key ?: ""}"
        imageCache.get(cacheKey)?.let { return ok(it) }

        return try {
            val b = Request.Builder().url(url)
            uri.getQueryParameter("h")?.let { h ->
                val o = JSONObject(h)
                for (k in o.keys()) {
                    try {
                        b.header(k, o.optString(k))
                    } catch (_: IllegalArgumentException) {
                    }
                }
            }
            if (b.build().header("User-Agent") == null) b.header("User-Agent", DEFAULT_UA)
            client.newCall(b.build()).execute().use { res ->
                if (!res.isSuccessful) return notFound()
                var bytes = res.body?.bytes() ?: return notFound()
                if (!key.isNullOrEmpty() && !iv.isNullOrEmpty()) {
                    bytes = decrypt(bytes, key, iv, pad)
                }
                imageCache.put(cacheKey, bytes)
                ok(bytes)
            }
        } catch (e: Exception) {
            notFound()
        }
    }

    private fun decrypt(data: ByteArray, keyB64: String, ivB64: String, pad: String): ByteArray {
        val key = Base64.decode(keyB64, Base64.DEFAULT)
        val iv = Base64.decode(ivB64, Base64.DEFAULT)
        val noPad = pad == "none"
        val cipher = Cipher.getInstance(if (noPad) "AES/CBC/NoPadding" else "AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val usable = data.size - data.size % 16
        return cipher.doFinal(data, 0, usable)
    }

    private fun mimeOf(b: ByteArray): String = when {
        b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "image/jpeg"
        b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "image/png"
        b.size > 12 && b[0] == 'R'.code.toByte() && b[8] == 'W'.code.toByte() -> "image/webp"
        b.size > 3 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() -> "image/gif"
        else -> "image/jpeg"
    }

    private fun ok(bytes: ByteArray) = WebResourceResponse(
        mimeOf(bytes), null, 200, "OK",
        mapOf("Cache-Control" to "max-age=86400", "Access-Control-Allow-Origin" to "*"),
        ByteArrayInputStream(bytes)
    )

    private fun notFound() = WebResourceResponse(
        "text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0))
    )
}
