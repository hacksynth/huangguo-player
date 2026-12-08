package com.hacksynth.hgplayer.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.text.method.LinkMovementMethod
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.HtmlCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hacksynth.hgplayer.BuildConfig
import com.hacksynth.hgplayer.data.Api
import com.hacksynth.hgplayer.data.Post
import com.hacksynth.hgplayer.data.Rank
import com.hacksynth.hgplayer.data.Sort
import com.hacksynth.hgplayer.data.Store
import com.hacksynth.hgplayer.data.Video

// ---- 发现 ----------------------------------------------------------------------

@Composable
fun DiscoverScreen(vm: DiscoverViewModel, onOpen: (Video) -> Unit) {
    var tab by rememberSaveable { mutableStateOf("all") }
    var sort by rememberSaveable { mutableStateOf(Sort.LATEST) }
    var rank by rememberSaveable { mutableStateOf(Rank.HOT) }
    val tabs = vm.categories.map { it.id to it.name } + (RANKS_TAB to "排行榜")
    val selected = tabs.indexOfFirst { it.first == tab }.coerceAtLeast(0)

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScrollableTabRow(selectedTabIndex = selected, edgePadding = 8.dp) {
            tabs.forEach { (id, name) ->
                Tab(selected = id == tab, onClick = { tab = id }, text = { Text(name) })
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tab == RANKS_TAB) Rank.entries.forEach { r ->
                FilterChip(selected = r == rank, onClick = { rank = r }, label = { Text(r.label) })
            } else Sort.entries.forEach { s ->
                FilterChip(selected = s == sort, onClick = { sort = s }, label = { Text(s.label) })
            }
        }
        val paged = if (tab == RANKS_TAB) vm.rank(rank) else vm.list(tab, sort)
        androidx.compose.runtime.key(paged) {
            VideoGrid(paged, onOpen)
        }
    }
}

// ---- 搜索 ----------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(vm: SearchViewModel, onOpen: (Video) -> Unit, onLink: (String, Int?) -> Unit) {
    val history by Store.searches.collectAsState()
    fun go(q: String) {
        val link = Api.matchLink(q)
        if (link != null) onLink(link.first, link.second) else vm.submit(q)
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        OutlinedTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            placeholder = { Text("搜索剧名，或粘贴 huangguoai.com 链接") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (vm.query.isNotEmpty()) IconButton(onClick = { vm.clear() }) { Icon(Icons.Filled.Clear, "清空") }
            },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { go(vm.query) }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
        )
        val results = vm.results
        if (vm.submitted != null && results != null) {
            androidx.compose.runtime.key(results) { VideoGrid(results, onOpen, empty = "没有找到「${vm.submitted}」") }
        } else {
            Column(Modifier.fillMaxSize()) {
                if (history.isNotEmpty()) {
                    SectionTitle("搜索记录") { TextButton(onClick = { Store.clearSearches() }) { Text("清空") } }
                    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        history.forEach { q -> SuggestionChip(onClick = { go(q) }, label = { Text(q) }) }
                    }
                }
                if (vm.hot.isNotEmpty()) {
                    SectionTitle("热搜")
                    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        vm.hot.forEach { q -> SuggestionChip(onClick = { go(q) }, label = { Text(q) }) }
                    }
                }
            }
        }
    }
}

// ---- 我的 ----------------------------------------------------------------------

