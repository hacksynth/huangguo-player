package com.hacksynth.hgplayer

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {
    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var streams: JSONArray
    private var index = 0
    private var ended = false
    private var finishing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val payload = JSONObject(intent.getStringExtra("payload") ?: "{}")
        streams = payload.optJSONArray("streams") ?: JSONArray()
        val startMs = payload.optLong("startMs", 0L)
        val title = payload.optString("title", "")

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        view = PlayerView(this).apply {
            keepScreenOn = true
            setShowNextButton(false)
            setShowPreviousButton(false)
        }
        root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val titleView = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        root.addView(titleView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> titleView.visibility = v })
        setContentView(root)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, root).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        if (streams.length() == 0) {
            Toast.makeText(this, "没有可播放的流", Toast.LENGTH_SHORT).show()
            finishWithResult()
            return
        }

        val p = ExoPlayer.Builder(this).build()
        player = p
        view.player = p
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    ended = true
                    finishWithResult()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (index + 1 < streams.length()) {
                    val pos = p.currentPosition
                    index++
                    val label = streams.optJSONObject(index)?.optString("label").orEmpty()
                    Toast.makeText(this@PlayerActivity, "切换到 $label", Toast.LENGTH_SHORT).show()
                    load(pos)
                } else {
                    Toast.makeText(this@PlayerActivity, "播放失败：${error.errorCodeName}", Toast.LENGTH_LONG).show()
                }
            }
        })
        load(startMs)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = finishWithResult()
        })
    }

    private fun load(positionMs: Long) {
        val p = player ?: return
        val s = streams.getJSONObject(index)
        val url = s.getString("url")
        val headers = HashMap<String, String>()
        var ua: String? = null
        s.optJSONObject("headers")?.let { h ->
            for (k in h.keys()) {
                val v = h.optString(k)
                when {
                    k.equals("user-agent", true) -> ua = v
                    // 取分片时不需要这些，带上反而可能被 CDN 拒绝。
                    k.equals("accept", true) || k.equals("content-type", true) -> Unit
                    else -> headers[k] = v
                }
            }
        }
        val ds = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
            .setDefaultRequestProperties(headers)
        ua?.let { ds.setUserAgent(it) }

        val format = s.optString("format", "")
        val item = MediaItem.Builder().setUri(url).apply {
            if (format == "hls" || url.contains(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        val source = DefaultMediaSourceFactory(ds).createMediaSource(item)
        p.setMediaSource(source)
        p.prepare()
        if (positionMs > 0) p.seekTo(positionMs)
        p.playWhenReady = true
    }

    private fun finishWithResult() {
        if (finishing) return
        finishing = true
        val p = player
        val data = Intent()
            .putExtra("ended", ended)
            .putExtra("position", p?.currentPosition ?: 0L)
            .putExtra("duration", p?.duration?.takeIf { it > 0 } ?: 0L)
        setResult(RESULT_OK, data)
        finish()
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
