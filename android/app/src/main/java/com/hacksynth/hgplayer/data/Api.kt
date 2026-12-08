package com.hacksynth.hgplayer.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale

class ApiException(message: String) : Exception(message)

data class Video(
    val id: String,
    val title: String,
    val cover: String? = null,
    val description: String? = null,
    val tags: List<String> = emptyList(),
    val score: Double? = null,
    val episodeCount: Int = 0,
    val finished: Boolean? = null,
    val plays: Long? = null,
    val likes: Long? = null,
    val favorites: Long? = null,
    val author: String? = null,
    val badge: String? = null,
    val year: Int? = null,
)

data class Episode(val num: Int, val title: String? = null, val locked: Boolean = false) {
    val label get() = "第${num}集"
}

data class VideoDetail(val video: Video, val episodes: List<Episode>, val actors: List<String>)

data class Stream(val url: String, val label: String, val hevc: Boolean) {
    val hls get() = Regex("\\.m3u8(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(url)
}

data class Playback(val streams: List<Stream>, val expiresAt: Long?)

data class Page<T>(val items: List<T>, val hasMore: Boolean)

data class Category(val id: String, val name: String)

data class Post(
    val id: String,
    val title: String,
    val cover: String?,
    val summary: String?,
    val tags: List<String>,
    val publishedAt: String?,
    val hot: Long?,
)

data class PostDetail(
    val id: String,
    val title: String,
    val cover: String?,
    val html: String,
    val author: String?,
    val publishedAt: String?,
    val tags: List<String>,
)

enum class Sort(val label: String) { LATEST("最近更新"), HOT("当前最热"), ORIGINAL("小蓝原创") }

enum class Rank(val id: String, val label: String) { HOT("hot", "热播榜"), RECOMMEND("recommend", "推荐榜"), POTENTIAL("potential", "潜力榜") }

/** huangguoai.com 公开接口。返回体统一是 { status, msg, data }，status == 1 才算成功。 */
object Api {
    private val JSON = "application/json".toMediaType()

    private suspend fun call(path: String, query: Map<String, Any?> = emptyMap(), post: Boolean = false): Any? =
        withContext(Dispatchers.IO) {
            val url = (Net.SITE + path).toHttpUrl().newBuilder().apply {
                for ((k, v) in query) if (v != null) addQueryParameter(k, v.toString())
            }.build()
            val b = Request.Builder().url(url)
                .header("Accept", "application/json, text/plain, */*")
                .header("Origin", Net.SITE)
            // 播放接口的请求体必须是空 JSON：带上 id/ep 会被判为"播放参数无效"。
            if (post) b.post("{}".toRequestBody(JSON))
            val res = try {
                Net.client.newCall(b.build()).await()
            } catch (e: IOException) {
                throw ApiException("网络错误：" + (e.message ?: e.javaClass.simpleName))
            }
            res.use {
                if (it.code == 404) throw ApiException("内容不存在")
                if (!it.isSuccessful) throw ApiException("站点暂时不可用（HTTP ${it.code}）")
                val text = it.body?.string() ?: ""
                val o = try {
                    JSONObject(text)
                } catch (e: Exception) {
                    throw ApiException("站点返回结构已变化")
                }
                if (o.optInt("status", -1) != 1) throw ApiException(o.optString("msg").ifEmpty { "站点返回失败" })
                if (o.isNull("data")) null else o.opt("data")
            }
        }

    suspend fun videos(page: Int, size: Int = 20, cateId: String? = null, sort: Sort = Sort.LATEST): Page<Video> {
        val q = mutableMapOf<String, Any?>("page" to page, "size" to size, "cate_id" to cateId)
        when (sort) {
            Sort.LATEST -> {}
            Sort.HOT -> q["sort"] = "hot_window"
            Sort.ORIGINAL -> {
                q["sort"] = "hot_window"
                q["is_original"] = 1
            }
        }
        return pageOf(call("/api/videos", q), page)
    }

    suspend fun rank(rank: Rank): List<Video> = videosOf(call("/api/ranks/" + rank.id))

    suspend fun search(query: String, page: Int, size: Int = 20): Page<Video> =
        pageOf(call("/api/search", mapOf("q" to query, "page" to page, "size" to size)), page)

    suspend fun hotWords(): List<String> {
        val d = call("/api/search/hot") as? JSONObject ?: return emptyList()
        val arr = d.optJSONArray("items") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            when (val x = arr.opt(i)) {
                is String -> x
                is JSONObject -> x.optString("word").ifEmpty { null }
                else -> null
            }
        }
    }

