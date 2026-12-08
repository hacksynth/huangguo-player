package com.hacksynth.hgplayer.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class HistoryEntry(
    val video: Video,
    val ep: Int,
    val posMs: Long,
    val durMs: Long,
    val finished: Boolean,
    val at: Long,
)

/** 本地数据：观看记录、收藏、设置。都放 SharedPreferences，量不大。 */
object Store {
    private lateinit var prefs: SharedPreferences

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history

    private val _favorites = MutableStateFlow<List<Video>>(emptyList())
    val favorites: StateFlow<List<Video>> = _favorites

    private val _autoNext = MutableStateFlow(true)
    val autoNext: StateFlow<Boolean> = _autoNext

    private val _searches = MutableStateFlow<List<String>>(emptyList())
    val searches: StateFlow<List<String>> = _searches

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.getSharedPreferences("hgplayer", Context.MODE_PRIVATE)
        _history.value = readList("history") { o ->
            HistoryEntry(
                video = videoFrom(o.getJSONObject("v")),
                ep = o.optInt("ep", 1),
                posMs = o.optLong("pos"),
                durMs = o.optLong("dur"),
                finished = o.optBoolean("fin"),
                at = o.optLong("at"),
            )
        }
        _favorites.value = readList("favorites") { videoFrom(it) }
        _autoNext.value = prefs.getBoolean("autoNext", true)
        _searches.value = readList("searches") { it.getString("q") }
    }

    // ---- 观看记录 -----------------------------------------------------------

    fun historyOf(id: String): HistoryEntry? = _history.value.firstOrNull { it.video.id == id }

    /** 续播位置：同一集且没看完才续。 */
    fun resumePos(id: String, ep: Int): Long {
        val h = historyOf(id) ?: return 0
        if (h.ep != ep || h.finished) return 0
        if (h.durMs > 0 && h.posMs > h.durMs - 5000) return 0
        return h.posMs
    }

    fun saveProgress(video: Video, ep: Int, posMs: Long, durMs: Long, finished: Boolean = false) {
        val e = HistoryEntry(slim(video), ep, posMs.coerceAtLeast(0), durMs.coerceAtLeast(0), finished, System.currentTimeMillis())
        val list = listOf(e) + _history.value.filter { it.video.id != video.id }
        _history.value = list.take(300)
        writeList("history", _history.value) { h ->
            JSONObject().put("v", videoJson(h.video)).put("ep", h.ep).put("pos", h.posMs)
                .put("dur", h.durMs).put("fin", h.finished).put("at", h.at)
        }
    }

    fun removeHistory(id: String) {
        _history.value = _history.value.filter { it.video.id != id }
        writeList("history", _history.value) { h ->
            JSONObject().put("v", videoJson(h.video)).put("ep", h.ep).put("pos", h.posMs)
                .put("dur", h.durMs).put("fin", h.finished).put("at", h.at)
        }
    }

    fun clearHistory() {
        _history.value = emptyList()
        prefs.edit().remove("history").apply()
    }

    // ---- 收藏 ---------------------------------------------------------------

    fun isFavorite(id: String) = _favorites.value.any { it.id == id }

    fun toggleFavorite(video: Video): Boolean {
        val on = !isFavorite(video.id)
        _favorites.value = if (on) listOf(slim(video)) + _favorites.value else _favorites.value.filter { it.id != video.id }
        writeList("favorites", _favorites.value) { videoJson(it) }
        return on
    }

    // ---- 搜索记录与设置 -----------------------------------------------------

    fun addSearch(q: String) {
        val s = q.trim()
        if (s.isEmpty()) return
        _searches.value = (listOf(s) + _searches.value.filter { it != s }).take(20)
        writeList("searches", _searches.value) { JSONObject().put("q", it) }
    }

    fun clearSearches() {
        _searches.value = emptyList()
        prefs.edit().remove("searches").apply()
    }

    fun setAutoNext(on: Boolean) {
        _autoNext.value = on
        prefs.edit().putBoolean("autoNext", on).apply()
    }

    // ---- 序列化 -------------------------------------------------------------

    private fun slim(v: Video) = Video(id = v.id, title = v.title, cover = v.cover, episodeCount = v.episodeCount, badge = v.badge)

    private fun videoJson(v: Video) = JSONObject().put("id", v.id).put("title", v.title)
        .put("cover", v.cover ?: "").put("n", v.episodeCount).put("badge", v.badge ?: "")

    private fun videoFrom(o: JSONObject) = Video(
        id = o.getString("id"),
        title = o.optString("title"),
        cover = o.optString("cover").ifEmpty { null },
        episodeCount = o.optInt("n"),
        badge = o.optString("badge").ifEmpty { null },
    )

    private fun <T> readList(key: String, map: (JSONObject) -> T): List<T> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> runCatching { map(arr.getJSONObject(i)) }.getOrNull() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun <T> writeList(key: String, list: List<T>, map: (T) -> Any) {
        val arr = JSONArray()
        for (x in list) arr.put(map(x))
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
