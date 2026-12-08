package com.hacksynth.hgplayer.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.ui.PlayerView
import com.hacksynth.hgplayer.R
import com.hacksynth.hgplayer.data.Store
import com.hacksynth.hgplayer.player.ShortItem
import com.hacksynth.hgplayer.player.ShortsController
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * TikTok 式竖屏流。推荐页和剧集页共用：
 * 上下滑换页，停稳后播放；点按暂停；右侧选集 / 详情 / 收藏 / 倍速 / 横屏。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ShortsPager(
    c: ShortsController,
    active: Boolean,
    onOpenDetail: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    startIndex: Int = 0,
) {
    val pager = rememberPagerState(initialPage = if (c.active >= 0) c.active else startIndex) { c.items.size }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) resumed = true
            if (e == Lifecycle.Event.ON_PAUSE) resumed = false
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val visible = active && resumed
    LaunchedEffect(visible) { c.setVisible(visible) }
    DisposableEffect(Unit) { onDispose { c.setVisible(false) } }

    LaunchedEffect(pager, c.items.size) {
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { if (c.items.isNotEmpty()) c.settle(it) }
    }
    LaunchedEffect(c.scrollRequest) {
        val target = c.scrollRequest ?: return@LaunchedEffect
        c.scrollRequest = null
        if (target in 0 until c.items.size) pager.animateScrollToPage(target)
    }

    var sheetFor by remember { mutableStateOf<ShortItem?>(null) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (c.items.isEmpty()) {
            when {
                c.listError != null -> ErrorState(c.listError!!, { c.more() }, Modifier.align(Alignment.Center))
                else -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        } else {
            VerticalPager(
                state = pager,
                beyondBoundsPageCount = 1,
                key = { c.items.getOrNull(it)?.key ?: it },
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val item = c.items[page]
                ShortPage(
                    c = c,
                    item = item,
                    isActive = page == c.active,
                    series = c.series,
                    onEpisodes = { sheetFor = item },
                    onDetail = { onOpenDetail(item.video.id) },
                )
            }
        }
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.statusBarsPadding().padding(4.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = Color.White)
            }
        }
        if (c.fullscreen) FullscreenPlayer(c)
    }

    sheetFor?.let { item ->
        ModalBottomSheet(onDismissRequest = { sheetFor = null }) {
            EpisodeSheet(item) { ep ->
                sheetFor = null
                c.chooseEpisode(item, ep)
            }
        }
    }

}

