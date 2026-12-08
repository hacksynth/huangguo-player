package com.hacksynth.hgplayer.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.hacksynth.hgplayer.data.Api
import com.hacksynth.hgplayer.data.Episode
import com.hacksynth.hgplayer.data.Net
import com.hacksynth.hgplayer.data.Playback
import com.hacksynth.hgplayer.data.Store
import com.hacksynth.hgplayer.data.Stream
import com.hacksynth.hgplayer.data.Video
import com.hacksynth.hgplayer.data.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 竖屏流里的一页：推荐流里是一部剧（集数可变），剧集流里是固定的一集。 */
class ShortItem(val video: Video, detail: VideoDetail? = null, ep: Int? = null, val fixedEp: Boolean = false) {
    var detail by mutableStateOf(detail)
    var ep by mutableStateOf(ep)
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var firstFrame by mutableStateOf(false)

    internal var streams: List<Stream> = emptyList()
    internal var si = 0
    internal var refreshed = false
    internal val cache = HashMap<Int, Pair<Playback, Long>>()

    val key get() = if (fixedEp) "${video.id}/$ep" else video.id
    val currentEpisode: Episode? get() = detail?.episodes?.firstOrNull { it.num == ep }
    val episodeTotal get() = detail?.episodes?.size ?: video.episodeCount
}

@OptIn(UnstableApi::class)
fun buildPlayer(context: Context): ExoPlayer {
    val ds = OkHttpDataSource.Factory(Net.client).setDefaultRequestProperties(Net.siteHeaders)
    return ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(ds))
        .build()
        .apply { repeatMode = Player.REPEAT_MODE_OFF }
}

@OptIn(UnstableApi::class)
/**
 * 竖屏连刷的播放控制：一个 ExoPlayer 跟着当前页走，切页即换源。
 * 放在 ViewModel 里，跳详情再回来不丢位置。
 */
class ShortsController(context: Context, private val scope: CoroutineScope, val series: Boolean) {
    val player: ExoPlayer = buildPlayer(context.applicationContext)
    val items = mutableStateListOf<ShortItem>()

    var active by mutableIntStateOf(-1)
        private set
    var userPaused by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var fullscreen by mutableStateOf(false)

    /** UI 读到后滚动到这一页并清空。 */
    var scrollRequest by mutableStateOf<Int?>(null)

    var loadMore: (suspend (page: Int) -> List<Video>)? = null
    var listError by mutableStateOf<String?>(null)
        private set
    var listLoading by mutableStateOf(false)
        private set
    private var nextPage = 1
    private var endReached = false
    private val seen = HashSet<String>()

