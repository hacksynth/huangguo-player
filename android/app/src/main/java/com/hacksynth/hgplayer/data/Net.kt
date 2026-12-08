package com.hacksynth.hgplayer.data

import android.content.Context
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object Net {
    const val SITE = "https://huangguoai.com"
    const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    /** 播放与接口都要带的头。 */
    val siteHeaders = mapOf("Referer" to "$SITE/", "User-Agent" to UA)

    lateinit var client: OkHttpClient
        private set

    /** 给 Coil 用：图床的图是 AES-CBC 加密的，在这里解密后再交给解码器和磁盘缓存。 */
    lateinit var imageClient: OkHttpClient
        private set

    fun init(context: Context) {
        if (::client.isInitialized) return
        client = OkHttpClient.Builder()
            .cache(Cache(File(context.cacheDir, "http"), 20L * 1024 * 1024))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request()
                val b = req.newBuilder()
                if (req.header("User-Agent") == null) b.header("User-Agent", UA)
                if (req.header("Referer") == null) b.header("Referer", "$SITE/")
                chain.proceed(b.build())
            }
            .build()
        imageClient = client.newBuilder().addInterceptor(ImageDecrypt).build()
    }

    // 站点 /static/web/js/plugins/crypto-image-protocol.js 里写死的图床协议：
    // AES-128-CBC、无填充，key/iv 为 16 字节 ASCII。
    private val IMAGE_KEY = "f5d965df75336270".toByteArray()
    private val IMAGE_IV = "97b60394abc2fbe1".toByteArray()

    private object ImageDecrypt : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val res = chain.proceed(chain.request())
            val host = chain.request().url.host.lowercase()
            if (!res.isSuccessful || !host.startsWith("pic.")) return res
            val body = res.body ?: return res
            val raw = body.bytes()
            val out = if (looksLikeImage(raw)) raw else decrypt(raw)
            val type = when {
                out.size > 3 && out[0] == 0x89.toByte() && out[1] == 'P'.code.toByte() -> "image/png"
                out.size > 3 && out[0] == 'G'.code.toByte() && out[1] == 'I'.code.toByte() -> "image/gif"
                out.size > 12 && out[8] == 'W'.code.toByte() && out[9] == 'E'.code.toByte() -> "image/webp"
                else -> "image/jpeg"
            }
            return res.newBuilder()
                .removeHeader("Content-Length")
                .removeHeader("Content-Encoding")
                .header("Content-Type", type)
                .body(out.toResponseBody(type.toMediaType()))
                .build()
        }
    }

    private fun looksLikeImage(b: ByteArray): Boolean {
        if (b.size < 12) return false
        val jpeg = b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()
        val png = b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte()
        val gif = b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte()
        val webp = b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() && b[8] == 'W'.code.toByte()
        return jpeg || png || gif || webp
    }

    private fun decrypt(data: ByteArray): ByteArray {
        val usable = data.size - data.size % 16
        if (usable <= 0) return data
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(IMAGE_KEY, "AES"), IvParameterSpec(IMAGE_IV))
        return cipher.doFinal(data, 0, usable)
    }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            cont.resume(response)
        }
    })
}