@Composable
private fun ShortPage(
    c: ShortsController,
    item: ShortItem,
    isActive: Boolean,
    series: Boolean,
    onEpisodes: () -> Unit,
    onDetail: () -> Unit,
) {
    val favorites by Store.favorites.collectAsState()
    val fav = favorites.any { it.id == item.video.id }
    val tap = remember { MutableInteractionSource() }

    Box(
        Modifier
            .fillMaxSize()
            .clickable(interactionSource = tap, indication = null) { if (isActive) c.togglePause() }
    ) {
        // 模糊背景 + 封面，视频首帧出来前垫底
        Cover(item.video.cover, Modifier.fillMaxSize().blur(30.dp), ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Color(0x99000000)))
        if (!(isActive && item.firstFrame)) {
            Cover(item.video.cover, Modifier.fillMaxSize().background(Color.Transparent), ContentScale.Fit)
        }
        if (isActive) {
            AndroidView(
                factory = { ctx -> (LayoutInflater.from(ctx).inflate(R.layout.player_texture, null) as PlayerView) },
                update = { it.player = if (c.fullscreen) null else c.player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 中间状态
        Box(Modifier.align(Alignment.Center)) {
            when {
                isActive && item.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(item.error!!, color = Color.White, modifier = Modifier.padding(16.dp))
                    FilledTonalButton(onClick = { c.retry() }) { Text("重试") }
                }
                isActive && (item.loading || (c.buffering && !c.userPaused)) -> CircularProgressIndicator(color = Color.White)
                isActive && c.userPaused -> Icon(
                    Icons.Filled.PlayArrow, null, tint = Color(0xCCFFFFFF), modifier = Modifier.size(72.dp)
                )
            }
        }

        // 底部渐变 + 文案
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(220.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000))))
        )
        var descOpen by remember { mutableStateOf(false) }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, end = 84.dp, bottom = 28.dp)
        ) {
            Text(
                item.video.title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                modifier = Modifier.clickable(enabled = !series, onClick = onDetail)
            )
            val total = item.episodeTotal
            val epText = (item.ep?.let { "第${it}集" } ?: "") + if (total > 0) " · 共${total}集" else ""
            if (epText.isNotBlank()) {
                Text(
                    epText.trim(' ', '·'),
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp).clickable(onClick = onEpisodes)
                )
            }
            item.video.description?.let {
                Text(
                    it,
                    color = Color(0xFFDDDDDD),
                    fontSize = 13.sp,
                    maxLines = if (descOpen) 12 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp).clickable { descOpen = !descOpen }
                )
            }
        }

        // 右侧按钮
        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 6.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SideButton(label = if (fav) "已收藏" else "收藏", onClick = { Store.toggleFavorite(item.detail?.video ?: item.video) }) {
                Icon(
                    if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, null,
                    tint = if (fav) MaterialTheme.colorScheme.primary else Color.White, modifier = Modifier.size(30.dp)
                )
            }
            SideButton(label = "选集", onClick = onEpisodes) {
                Icon(Icons.AutoMirrored.Filled.List, null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            if (!series) SideButton(label = "详情", onClick = onDetail) {
                Icon(Icons.Filled.Info, null, tint = Color.White, modifier = Modifier.size(28.dp))
            }
            SideButton(label = "倍速", onClick = { c.cycleSpeed() }) {
                Text(
                    if (c.speed == 1f) "1x" else "${c.speed}x".replace(".0x", "x"),
                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp
                )
            }
            SideButton(label = "横屏", onClick = { if (isActive) c.fullscreen = true }) {
                Text("⤢", color = Color.White, fontSize = 24.sp)
            }
        }

        // 进度条
        if (isActive && c.durationMs > 0) {
            var dragging by remember { mutableStateOf(false) }
            var dragValue by remember { mutableFloatStateOf(0f) }
            val frac = if (dragging) dragValue else c.positionMs.toFloat() / c.durationMs
            if (dragging) {
                Text(
                    "${fmtTime((dragValue * c.durationMs).toLong())} / ${fmtTime(c.durationMs)}",
                    color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center).padding(top = 140.dp)
                )
            }
            Slider(
                value = frac.coerceIn(0f, 1f),
                onValueChange = {
                    dragging = true
                    dragValue = it
                },
                onValueChangeFinished = {
                    c.seekTo((dragValue * c.durationMs).toLong())
                    dragging = false
                },
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color(0xDDFFFFFF),
                    inactiveTrackColor = Color(0x44FFFFFF),
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(24.dp)
                    .padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun SideButton(label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(60.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
    ) {
        Box(Modifier.height(32.dp), contentAlignment = Alignment.Center) { icon() }
        Text(label, color = Color.White, fontSize = 12.sp)
    }
}

@Composable
private fun EpisodeSheet(item: ShortItem, onPick: (Int) -> Unit) {
    val d = item.detail
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(item.video.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("共${item.episodeTotal}集", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        Spacer(Modifier.height(12.dp))
        if (d == null) {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            EpisodeGrid(d.episodes, item.ep, onPick, Modifier.height(320.dp))
        }
    }
}

@Composable
fun EpisodeGrid(
    episodes: List<com.hacksynth.hgplayer.data.Episode>,
    current: Int?,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(56.dp),
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(episodes, key = { it.num }) { ep -> EpisodeChip(ep, ep.num == current) { onPick(ep.num) } }
    }
}

@Composable
fun EpisodeChip(ep: com.hacksynth.hgplayer.data.Episode, current: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier
            .height(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (current) cs.primary else cs.surfaceVariant)
            .clickable(enabled = !ep.locked, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            ep.num.toString(),
            color = when {
                current -> cs.onPrimary
                ep.locked -> cs.onSurfaceVariant.copy(alpha = 0.4f)
                else -> cs.onSurfaceVariant
            },
            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal
        )
    }
}

/** 横屏：同一个播放器挂到带控制条的 PlayerView 上，并切到横屏全屏。 */
@Composable
private fun FullscreenPlayer(c: ShortsController) {
    val activity = LocalContext.current as? Activity
    DisposableEffect(Unit) {
        val window = activity?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ctl?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    BackHandler { c.fullscreen = false }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx -> (LayoutInflater.from(ctx).inflate(R.layout.player_full, null) as PlayerView) },
            update = { it.player = c.player },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        TextButton(onClick = { c.fullscreen = false }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
            Text("退出横屏", color = Color.White)
        }
        c.current()?.let { cur ->
            Text(
                cur.video.title + (cur.ep?.let { " · 第${it}集" } ?: ""),
                color = Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(16.dp)
            )
        }
    }
}
