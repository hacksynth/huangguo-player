package com.hacksynth.hgplayer.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

/** 深色背景页（视频页）用浅色状态栏图标。 */
@Composable
fun LightStatusBarIcons(light: Boolean = true) {
    val view = LocalView.current
    val dark = isSystemInDarkTheme()
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = if (light) false else !dark
    }
}

private fun NavController.openDetail(id: String) = navigate("detail/$id")
private fun NavController.play(id: String, ep: Int?) = navigate("play/$id" + (ep?.let { "?ep=$it" } ?: ""))

@Composable
fun AppRoot(pendingLink: MutableState<Pair<String, Int?>?>) {
    val nav = rememberNavController()
    val link = pendingLink.value
    LaunchedEffect(link) {
        if (link != null) {
            pendingLink.value = null
            if (link.second != null) nav.play(link.first, link.second) else nav.openDetail(link.first)
        }
    }

    NavHost(nav, startDestination = "main") {
        composable("main") {
            MainScreen(nav)
        }
        composable("detail/{id}") { e ->
            val id = e.arguments?.getString("id") ?: return@composable
            LightStatusBarIcons(false)
            DetailScreen(
                id,
                onBack = { nav.popBackStack() },
                onPlay = { vid, ep -> nav.play(vid, ep) },
                onSearch = { q -> nav.navigate("search/" + android.net.Uri.encode(q)) },
            )
        }
        composable(
            "play/{id}?ep={ep}",
            arguments = listOf(navArgument("ep") { type = NavType.IntType; defaultValue = -1 })
        ) { e ->
            val id = e.arguments?.getString("id") ?: return@composable
            val ep = e.arguments?.getInt("ep")?.takeIf { it > 0 }
            SeriesScreen(id, ep, onBack = { nav.popBackStack() })
        }
        composable("search/{q}") { e ->
            val q = e.arguments?.getString("q") ?: ""
            val vm: SearchViewModel = viewModel(key = "search-$q")
            LaunchedEffect(q) { if (vm.submitted == null) vm.submit(q) }
            LightStatusBarIcons(false)
            SearchScreen(vm, onOpen = { nav.openDetail(it.id) }, onLink = { id, ep -> nav.play(id, ep) })
        }
        composable("history") {
            LightStatusBarIcons(false)
            LibraryScreen("history", { nav.popBackStack() }, { nav.openDetail(it.id) }, { id, ep -> nav.play(id, ep) })
        }
        composable("favorites") {
            LightStatusBarIcons(false)
            LibraryScreen("favorites", { nav.popBackStack() }, { nav.openDetail(it.id) }, { id, ep -> nav.play(id, ep) })
        }
        composable("posts") {
            LightStatusBarIcons(false)
            PostsScreen(onBack = { nav.popBackStack() }, onOpen = { nav.navigate("post/$it") })
        }
        composable("post/{id}") { e ->
            val id = e.arguments?.getString("id") ?: return@composable
            LightStatusBarIcons(false)
            PostDetailScreen(id, onBack = { nav.popBackStack() })
        }
    }
}

private data class TabDef(val label: String, val icon: ImageVector)

private val TABS = listOf(
    TabDef("推荐", Icons.Filled.PlayArrow),
    TabDef("发现", Icons.Filled.Home),
    TabDef("搜索", Icons.Filled.Search),
    TabDef("我的", Icons.Filled.Person),
)

@Composable
private fun MainScreen(nav: NavController) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val feed: FeedViewModel = viewModel()
    val discover: DiscoverViewModel = viewModel()
    val search: SearchViewModel = viewModel()
    val immersive = tab == 0
    LightStatusBarIcons(immersive)

    Scaffold(
        containerColor = if (immersive) Color.Black else androidx.compose.material3.MaterialTheme.colorScheme.background,
        bottomBar = {
            if (!(immersive && feed.c.fullscreen)) {
                NavigationBar(
                    containerColor = if (immersive) Color.Black else androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    TABS.forEachIndexed { i, t ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { Icon(t.icon, null) },
                            label = { Text(t.label) },
                            colors = if (immersive) NavigationBarItemDefaults.colors(
                                selectedIconColor = Color.White,
                                selectedTextColor = Color.White,
                                unselectedIconColor = Color(0xFF9E9E9E),
                                unselectedTextColor = Color(0xFF9E9E9E),
                                indicatorColor = Color(0x33FFFFFF),
                            ) else NavigationBarItemDefaults.colors(),
                        )
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
            when (tab) {
                0 -> ShortsPager(feed.c, active = true, onOpenDetail = { nav.openDetail(it) })
                1 -> DiscoverScreen(discover, onOpen = { nav.openDetail(it.id) })
                2 -> SearchScreen(search, onOpen = { nav.openDetail(it.id) }, onLink = { id, ep -> nav.play(id, ep) })
                else -> MeScreen(
                    onOpen = { nav.openDetail(it.id) },
                    onResume = { id, ep -> nav.play(id, ep) },
                    onNav = { nav.navigate(it) },
                )
            }
        }
    }
}