@Composable
fun MeScreen(onOpen: (Video) -> Unit, onResume: (String, Int) -> Unit, onNav: (String) -> Unit) {
    val history by Store.history.collectAsState()
    val favorites by Store.favorites.collectAsState()
    val autoNext by Store.autoNext.collectAsState()
    val ctx = LocalContext.current

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text("我的", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
        }
        item {
            SectionTitle("继续观看") { if (history.isNotEmpty()) TextButton(onClick = { onNav("history") }) { Text("全部") } }
            if (history.isEmpty()) Text("还没有观看记录", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
            else LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(history.take(20), key = { it.video.id }) { h ->
                    VideoCard(
                        h.video,
                        onClick = { onResume(h.video.id, h.ep) },
                        modifier = Modifier.width(108.dp),
                        progress = if (h.durMs > 0) h.posMs.toFloat() / h.durMs else null,
                        subtitle = "看到第${h.ep}集",
                    )
                }
            }
        }
        item {
            SectionTitle("收藏") { if (favorites.isNotEmpty()) TextButton(onClick = { onNav("favorites") }) { Text("全部") } }
            if (favorites.isEmpty()) Text("在播放页点心形收藏", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
            else LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(favorites.take(20), key = { it.id }) { v -> VideoCard(v, onClick = { onOpen(v) }, modifier = Modifier.width(108.dp)) }
            }
        }
        item { Spacer(Modifier.height(12.dp)); HorizontalDivider() }
        item {
            ListItem(
                headlineContent = { Text("图文专栏") },
                supportingContent = { Text("站点的图文与爆料") },
                modifier = Modifier.clickable { onNav("posts") }
            )
        }
        item {
            ListItem(
                headlineContent = { Text("自动连播") },
                supportingContent = { Text("一集播完自动放下一集") },
                trailingContent = { Switch(checked = autoNext, onCheckedChange = { Store.setAutoNext(it) }) },
            )
        }
        item {
            ListItem(
                headlineContent = { Text("清空观看记录") },
                modifier = Modifier.clickable { Store.clearHistory() }
            )
        }
        item {
            ListItem(
                headlineContent = { Text("关于 HG Player") },
                supportingContent = { Text("版本 ${BuildConfig.VERSION_NAME} · 检查更新") },
                modifier = Modifier.clickable {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/hacksynth/huangguo-player/releases/tag/android-latest")))
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(kind: String, onBack: () -> Unit, onOpen: (Video) -> Unit, onResume: (String, Int) -> Unit) {
    val history by Store.history.collectAsState()
    val favorites by Store.favorites.collectAsState()
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (kind == "history") "观看记录" else "收藏") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            actions = { if (kind == "history" && history.isNotEmpty()) TextButton(onClick = { Store.clearHistory() }) { Text("清空") } }
        )
    }) { pad ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(pad)
        ) {
            if (kind == "history") items(history, key = { it.video.id }) { h ->
                VideoCard(
                    h.video, onClick = { onResume(h.video.id, h.ep) },
                    progress = if (h.durMs > 0) h.posMs.toFloat() / h.durMs else null,
                    subtitle = "看到第${h.ep}集",
                )
            } else items(favorites, key = { it.id }) { v -> VideoCard(v, onClick = { onOpen(v) }) }
        }
    }
}

// ---- 详情 ----------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(id: String, onBack: () -> Unit, onPlay: (String, Int) -> Unit, onSearch: (String) -> Unit) {
    val vm: DetailViewModel = viewModel(key = "detail-$id") { DetailViewModel(id) }
    val history by Store.history.collectAsState()
    val favorites by Store.favorites.collectAsState()
    val hist = history.firstOrNull { it.video.id == id }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(vm.detail?.video?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
        )
    }) { pad ->
        val d = vm.detail
        when {
            d == null && vm.error != null -> ErrorState(vm.error!!, { vm.load() }, Modifier.padding(pad))
            d == null -> CenterLoading(Modifier.padding(pad))
            else -> {
                val v = d.video
                val fav = favorites.any { it.id == id }
                var descOpen by remember { mutableStateOf(false) }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(56.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(pad)
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row {
                            Cover(v.cover, Modifier.width(112.dp).aspectRatio(3f / 4f).clip(RoundedCornerShape(10.dp)))
                            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                                Text(v.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                val meta = listOfNotNull(
                                    v.score?.let { "${it}分" },
                                    v.year?.toString(),
                                    when (v.finished) { true -> "已完结"; false -> "连载中"; else -> null },
                                    "${d.episodes.size}集",
                                ).joinToString(" · ")
                                Text(meta, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                                val stats = listOfNotNull(
                                    v.plays?.let { "${fmtCount(it)}播放" },
                                    v.favorites?.let { "${fmtCount(it)}收藏" },
                                ).joinToString(" · ")
                                if (stats.isNotEmpty()) Text(stats, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                                v.author?.let { Text("作者 $it", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
                            }
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val first = d.episodes.firstOrNull { !it.locked }?.num ?: 1
                            Button(onClick = { onPlay(id, hist?.ep ?: first) }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Filled.PlayArrow, null)
                                Text(if (hist != null) "继续第${hist.ep}集" else "开始播放", modifier = Modifier.padding(start = 4.dp))
                            }
                            OutlinedButton(onClick = { Store.toggleFavorite(v) }) {
                                Icon(if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, null)
                                Text(if (fav) "已收藏" else "收藏", modifier = Modifier.padding(start = 4.dp))
                            }
                        }
                    }
                    if (v.tags.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            v.tags.forEach { t -> AssistChip(onClick = { onSearch(t) }, label = { Text(t) }) }
                        }
                    }
                    v.description?.let { desc ->
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                desc,
                                maxLines = if (descOpen) Int.MAX_VALUE else 4,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.clickable { descOpen = !descOpen }
                            )
                        }
                    }
                    if (d.actors.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("演员：" + d.actors.joinToString("、"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("选集 · 共${d.episodes.size}集", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                    }
                    items(d.episodes, key = { it.num }) { ep -> EpisodeChip(ep, ep.num == hist?.ep) { onPlay(id, ep.num) } }
                }
            }
        }
    }
}

// ---- 剧集竖屏流 ----------------------------------------------------------------

@Composable
fun SeriesScreen(id: String, ep: Int?, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val vm: SeriesViewModel = viewModel(key = "series-$id-$ep") { SeriesViewModel(app, id, ep) }
    LightStatusBarIcons()
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            vm.error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ErrorState(vm.error!!, { vm.load() })
            }
            vm.startIndex < 0 -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> ShortsPager(vm.c, active = true, onOpenDetail = {}, onBack = onBack, startIndex = vm.startIndex)
        }
    }
}