    private var visible = false
    private var job: Job? = null
    private var lastSave = 0L

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            buffering = state == Player.STATE_BUFFERING
            if (state == Player.STATE_ENDED) onEnded()
        }

        override fun onRenderedFirstFrame() {
            current()?.firstFrame = true
        }

        override fun onPlayerError(error: PlaybackException) {
            val item = current() ?: return
            val pos = player.currentPosition
            when {
                item.si + 1 < item.streams.size -> {
                    item.si++
                    startStream(item, pos)
                }
                !item.refreshed -> {
                    job?.cancel()
                    job = scope.launch { load(item, pos, "refresh") }
                }
                else -> item.error = "播放失败：" + error.errorCodeName
            }
        }
    }

    init {
        player.addListener(listener)
        scope.launch {
            while (isActive) {
                delay(500)
                val item = current() ?: continue
                if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING) {
                    positionMs = player.currentPosition
                    durationMs = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0
                    if (player.isPlaying && System.currentTimeMillis() - lastSave > 5000) save(item, false)
                }
            }
        }
    }

    fun current(): ShortItem? = items.getOrNull(active)

    fun setItems(list: List<ShortItem>) {
        items.clear()
        seen.clear()
        list.forEach { if (seen.add(it.key)) items += it }
    }

    fun more() {
        val loader = loadMore ?: return
        if (listLoading || endReached) return
        listLoading = true
        scope.launch {
            try {
                val list = loader(nextPage)
                nextPage++
                var added = 0
                for (v in list) if (seen.add(v.id)) {
                    items += ShortItem(v)
                    added++
                }
                if (list.isEmpty()) endReached = true
                listError = null
                // 一整页都重复时接着拉，避免卡在末尾
                if (added == 0 && list.isNotEmpty()) {
                    listLoading = false
                    more()
                    return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                listError = e.message
            }
            listLoading = false
        }
    }

    /** 某一页停稳了。 */
    fun settle(index: Int) {
        if (index == active || index !in items.indices) return
        current()?.let { save(it, false) }
        active = index
        userPaused = false
        val item = items[index]
        job?.cancel()
        job = scope.launch { load(item, null, "play") }
        if (!series && index >= items.size - 3) more()
    }

    fun retry() {
        val item = current() ?: return
        job?.cancel()
        job = scope.launch { load(item, null, "refresh") }
    }

    fun setVisible(v: Boolean) {
        visible = v
        if (!v) {
            current()?.let { save(it, false) }
            player.pause()
        } else if (!userPaused && !fullscreen) {
            player.playWhenReady = true
        }
    }

    fun togglePause() {
        if (current()?.streams.isNullOrEmpty()) return
        userPaused = !userPaused
        player.playWhenReady = !userPaused && visible
    }

    fun seekTo(ms: Long) {
        player.seekTo(ms.coerceAtLeast(0))
        positionMs = ms
    }

    fun cycleSpeed() {
        val list = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)
        speed = list[(list.indexOf(speed) + 1) % list.size]
        player.setPlaybackSpeed(speed)
    }

    /** 选集：推荐流里原地换集，剧集流里滚到那一页。 */
    fun chooseEpisode(item: ShortItem, ep: Int) {
        if (series) {
            val i = items.indexOfFirst { it.ep == ep }
            if (i >= 0) scrollRequest = i
            return
        }
        playEpisode(item, ep)
    }

    private fun playEpisode(item: ShortItem, ep: Int) {
        save(item, false)
        item.ep = ep
        item.firstFrame = false
        userPaused = false
        job?.cancel()
        job = scope.launch { load(item, 0L, "play") }
    }

    private suspend fun ensureDetail(item: ShortItem) {
        if (item.detail == null) item.detail = Api.detail(item.video.id)
        if (item.ep == null) {
            val d = item.detail!!
            val h = Store.historyOf(item.video.id)
            val playable = d.episodes.filter { !it.locked }
            item.ep = (h?.let { hh -> playable.firstOrNull { it.num == hh.ep } } ?: playable.firstOrNull())?.num
                ?: throw IllegalStateException("没有可播的分集")
        }
    }

    private suspend fun resolve(item: ShortItem, ep: Int, reason: String): Playback {
        val now = System.currentTimeMillis()
        val c = item.cache[ep]
        if (c != null && reason != "refresh") {
            val fresh = c.first.expiresAt?.let { it > now + 60_000 } ?: (now - c.second < 600_000)
            if (fresh) return c.first
        }
        val pb = Api.playback(item.video.id, ep)
        item.cache[ep] = pb to now
        return pb
    }

    private suspend fun load(item: ShortItem, startMs: Long?, reason: String) {
        item.error = null
        item.loading = true
        if (reason != "refresh") item.firstFrame = false
        player.stop()
        player.clearMediaItems()
        positionMs = 0
        durationMs = 0
        try {
            ensureDetail(item)
            val ep = item.ep!!
            val pb = resolve(item, ep, reason)
            // 预览片段永远排最后；HEVC 作为正片失败后的备选。
            item.streams = pb.streams.sortedBy { if (it.label == "预览") 2 else if (it.hevc) 1 else 0 }
            item.si = 0
            item.refreshed = reason == "refresh"
            val start = startMs ?: Store.resumePos(item.video.id, ep)
            startStream(item, start)
            Store.saveProgress(item.detail!!.video, ep, start, 0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            item.error = e.message ?: "加载失败"
        } finally {
            item.loading = false
        }
        // 预取下一页的详情和播放地址
        val next = items.getOrNull(items.indexOf(item) + 1) ?: return
        try {
            ensureDetail(next)
            resolve(next, next.ep!!, "preload")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun startStream(item: ShortItem, startMs: Long) {
        val s = item.streams.getOrNull(item.si) ?: return
        val mi = MediaItem.Builder().setUri(s.url).apply { if (s.hls) setMimeType(MimeTypes.APPLICATION_M3U8) }.build()
        player.setMediaItem(mi, startMs.coerceAtLeast(0))
        player.setPlaybackSpeed(speed)
        player.prepare()
        player.playWhenReady = visible && !userPaused
    }

    private fun save(item: ShortItem, finished: Boolean) {
        val d = item.detail ?: return
        val ep = item.ep ?: return
        if (items.getOrNull(active) !== item) return
        val pos = player.currentPosition
        val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
        if (!finished && pos <= 0 && dur <= 0) return
        lastSave = System.currentTimeMillis()
        Store.saveProgress(d.video, ep, if (finished) 0 else pos, dur, finished)
    }

    private fun onEnded() {
        val item = current() ?: return
        save(item, true)
        if (!Store.autoNext.value) return
        if (series) {
            if (active + 1 < items.size) scrollRequest = active + 1
            return
        }
        val d = item.detail
        val next = d?.episodes?.firstOrNull { it.num > (item.ep ?: 0) && !it.locked }
        if (next != null) playEpisode(item, next.num)
        else if (active + 1 < items.size) scrollRequest = active + 1
    }

    fun release() {
        current()?.let { save(it, false) }
        player.removeListener(listener)
        player.release()
    }
}
