package com.muse.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.navigation.NavType
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.muse.android.R
import com.muse.core.design.MuseSpacing
import com.muse.core.design.MuseTheme
import com.muse.core.design.component.BaBackground
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaClickFxBox
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaSplashScreen
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSnackbarHost
import com.muse.core.design.component.MuseTopBar
import com.muse.core.player.PlayerController
import com.muse.core.player.ui.FullPlayer
import com.muse.android.ui.library.LibraryScreen
import com.muse.android.ui.library.FavoritesPlaylistsScreen
import com.muse.android.ui.library.OnlineLibraryScreen
import com.muse.android.ui.plugins.PluginMarketScreen
import com.muse.android.ui.sources.MusicSourcesScreen
import com.muse.android.ui.discover.DiscoverScreen
import com.muse.android.ui.collection.CollectionDetailScreen
import com.muse.android.platform.Platform
import com.muse.android.ui.login.ProviderLoginScreen
import com.muse.android.ui.search.SearchScreen
import com.muse.android.ui.menu.MenuScreen
import com.muse.android.ui.recent.RecentScreen
import com.muse.android.ui.lyrics.LyricsPane
import com.muse.android.ui.collect.CollectSheet
import java.net.URLEncoder
import kotlinx.coroutines.flow.collect

/** 「播放器优先」路由（ADR-031）：PLAYER 为根，其余从菜单 / 搜索 / 设置进 */
object Routes {
    const val DISCOVER = "discover"
    /** 本地曲库（菜单「曲库」固定进这里，与当前平台无关） */
    const val LIBRARY = "library"
    /** 当前在线平台的歌单 / 收藏 / 喜欢（菜单「我的歌单」；本地平台时显示切换引导） */
    const val PLAYLISTS = "playlists"
    const val SEARCH = "search"
    const val PLAYER = "player"
    /** 播放页左上角 ≡：所有非播放功能的统一入口（ADR-031） */
    const val MENU = "menu"
    /** 最近播放（从菜单进；原首页区块移到这里） */
    const val RECENT = "recent"
    const val LOGIN = "login/{providerId}"
    /** 「音乐来源」：平台卡网格 + 第三方插件入口（对齐 Rhine 设置里的「音乐平台」） */
    const val SOURCES = "sources"
    /** 「插件管理」：插件市场 + 已安装（对齐 Rhine） */
    const val PLUGINS = "plugins"
    /** 合集详情（M9.3）：专辑 / 歌单 / 榜单共用；title / subtitle 是列表卡片带过来的占位文案 */
    const val COLLECTION = "collection/{providerId}/{kind}/{id}?title={title}&subtitle={subtitle}"

    fun login(providerId: String) = "login/$providerId"

    fun collection(ref: com.muse.core.model.EntityRef, title: String?, subtitle: String? = null): String {
        val enc = { s: String? -> s?.let { URLEncoder.encode(it, "UTF-8") } ?: "" }
        return "collection/${enc(ref.providerId)}/${ref.kind.name}/${enc(ref.id)}" +
            "?title=${enc(title)}&subtitle=${enc(subtitle)}"
    }
}

