package com.hacksynth.hgplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.hacksynth.hgplayer.data.Page
import com.hacksynth.hgplayer.data.Video
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

fun fmtCount(n: Long?): String {
    if (n == null) return ""
    return when {
        n >= 100_000_000 -> String.format("%.1f亿", n / 100_000_000.0)
        n >= 10_000 -> String.format("%.1f万", n / 10_000.0)
        else -> n.toString()
    }
}

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun Cover(url: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = contentScale,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

@Composable
fun VideoCard(video: Video, onClick: () -> Unit, modifier: Modifier = Modifier, progress: Float? = null, subtitle: String? = null) {
    Column(modifier.clickable(onClick = onClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(10.dp))
        ) {
            Cover(video.cover, Modifier.fillMaxSize())
            video.badge?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA000000))))
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                val info = subtitle ?: when {
                    video.episodeCount > 0 && video.finished == true -> "${video.episodeCount}集全"
                    video.episodeCount > 0 -> "共${video.episodeCount}集"
                    else -> ""
                }
                Text(info, color = Color.White, fontSize = 11.sp, maxLines = 1, modifier = Modifier.align(Alignment.CenterEnd))
            }
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.dp),
                )
            }
        }
        Text(
            video.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp)
        )
    }
}

@Composable
fun CenterLoading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
fun ErrorState(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (onRetry != null) TextButton(onClick = onRetry) { Text("重试") }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.CenterStart))
        if (action != null) Box(Modifier.align(Alignment.CenterEnd)) { action() }
    }
}

/** 简单的分页列表状态。 */
class Paged<T>(
    private val scope: CoroutineScope,
    private val keyOf: (T) -> String,
    private val loader: suspend (page: Int) -> Page<T>,
) {
    val items = mutableStateListOf<T>()
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var end by mutableStateOf(false)
        private set
    var loadedOnce by mutableStateOf(false)
        private set
    private var page = 1
    private val seen = HashSet<String>()
    private var job: Job? = null

    fun loadMore() {
        if (loading || end) return
        loading = true
        error = null
        job = scope.launch {
            try {
                val r = loader(page)
                page++
                for (x in r.items) if (seen.add(keyOf(x))) items += x
                end = !r.hasMore || r.items.isEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "加载失败"
            } finally {
                loading = false
                loadedOnce = true
            }
        }
    }

    fun refresh() {
        job?.cancel()
        loading = false
        items.clear()
        seen.clear()
        page = 1
        end = false
        error = null
        loadMore()
    }
}

@Composable
fun VideoGrid(
    paged: Paged<Video>,
    onOpen: (Video) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(12.dp),
    empty: String = "暂无内容",
    header: (LazyGridScope.() -> Unit)? = null,
) {
    val state = rememberLazyGridState()
    LaunchedEffect(paged) { if (!paged.loadedOnce && paged.items.isEmpty()) paged.loadMore() }
    val nearEnd by remember {
        derivedStateOf {
            val last = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= state.layoutInfo.totalItemsCount - 6
        }
    }
    LaunchedEffect(nearEnd, paged.items.size) { if (nearEnd && paged.items.isNotEmpty()) paged.loadMore() }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp),
        state = state,
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        header?.invoke(this)
        items(paged.items, key = { "v" + it.id }) { v -> VideoCard(v, onClick = { onOpen(v) }) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                when {
                    paged.error != null -> ErrorState(paged.error!!, { paged.loadMore() })
                    paged.loading -> CircularProgressIndicator(Modifier.size(28.dp))
                    paged.items.isEmpty() && paged.loadedOnce -> Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    paged.end && paged.items.isNotEmpty() -> Text("没有更多了", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> Spacer(Modifier.height(1.dp))
                }
            }
        }
    }
}