// ---- 图文 ----------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostsScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val vm: PostsViewModel = viewModel()
    val paged = vm.paged
    val state = rememberLazyListState()
    LaunchedEffect(Unit) { if (!paged.loadedOnce) paged.loadMore() }
    val nearEnd by remember {
        derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 4 }
    }
    LaunchedEffect(nearEnd, paged.items.size) { if (nearEnd && paged.items.isNotEmpty()) paged.loadMore() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("图文专栏") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
        )
    }) { pad ->
        LazyColumn(state = state, modifier = Modifier.padding(pad), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(paged.items, key = { it.id }) { p -> PostRow(p) { onOpen(p.id) } }
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    when {
                        paged.error != null -> ErrorState(paged.error!!, { paged.loadMore() })
                        paged.loading -> CircularProgressIndicator(Modifier.size(28.dp))
                        paged.end -> Text("没有更多了", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun PostRow(p: Post, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)) {
        Cover(p.cover, Modifier.width(120.dp).aspectRatio(4f / 3f).clip(RoundedCornerShape(10.dp)))
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(p.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            val meta = listOfNotNull(p.publishedAt, p.hot?.let { "${fmtCount(it)}热度" }).joinToString(" · ")
            Text(meta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

private sealed interface Block {
    data class Html(val html: String) : Block
    data class Img(val url: String) : Block
}

private fun blocksOf(html: String): List<Block> {
    val out = mutableListOf<Block>()
    val re = Regex("<img[^>]*?src\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>", RegexOption.IGNORE_CASE)
    var last = 0
    for (m in re.findAll(html)) {
        val text = html.substring(last, m.range.first)
        if (text.replace(Regex("<[^>]+>|&nbsp;|\\s"), "").isNotEmpty()) out += Block.Html(text)
        Api.img(m.groupValues[1])?.let { out += Block.Img(it) }
        last = m.range.last + 1
    }
    val tail = html.substring(last)
    if (tail.replace(Regex("<[^>]+>|&nbsp;|\\s"), "").isNotEmpty()) out += Block.Html(tail)
    return out
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PostDetailScreen(id: String, onBack: () -> Unit) {
    val vm: PostDetailViewModel = viewModel(key = "post-$id") { PostDetailViewModel(id) }
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val linkColor = MaterialTheme.colorScheme.primary.toArgb()
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("图文") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
        )
    }) { pad ->
        val p = vm.post
        when {
            p == null && vm.error != null -> ErrorState(vm.error!!, { vm.load() }, Modifier.padding(pad))
            p == null -> CenterLoading(Modifier.padding(pad))
            else -> {
                val blocks = remember(p) { blocksOf(p.html) }
                LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Text(p.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        val meta = listOfNotNull(p.author, p.publishedAt).joinToString(" · ")
                        if (meta.isNotEmpty()) Text(meta, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    }
                    if (blocks.none { it is Block.Img } && p.cover != null) item {
                        Cover(p.cover, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)), ContentScale.FillWidth)
                    }
                    items(blocks) { b ->
                        when (b) {
                            is Block.Img -> Cover(b.url, Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)), ContentScale.FillWidth)
                            is Block.Html -> AndroidView(
                                factory = { ctx ->
                                    TextView(ctx).apply {
                                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                                        setLineSpacing(0f, 1.3f)
                                        movementMethod = LinkMovementMethod.getInstance()
                                    }
                                },
                                update = {
                                    it.setTextColor(textColor)
                                    it.setLinkTextColor(linkColor)
                                    it.text = HtmlCompat.fromHtml(b.html, HtmlCompat.FROM_HTML_MODE_COMPACT).trim()
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    if (p.tags.isNotEmpty()) item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            p.tags.forEach { t -> SuggestionChip(onClick = {}, label = { Text(t) }) }
                        }
                    }
                }
            }
        }
    }
}