@Composable
fun MuseApp(
        viewModel: AppViewModel = hiltViewModel(),
        playerController: PlayerController,
    ) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val reduceMotion by viewModel.reduceMotion.collectAsStateWithLifecycle()
        val playerState by playerController.state.collectAsStateWithLifecycle()
        val qualityOptions by viewModel.qualityOptions.collectAsStateWithLifecycle()
        val selectedQuality by viewModel.selectedQuality.collectAsStateWithLifecycle()
        val currentPlatform by viewModel.currentPlatform.collectAsStateWithLifecycle()
        val platforms by viewModel.platforms.collectAsStateWithLifecycle()
          // 正在播放的曲目来自哪个平台（切换平台会清队列，所以它总是 == 当前平台；用曲目的 providerId 更稳）
          val playingProviderName = platforms.firstOrNull { it.id == playerState.providerId }?.name
          val favorites by viewModel.favorites.collectAsStateWithLifecycle()
          val platformLiked by viewModel.platformLiked.collectAsStateWithLifecycle()
          val favoriteMessage by viewModel.favoriteMessage.collectAsStateWithLifecycle()
          val queueMessage by viewModel.queueMessage.collectAsStateWithLifecycle()
          var collectOpen by remember { mutableStateOf(false) }
          // 当前音源是否支持「收藏到收藏夹」（B 站 / 网易云 / QQ / 酷狗 / 波点 支持；本地 / 塞壬唱片不显示入口）
          val collectAvailable = playerState.providerId?.let { viewModel.supportsFolderCollect(it) } == true
          // 回到前台时刷新当前歌曲的平台喜欢状态（可能在平台 App 里点过红心 / 收藏夹）
          val lifecycleOwner = LocalLifecycleOwner.current
          DisposableEffect(lifecycleOwner) {
              val observer = LifecycleEventObserver { _, event ->
                  if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshPlatformLiked()
              }
              lifecycleOwner.lifecycle.addObserver(observer)
              onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
          }
          val context = androidx.compose.ui.platform.LocalContext.current
          // 红心收藏结果用 Toast 提示（播放页没有全局 Snackbar）
          LaunchedEffect(favoriteMessage) {
              favoriteMessage?.let {
                  android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
                  viewModel.clearFavoriteMessage()
              }
          }
          LaunchedEffect(queueMessage) {
              queueMessage?.let {
                  android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
                  viewModel.clearQueueMessage()
              }
          }

    MuseTheme(themeMode = themeMode, reduceMotion = reduceMotion) {
        val navController = rememberNavController()
        val backStack by navController.currentBackStackEntryAsState()
        val currentRoute = backStack?.destination?.route
        // 安全返回：只有触发返回的页面本身仍是当前页时才 pop。
        // Navigation 的退场动画期间旧页面仍会接收点击：切源后按返回、紧接着又点新页面同位置的按钮时，
        // 旧页面的返回回调会再 pop 一次，把起始页播放页也弹出导航栈，NavHost 空栈后只剩背景（表现像卡死）。
        // 用 backStackEntry.id 校验后，退场中的旧页面点击不会再误伤新页面。
        val popFrom: (NavBackStackEntry) -> Unit = { entry ->
            if (navController.currentBackStackEntry?.id == entry.id) navController.popBackStack()
        }
        // 全局播放错误（CDN 过期 / 断网 / 解码失败）：Service 侧自动跳过失败后才在这里弹出
        val playerSnackbar = remember { SnackbarHostState() }
        LaunchedEffect(playerState.error) {
            playerState.error?.let {
                playerSnackbar.showSnackbar(it)
                playerController.clearError()
            }
        }

        // 「播放器优先」（ADR-031）：启动即播放页，所有其他功能从顶栏 ≡ / 搜索 / 设置 三个入口进
          val openPlayer: () -> Unit = {
              navController.navigate(Routes.PLAYER) { launchSingleTop = true }
          }
          // 点歌后自动跳回播放页（任何列表页选歌都生效；自动切歌 / 会话恢复不触发）
          LaunchedEffect(playerController) {
              playerController.playRequested.collect {
                  navController.navigate(Routes.PLAYER) {
                      launchSingleTop = true
                      popUpTo(Routes.PLAYER) { inclusive = false }
                  }
              }
          }

        // 开屏：每次进程启动播放一次（配置变化不重播）；「减少动效」时由 BaSplashScreen 立即结束
        var showSplash by rememberSaveable { mutableStateOf(true) }
        // 第一帧只画开屏（尽快结束系统静态底），随后两帧内再把应用内容挂到开屏动画背后准备
        var appReady by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            withFrameNanos { }
            appReady = true
        }

        Box(modifier = Modifier.fillMaxSize()) {
            if (appReady) {
            // 全局 BA 点击光效：包住整个应用（含播放页 / 弹窗），在 Initial 阶段观察按下、不消费事件
            BaClickFxBox(modifier = Modifier.fillMaxSize(), enabled = !reduceMotion) {
            // 蔚蓝档案风格背景：浅蓝渐变 + 网格 + 十字 + 呼吸亮带（根容器只画一次，各页面透明叠加）
            // 开屏覆盖期间暂停呼吸动画，把帧预算让给开屏
            BaBackground(animate = !showSplash) {
                Scaffold(
                    containerColor = Color.Transparent,
                    snackbarHost = {
                        // 播放页自己有 BaNotice 提示区，这里只在其他页面显示
                        if (currentRoute != Routes.PLAYER) {
                            BaSnackbarHost(
                                hostState = playerSnackbar,
                                tone = BaNoticeTone.Error,
                                modifier = Modifier.padding(bottom = 24.dp),
                            )
                        }
                    },
                ) { padding ->
                NavHost(
                    navController = navController,
                    startDestination = Routes.PLAYER,
                    modifier = Modifier.padding(padding),
                ) {
                composable(
                    Routes.PLAYER,
                    enterTransition = { androidx.compose.animation.fadeIn() },
                    exitTransition = { androidx.compose.animation.fadeOut() },
                ) {
                    FullPlayer(
                        state = playerState,
                        onTogglePlay = playerController::togglePlayPause,
                        onNext = playerController::next,
                        onPrevious = playerController::previous,
                        onSeekTo = playerController::seekTo,
                        onSetPlayMode = playerController::setPlayMode,
                        onOpenMenu = { navController.navigate(Routes.MENU) },
                        onOpenSearch = { navController.navigate(Routes.SEARCH) },
                        // ⚙ 直达音乐来源：播放页上想换源时最短路径
                        onOpenSettings = { navController.navigate(Routes.SOURCES) },
                        lyricsContent = { LyricsPane(playerController = playerController) },
                        providerName = playingProviderName,
                          qualityOptions = qualityOptions,
                          currentQualityId = selectedQuality,
                          onSelectQuality = viewModel::selectQuality,
                          favoriteAvailable = playerState.currentKey != null,
                          // 本机红心 或 平台已喜欢（平台 App 里点的红心 / B 站任一收藏夹）都点亮
                          isFavorite = favorites.any { it.key == playerState.currentKey } ||
                              platformLiked[playerState.currentKey] == true,
                          onToggleFavorite = viewModel::toggleFavorite,
                          onOpenCollect = if (collectAvailable) ({ collectOpen = true }) else null,
                          // 播放列表面板可能展示整张来源歌单（含未解析曲目），由 AppViewModel 统一处理：
                          // 已解析 → 直接跳转；未解析 → 从该位置按来源重新起播并继续懒解析
                          onPlayAt = viewModel::onQueuePlayAt,
                          onRemoveFromQueue = viewModel::onQueueRemoveAt,
                      )
                }
                composable(Routes.MENU) { entry ->
                    MenuScreen(
                        platformName = currentPlatform?.let { p -> platforms.firstOrNull { it.id == p.id }?.name } ?: Platform.Local.NAME,
                        onBack = { popFrom(entry) },
                        onOpenLibrary = { navController.navigate(Routes.LIBRARY) { launchSingleTop = true } },
                        onOpenPlaylists = { navController.navigate(Routes.PLAYLISTS) { launchSingleTop = true } },
                        onOpenRecent = { navController.navigate(Routes.RECENT) },
                        onOpenDiscover = { navController.navigate(Routes.DISCOVER) },
                    )
                }
                composable(Routes.SEARCH) { entry ->
                    SearchScreen(
                        onOpenSettings = { navController.navigate(Routes.SOURCES) },
                        onBack = { popFrom(entry) },
                        onAddToQueue = { song -> viewModel.addToQueue(song) },
                    )
                }
                composable(Routes.RECENT) { entry ->
                    RecentScreen(
                        onBack = { popFrom(entry) },
                        onAddToQueue = { entity -> viewModel.addToQueue(entity) },
                    )
                }
                composable(Routes.DISCOVER) { entry ->
                    // ADR-019：发现页按当前平台渲染；点专辑 / 歌单卡 → 合集详情（M9.3）
                    DiscoverScreen(
                        onOpenSettings = { navController.navigate(Routes.SOURCES) },
                        onBack = { popFrom(entry) },
                        onOpenCollection = { ref, title, subtitle ->
                            navController.navigate(Routes.collection(ref, title, subtitle))
                        },
                        onAddToQueue = { song -> viewModel.addToQueue(song) },
                    )
                }
                composable(
                    Routes.COLLECTION,
                    arguments = listOf(
                        navArgument("providerId") { type = NavType.StringType },
                        navArgument("kind") { type = NavType.StringType },
                        navArgument("id") { type = NavType.StringType },
                        navArgument("title") { type = NavType.StringType; defaultValue = "" },
                        navArgument("subtitle") { type = NavType.StringType; nullable = true; defaultValue = null },
                    ),
                ) { entry ->
                    CollectionDetailScreen(
                        onBack = { popFrom(entry) },
                        onPlatformGone = { popFrom(entry) },
                        onAddToQueue = { song -> viewModel.addToQueue(song) },
                    )
                }
                composable(Routes.LIBRARY) { entry ->
                    // 菜单「曲库」：固定显示本地扫描的歌曲，不再按当前平台分发
                    LibraryScreen(
                        onBack = { popFrom(entry) },
                        onAddToQueue = { entity -> viewModel.addToQueue(entity) },
                    )
                }
                composable(Routes.PLAYLISTS) { entry ->
                    // 菜单「我的歌单」：按当前平台显示账号 / 喜欢的音乐 / 我的歌单（M9.1）
                    val p = currentPlatform
                    val platformName = p?.let { cp -> platforms.firstOrNull { it.id == cp.id }?.name ?: cp.id } ?: "我的歌单"
                    when {
                        p is Platform.Online && viewModel.supportsPersonalPlaylists(p.id) -> OnlineLibraryScreen(
                            onBack = { popFrom(entry) },
                            onLogin = { navController.navigate(Routes.login(p.id)) },
                            onOpenCollection = { ref, title, subtitle ->
                                navController.navigate(Routes.collection(ref, title, subtitle))
                            },
                            favorites = favorites,
                            onPlayFavorite = viewModel::playFavorites,
                            onAddToQueue = { song -> viewModel.addToQueue(song) },
                            onAddFavoriteToQueue = { fav -> viewModel.addFavoriteToQueue(fav) },
                        )
                        // 塞壬唱片等无账号/无歌单能力的平台 + 本地音乐：展示本机红心收藏
                        p != null -> FavoritesPlaylistsScreen(
                            platformName = platformName,
                            hint = if (p is Platform.Local) {
                                "本地音乐没有在线歌单；在播放页点红心的歌曲会保存在这里（本机收藏，所有平台通用）。"
                            } else {
                                "$platformName 是免登录官方曲库，没有账号与平台歌单；在播放页点红心即可收藏，收藏会保存在这里（本机收藏，所有平台通用）。"
                            },
                            favorites = favorites,
                            currentKey = playerState.currentKey,
                            isPlaying = playerState.isPlaying,
                            onBack = { popFrom(entry) },
                            onOpenDiscover = if (p is Platform.Online) {
                                { navController.navigate(Routes.DISCOVER) }
                            } else null,
                            onPlayFavorite = viewModel::playFavorites,
                            onAddFavoriteToQueue = { fav -> viewModel.addFavoriteToQueue(fav) },
                        )
                        else -> PlaceholderScreen(Routes.PLAYLISTS, "我的歌单")
                    }
                }
                composable(Routes.SOURCES) { entry ->
                    MusicSourcesScreen(
                        onBack = { popFrom(entry) },
                        onOpenPlugins = { navController.navigate(Routes.PLUGINS) },
                        onLogin = { providerId -> navController.navigate(Routes.login(providerId)) },
                    )
                }
                composable(Routes.PLUGINS) { entry ->
                    PluginMarketScreen(
                        onBack = { popFrom(entry) },
                        onLogin = { providerId -> navController.navigate(Routes.login(providerId)) },
                    )
                }
                composable(
                    Routes.LOGIN,
                    arguments = listOf(navArgument("providerId") { type = NavType.StringType }),
                ) { entry ->
                    ProviderLoginScreen(onBack = { popFrom(entry) })
                }
                }
            }
            }
            }
            }
            if (collectOpen) {
                CollectSheet(onDismiss = {
                    collectOpen = false
                    // 收藏到收藏夹后刷新平台喜欢状态（B 站任一收藏夹包含即视为已收藏 → 红心点亮）
                    viewModel.refreshPlatformLiked()
                })
            }
            // 开屏覆盖层：三段式 BA 开场，压扁退场露出下面的应用界面
            if (showSplash) {
                BaSplashScreen(
                    modifier = Modifier.fillMaxSize(),
                    onFinished = { showSplash = false },
                )
            }
        }
    }
}

/** M3 占位页：验证顶栏、主题、导航；M6+ 逐个替换为真实页面 */
@Composable
private fun PlaceholderScreen(route: String, title: String) {
    Box(modifier = Modifier.fillMaxSize()) {
        MuseTopBar(title = title)
        Text(
            text = "$title · $route",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}