    private val fallbackCategories = listOf(Category("24", "短剧"), Category("25", "漫剧"))

    suspend fun categories(): List<Category> {
        val d = try {
            call("/api/site/categories/video")
        } catch (e: ApiException) {
            return fallbackCategories
        }
        val arr = (d as? JSONArray) ?: (d as? JSONObject)?.optJSONArray("items") ?: return fallbackCategories
        val out = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.isNull("id")) return@mapNotNull null
            Category(o.get("id").toString(), o.optString("name").ifEmpty { o.optString("title", o.get("id").toString()) })
        }
        return out.ifEmpty { fallbackCategories }
    }

    suspend fun detail(id: String): VideoDetail {
        val d = call("/api/videos/$id") as? JSONObject ?: throw ApiException("详情结构已变化")
        if (d.isNull("id")) d.put("id", id)
        var v = video(d) ?: throw ApiException("详情结构已变化")
        d.optJSONObject("counts")?.let { c ->
            v = v.copy(
                plays = c.optLongOrNull("hot") ?: v.plays,
                likes = c.optLongOrNull("like") ?: v.likes,
                favorites = c.optLongOrNull("collect") ?: v.favorites,
            )
        }
        val eps = mutableListOf<Episode>()
        d.optJSONArray("episodes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val n = e.optInt("ep_num", 0)
                if (n <= 0) continue
                eps += Episode(n, e.optString("title").ifEmpty { null }, e.optInt("status", 1) == 0)
            }
        }
        eps.sortBy { it.num }
        if (eps.isEmpty()) for (n in 1..maxOf(1, v.episodeCount)) eps += Episode(n)
        val actors = d.optJSONArray("actors")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                when (val a = arr.opt(i)) {
                    is String -> a
                    is JSONObject -> a.optString("name").ifEmpty { a.optString("actor_name") }.ifEmpty { null }
                    else -> null
                }
            }
        } ?: emptyList()
        return VideoDetail(v.copy(episodeCount = maxOf(v.episodeCount, eps.size)), eps, actors)
    }

    suspend fun playback(id: String, ep: Int): Playback {
        val d = call("/api/videos/$id/episodes/$ep/playback", post = true) as? JSONObject
            ?: throw ApiException("播放结构已变化")
        val s = d.optJSONObject("streams") ?: throw ApiException("播放结构已变化")
        val out = mutableListOf<Stream>()
        val seen = HashSet<String>()
        for ((key, label) in listOf("main" to "正片", "hevc" to "HEVC", "preview" to "预览")) {
            val url = s.optString(key)
            if (url.isEmpty() || !seen.add(url)) continue
            out += Stream(url, label, key == "hevc")
        }
        if (out.isEmpty()) throw ApiException("没拿到播放地址，可能尚未更新")
        val ts = d.optLong("timestamp", 0)
        return Playback(out, if (ts * 1000 > System.currentTimeMillis()) ts * 1000 else null)
    }

    suspend fun posts(page: Int, size: Int = 20): Page<Post> {
        val d = call("/api/posts", mapOf("page" to page, "size" to size)) as? JSONObject
        val arr = d?.optJSONArray("items") ?: JSONArray()
        val items = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.isNull("id")) return@mapNotNull null
            Post(
                id = o.get("id").toString(),
                title = o.optString("title").ifEmpty { "图文" },
                cover = img(o.optString("cover")),
                summary = o.optString("desc").ifEmpty { null },
                tags = tags(o.optJSONArray("tags")),
                publishedAt = date(o.optString("publish_time").ifEmpty { o.optString("created_at") }),
                hot = o.optLongOrNull("hot"),
            )
        }
        return Page(items, hasMore(d?.optJSONObject("pagination"), page, items.size))
    }

    suspend fun post(id: String): PostDetail {
        val d = call("/api/posts/$id") as? JSONObject ?: throw ApiException("图文不存在")
        val content = d.optString("content").ifEmpty { d.optString("desc") }
        val html = if (Regex("</?(p|div|br|img|h[1-6]|ul|ol|li|blockquote)\\b", RegexOption.IGNORE_CASE).containsMatchIn(content)) content
        else content.split("\n").joinToString("") { "<p>" + android.text.TextUtils.htmlEncode(it) + "</p>" }
        return PostDetail(
            id = id,
            title = d.optString("title").ifEmpty { "图文" },
            cover = img(d.optString("cover")),
            html = html,
            author = d.optJSONObject("author")?.optString("name")?.ifEmpty { null },
            publishedAt = date(d.optString("publish_time").ifEmpty { d.optString("created_at") }),
            tags = tags(d.optJSONArray("tags")),
        )
    }

    // ---- 映射 ---------------------------------------------------------------

    private fun pageOf(d: Any?, page: Int): Page<Video> {
        val items = videosOf(d)
        val pg = (d as? JSONObject)?.optJSONObject("pagination")
        return Page(items, hasMore(pg, page, items.size))
    }

    private fun hasMore(pg: JSONObject?, page: Int, count: Int): Boolean {
        if (pg == null) return false
        val pages = pg.optInt("pages", 0)
        if (pages > 0) return page < pages
        val total = pg.optInt("total", -1)
        val size = pg.optInt("size", 20).coerceAtLeast(1)
        if (total >= 0) return page * size < total
        return count > 0
    }

    private fun videosOf(d: Any?): List<Video> {
        val arr = when (d) {
            is JSONArray -> d
            is JSONObject -> d.optJSONArray("items") ?: d.optJSONArray("list")
            else -> null
        } ?: return emptyList()
        val seen = HashSet<String>()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::video) }.filter { seen.add(it.id) }
    }

    private fun video(o: JSONObject): Video? {
        // 列表用 id，榜单条目用 video_id 指代同一部作品。
        val idRaw = if (!o.isNull("id")) o.get("id") else if (!o.isNull("video_id")) o.get("video_id") else return null
        val id = idRaw.toString()
        val title = o.optString("title").trim()
        if (id.isEmpty() || title.isEmpty()) return null
        val m = o.optJSONObject("metrics")
        val badge = when {
            o.optInt("is_original", 0) == 1 || o.optBoolean("is_original", false) -> "原创"
            o.optInt("is_hot", 0) == 1 || o.optBoolean("is_hot", false) -> "热播"
            o.optInt("rank", 0) > 0 -> "#" + o.optInt("rank")
            else -> null
        }
        val created = o.optString("created_at")
        return Video(
            id = id,
            title = title,
            cover = img(o.optString("cover")),
            description = o.optString("description").ifEmpty { null },
            tags = tags(o.optJSONArray("tags")),
            score = o.optDouble("score").takeIf { !it.isNaN() && it > 0 },
            episodeCount = maxOf(o.optInt("episode_count", 0), o.optInt("total_episodes", 0)),
            finished = if (o.has("is_finished") && !o.isNull("is_finished")) o.optBoolean("is_finished") else null,
            plays = m?.optLongOrNull("play") ?: o.optLongOrNull("hot"),
            likes = m?.optLongOrNull("like") ?: o.optLongOrNull("like_count"),
            favorites = m?.optLongOrNull("collect") ?: o.optLongOrNull("collect_count"),
            author = o.optJSONObject("author")?.optString("name")?.ifEmpty { null },
            badge = badge,
            year = created.take(4).toIntOrNull(),
        )
    }

    private fun tags(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            when (val t = arr.opt(i)) {
                is String -> t
                is JSONObject -> t.optString("name").ifEmpty { t.optString("title") }.ifEmpty { null }
                else -> null
            }
        }.take(20)
    }

    /** 封面可能是相对地址，按站点补全。 */
    fun img(u: String?): String? {
        if (u.isNullOrBlank()) return null
        return when {
            u.startsWith("//") -> "https:$u"
            u.startsWith("http://") || u.startsWith("https://") -> u
            u.startsWith("/") -> Net.SITE + u
            else -> "${Net.SITE}/$u"
        }
    }

    private fun date(s: String?): String? {
        if (s.isNullOrBlank()) return null
        return try {
            val d = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(s) ?: return s
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d)
        } catch (e: Exception) {
            s.take(10)
        }
    }

    private fun JSONObject.optLongOrNull(k: String): Long? {
        if (!has(k) || isNull(k)) return null
        return when (val v = opt(k)) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull()
            else -> null
        }
    }

    /** huangguoai.com/video/{id}（可带 ?ep=） */
    fun matchLink(text: String): Pair<String, Int?>? {
        val m = Regex("huangguoai\\.com/video/(\\d+)[^\\s]*").find(text) ?: return null
        val ep = Regex("[?&](?:ep|episode)=(\\d+)").find(m.value)?.groupValues?.get(1)?.toIntOrNull()
        return m.groupValues[1] to ep
    }
}
