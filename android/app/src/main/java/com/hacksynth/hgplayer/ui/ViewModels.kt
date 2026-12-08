package com.hacksynth.hgplayer.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hacksynth.hgplayer.data.Api
import com.hacksynth.hgplayer.data.Category
import com.hacksynth.hgplayer.data.Page
import com.hacksynth.hgplayer.data.Post
import com.hacksynth.hgplayer.data.PostDetail
import com.hacksynth.hgplayer.data.Rank
import com.hacksynth.hgplayer.data.Sort
import com.hacksynth.hgplayer.data.Store
import com.hacksynth.hgplayer.data.Video
import com.hacksynth.hgplayer.data.VideoDetail
import com.hacksynth.hgplayer.player.ShortItem
import com.hacksynth.hgplayer.player.ShortsController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 推荐流：按「当前最热」翻页。 */
class FeedViewModel(app: Application) : AndroidViewModel(app) {
    val c = ShortsController(app, viewModelScope, series = false).apply {
        loadMore = { page -> Api.videos(page, size = 10, sort = Sort.HOT).items }
        more()
    }

    override fun onCleared() = c.release()
}

/** 一部剧的竖屏剧集流。 */
class SeriesViewModel(app: Application, val id: String, private val ep: Int?) : AndroidViewModel(app) {
    val c = ShortsController(app, viewModelScope, series = true)
    var startIndex by mutableIntStateOf(-1)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    init {
        load()
    }

    fun load() {
        error = null
        viewModelScope.launch {
            try {
                val d = Api.detail(id)
                val eps = d.episodes.filter { !it.locked }
                if (eps.isEmpty()) throw IllegalStateException("没有可播的分集")
                c.setItems(eps.map { ShortItem(d.video, d, it.num, fixedEp = true) })
                val target = ep ?: Store.historyOf(id)?.ep ?: eps.first().num
                startIndex = eps.indexOfFirst { it.num == target }.coerceAtLeast(0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "加载失败"
            }
        }
    }

    override fun onCleared() = c.release()
}

class DetailViewModel(private val id: String) : ViewModel() {
    var detail by mutableStateOf<VideoDetail?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    init {
        load()
    }

    fun load() {
        error = null
        viewModelScope.launch {
            try {
                detail = Api.detail(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "加载失败"
            }
        }
    }
}

const val RANKS_TAB = "ranks"

class DiscoverViewModel : ViewModel() {
    var categories by mutableStateOf(listOf(Category("all", "全部")))
        private set
    private val lists = HashMap<String, Paged<Video>>()

    init {
        viewModelScope.launch {
            runCatching { Api.categories() }.onSuccess { categories = listOf(Category("all", "全部")) + it }
        }
    }

    fun list(cate: String, sort: Sort): Paged<Video> = lists.getOrPut("$cate|$sort") {
        Paged(viewModelScope, { it.id }) { p -> Api.videos(p, 21, if (cate == "all") null else cate, sort) }
    }

    fun rank(rank: Rank): Paged<Video> = lists.getOrPut("rank|$rank") {
        Paged(viewModelScope, { it.id }) { p -> if (p == 1) Page(Api.rank(rank), false) else Page(emptyList(), false) }
    }
}

class SearchViewModel : ViewModel() {
    var query by mutableStateOf("")
    var submitted by mutableStateOf<String?>(null)
        private set
    var results by mutableStateOf<Paged<Video>?>(null)
        private set
    var hot by mutableStateOf<List<String>>(emptyList())
        private set

    init {
        viewModelScope.launch { hot = runCatching { Api.hotWords() }.getOrDefault(emptyList()) }
    }

    fun submit(q: String) {
        val s = q.trim()
        if (s.isEmpty()) return
        query = s
        Store.addSearch(s)
        submitted = s
        results = Paged(viewModelScope, { it.id }) { p -> Api.search(s, p) }
    }

    fun clear() {
        query = ""
        submitted = null
        results = null
    }
}

class PostsViewModel : ViewModel() {
    val paged = Paged<Post>(viewModelScope, { it.id }) { p -> Api.posts(p) }
}

class PostDetailViewModel(private val id: String) : ViewModel() {
    var post by mutableStateOf<PostDetail?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    init {
        load()
    }

    fun load() {
        error = null
        viewModelScope.launch {
            try {
                post = Api.post(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "加载失败"
            }
        }
    }
}
