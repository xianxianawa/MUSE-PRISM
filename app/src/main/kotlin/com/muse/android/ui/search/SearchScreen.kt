package com.muse.android.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.muse.android.platform.Platform
import com.muse.android.platform.PlatformEntry
import com.muse.core.design.BaColors
import com.muse.core.design.MuseSizes
import com.muse.core.design.MuseSpacing
import com.muse.core.design.component.BaButton
import com.muse.core.design.component.BaButtonStyle
import com.muse.core.design.component.BaChip
import com.muse.core.design.component.BaDialog
import com.muse.core.design.component.BaEmptyState
import com.muse.core.design.component.BaIconButton
import com.muse.core.design.component.BaLoading
import com.muse.core.design.component.BaNotice
import com.muse.core.design.component.BaNoticeTone
import com.muse.core.design.component.BaSnackbarHost
import com.muse.core.design.component.BaTag
import com.muse.core.design.component.BaTagStyle
import com.muse.core.design.component.BaTextField
import com.muse.core.design.component.MuseTopBar
import com.muse.core.design.component.SongRow
import com.muse.core.model.Song
import com.muse.core.model.key

/** 最近搜索最多保留几条（仅本地展示，不落盘；VM 不提供历史词） */
private const val MAX_RECENT_SEARCHES = 8

/**
 * 搜索页（蔚蓝档案风格）：只搜当前平台（ADR-019，对齐 Rhine 单平台模型）。
 *
 * 布局：固定顶栏（标题 + 当前平台 + 切换平台）→ 固定搜索栏（BaTextField + 搜索 BaButton）→
 * 可滚动内容：最近搜索 chips / 空态提示 / 结果计数行（loading 时可取消）+ 结果 SongRow + 错误 BaNotice。
 * 背景由根容器 MuseApp 统一绘制，本页不铺底色。
 */
@Composable
fun SearchScreen(
    viewModel: SearchViewModel = hiltViewModel(),
    onOpenSettings: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    onAddToQueue: ((Song) -> Unit)? = null,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val platform by viewModel.platform.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var toastTone by remember { mutableStateOf(BaNoticeTone.Error) }

    // 最近搜索：VM 没有历史词接口，这里只做本地 UI 状态（提交 / 点选时记录，可清空；配置变化与返回栈内保留）
    var history by rememberSaveable(
        stateSaver = listSaver<List<String>, String>(save = { it }, restore = { it }),
    ) { mutableStateOf(emptyList<String>()) }

    val platformName = when (val p = platform) {
        null -> "正在连接音源…"
        Platform.Local -> Platform.Local.NAME
        is Platform.Online -> p.name
    }
    val placeholderName = platformName.takeIf { it.length <= 12 } ?: "当前平台"
    val localPlatform = platform is Platform.Local
    val sourceName = (platform as? Platform.Online)?.name

    // 播放错误 / 替代音源提示用 Snackbar 浮层。状态在共享的 OnlinePlaybackController 里。
    LaunchedEffect(playback.error, playback.notice) {
        playback.error?.let {
            toastTone = BaNoticeTone.Error
            snackbar.showSnackbar(it)
            viewModel.clearPlayError()
        }
        playback.notice?.let {
            toastTone = BaNoticeTone.Info
            snackbar.showSnackbar(it)
            viewModel.clearPlayNotice()
        }
    }

    // 结果一到就收键盘：不依赖 IME 的 onSearch 回调（物理回车 / 部分输入法不触发它）。
    LaunchedEffect(ui.results) {
        if (ui.results.isNotEmpty()) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }

    // 失败提示只归属「发起失败请求时的关键词」。SearchViewModel 的 catch (Exception) 会把取消
    // （CancellationException）也写成 failure；取消 / 清空 / 改词后若不筛掉，残留错误会闪现在新关键词上。
    // 这里记录每次 loading 变 true 时的关键词（VM 在 search() 起始处同步置 loading=true），仅做展示过滤，不改 VM。
    var inflightQuery by remember { mutableStateOf<String?>(null) }
    var wasLoading by remember { mutableStateOf(false) }
    LaunchedEffect(ui.loading) {
        if (ui.loading && !wasLoading) inflightQuery = ui.query
        wasLoading = ui.loading
    }
    // inflightQuery == null（例如旋转后重建、进入页面时已是失败态）时保守展示原错误
    val failure = ui.failure?.takeIf { inflightQuery == null || inflightQuery == ui.query }

    fun hideKeyboard() {
        focusManager.clearFocus()
        keyboard?.hide()
    }

    /** 记录最近搜索：去重后置顶，最多 [MAX_RECENT_SEARCHES] 条；返回 trim 后的关键词 */
    fun recordKeyword(raw: String): String {
        val keyword = raw.trim()
        if (keyword.isNotEmpty()) {
            history = (listOf(keyword) + history.filterNot { it == keyword }).take(MAX_RECENT_SEARCHES)
        }
        return keyword
    }

    /** 提交搜索：记录关键词 + 立即搜索 + 收键盘（与 IME 回车、搜索按钮共用） */
    fun submitSearch() {
        recordKeyword(ui.query)
        viewModel.searchNow()
        hideKeyboard()
    }

    /** 点历史词：回填关键词并立即搜索 */
    fun searchKeyword(keyword: String) {
        val keywordTrimmed = recordKeyword(keyword)
        if (keywordTrimmed.isEmpty()) return
        if (ui.query != keywordTrimmed) viewModel.onQueryChange(keywordTrimmed)
        viewModel.searchNow()
        hideKeyboard()
    }

    /**
     * 取消搜索：清空关键词会 cancel 在途 searchJob（SearchViewModel.onQueryChange 内部先 searchJob?.cancel()），
     * 再收键盘回到初始态；不修改 ViewModel 业务逻辑。
     */
    fun cancelSearch() {
        viewModel.onQueryChange("")
        hideKeyboard()
    }

    // 右下角「回到顶部」：列表滚过一屏后才出现（前几条没必要回顶）
    val listState = rememberLazyListState()
    val showBackToTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 600 }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            MuseTopBar(
                title = "搜索",
                subtitle = platformName,
                onBack = onBack,
            )

            SearchBar(
                query = ui.query,
                onQueryChange = viewModel::onQueryChange,
                placeholderName = placeholderName,
                enabled = !localPlatform,
                loading = ui.loading,
                canSearch = !localPlatform && ui.query.isNotBlank(),
                onSearch = { submitSearch() },
                onClear = { viewModel.onQueryChange("") },
                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
            )

            when {
                // 本地平台不支持在线搜索：保留原文案，补一个去设置切平台的入口
                localPlatform -> Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    BaEmptyState(
                        title = "本地音乐",
                        message = "本地音乐请在「曲库」里浏览；在线搜索请到 ⚙「音乐来源」切换平台",
                        icon = Icons.Rounded.LibraryMusic,
                        action = {
                            BaButton(
                                text = "去音乐来源切换",
                                onClick = onOpenSettings,
                                style = BaButtonStyle.White,
                                icon = Icons.Rounded.Tune,
                            )
                        },
                    )
                }

                // 还没输入关键词：最近搜索 chips + 输入提示
                ui.query.isBlank() -> {
                    if (history.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            SearchHint(platformName = platformName)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(bottom = MuseSpacing.xl),
                        ) {
                            item(key = "recent") {
                                RecentSearches(
                                    history = history,
                                    onPick = { searchKeyword(it) },
                                    onClear = { history = emptyList() },
                                )
                            }
                            item(key = "hint") {
                                SearchHint(
                                    platformName = platformName,
                                    showIcon = false,
                                    modifier = Modifier.padding(top = MuseSpacing.sm),
                                )
                            }
                        }
                    }
                }

                // 输了词还没提交：提示按回车 / 点搜索，不显示结果
                ui.submittedQuery != ui.query && !ui.loading -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        SearchHint(platformName = platformName, showIcon = false)
                    }
                }

                else -> {
                    // 结果计数：保留原逻辑（加载中 / 没有结果 / N 首 · 还有更多）。
                    // 固定在结果列表上方，loading 时的「取消」始终可见（和原实现一样，计数行不随列表滚动）。
                    val summary = when {
                        ui.loading -> "搜索中…"
                        ui.results.isEmpty() && failure == null -> "没有结果"
                        else -> "${ui.results.size} 首${if (ui.more) " · 下滑加载更多" else ""}"
                    }
                    val noResult = !ui.loading && failure == null && ui.results.isEmpty()

                    if (!noResult) {
                        ResultSummary(
                            text = summary,
                            loading = ui.loading,
                            platformName = sourceName,
                            onCancel = { cancelSearch() },
                        )
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = MuseSpacing.xl),
                    ) {
                        failure?.let { message ->
                            item(key = "failure") {
                                SearchFailure(message = message, onRetry = { viewModel.searchNow() })
                            }
                        }
                        if (ui.loading && ui.results.isEmpty() && failure == null) {
                            item(key = "loading") { BaLoading(text = "正在搜索 $platformName…") }
                        }
                        if (noResult) {
                            item(key = "empty") {
                                Box(Modifier.fillParentMaxHeight(), contentAlignment = Alignment.Center) {
                                    BaEmptyState(
                                        title = "没有结果",
                                        message = "没有找到与「${ui.query.trim()}」匹配的歌曲，换个关键词或切换平台试试",
                                        icon = Icons.Rounded.MusicNote,
                                    )
                                }
                            }
                        }
                        itemsIndexed(ui.results, key = { _, song -> song.ref.key }) { index, song ->
                            val resolving = playback.resolving == song.ref.key
                            val rowTrailing: (@Composable () -> Unit)? = if (resolving) {
                                {
                                    CircularProgressIndicator(
                                        color = BaColors.CyanDeep,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(MuseSizes.iconSmall),
                                    )
                                }
                            } else {
                                null
                            }
                            SongRow(
                                title = song.title,
                                subtitle = listOfNotNull(
                                    song.artist.takeIf { it.isNotBlank() },
                                    song.album?.takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                onClick = { if (!resolving) viewModel.play(song) },
                                coverUrl = song.coverUrl,
                                badge = sourceName,
                                index = index + 1,
                                durationText = formatDuration(song.durationMs),
                                trailing = rowTrailing,
                                onAddToQueue = onAddToQueue?.let { add -> { add(song) } },
                            )
                        }
                        // 分页：滚到底部自动加载下一页（这个 item 进入视口即触发），也可手动点
                        if (ui.results.isNotEmpty() && (ui.more || ui.loadingMore)) {
                            item(key = "load-more") {
                                LaunchedEffect(ui.results.size) { viewModel.loadMore() }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = MuseSpacing.sm),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (ui.loadingMore) {
                                        CircularProgressIndicator(
                                            color = BaColors.CyanDeep,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(MuseSizes.iconSmall),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showBackToTop) {
            BaIconButton(
                onClick = { scope.launch { listState.animateScrollToItem(0) } },
                icon = Icons.Rounded.KeyboardArrowUp,
                contentDescription = "回到顶部",
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = MuseSpacing.md, bottom = MuseSpacing.md),
                style = BaButtonStyle.Primary,
            )
        }
        BaSnackbarHost(
            hostState = snackbar,
            tone = toastTone,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/** 搜索栏：BA 输入框（前置搜索图标 + 非空时清除 X）+ 青蓝「搜索」提交按钮；IME 回车同样提交 */
@Composable
private fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholderName: String,
    enabled: Boolean,
    loading: Boolean,
    canSearch: Boolean,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    keyboardActions: KeyboardActions,
) {
    val clearIcon: (@Composable () -> Unit)? = if (query.isNotEmpty()) {
        {
            BaIconButton(
                onClick = onClear,
                icon = Icons.Rounded.Close,
                contentDescription = "清除",
                style = BaButtonStyle.Ghost,
            )
        }
    } else {
        null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal)
            .padding(top = MuseSpacing.sm, bottom = MuseSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
    ) {
        BaTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            placeholder = "搜索 $placeholderName",
            leadingIcon = Icons.Rounded.Search,
            trailingIcon = clearIcon,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = keyboardActions,
        )
        BaButton(
            text = "搜索",
            onClick = onSearch,
            style = BaButtonStyle.Primary,
            enabled = canSearch,
            loading = loading,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
        )
    }
}

/** 最近搜索：青边小标题 + 清空 Ghost 按钮 + 流式换行的 BaChip（点选即搜） */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentSearches(
    history: List<String>,
    onPick: (String) -> Unit,
    onClear: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = MuseSpacing.xs),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MuseSpacing.pageHorizontal),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(BaColors.Cyan),
            )
            Spacer(Modifier.width(MuseSpacing.sm))
            Text(
                text = "最近搜索",
                style = MaterialTheme.typography.titleSmall,
                color = BaColors.Navy,
                modifier = Modifier.weight(1f),
            )
            BaButton(
                text = "清空",
                onClick = onClear,
                style = BaButtonStyle.Ghost,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MuseSpacing.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(MuseSpacing.sm),
        ) {
            history.forEach { keyword ->
                BaChip(
                    text = if (keyword.length > 16) "${keyword.take(16)}…" else keyword,
                    selected = false,
                    onClick = { onPick(keyword) },
                )
            }
        }
    }
}

/** 未输入关键词时的提示（保留原文案「输入关键词搜索 …」） */
@Composable
private fun SearchHint(
    platformName: String,
    modifier: Modifier = Modifier,
    showIcon: Boolean = true,
) {
    BaEmptyState(
        title = "输入关键词搜索 $platformName",
        message = "输入歌名或歌手，按回车或点「搜索」",
        icon = if (showIcon) Icons.Rounded.Search else null,
        modifier = modifier,
    )
}

/** 结果计数行：青边竖条 + 计数 / 搜索中 + loading 时的取消按钮 + 平台来源 tag */
@Composable
private fun ResultSummary(
    text: String,
    loading: Boolean,
    platformName: String?,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MuseSpacing.pageHorizontal, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(14.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(BaColors.Cyan),
        )
        Spacer(Modifier.width(MuseSpacing.sm))
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = BaColors.Navy,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (loading) {
            CircularProgressIndicator(
                color = BaColors.CyanDeep,
                strokeWidth = 2.dp,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(MuseSpacing.xs))
            BaButton(
                text = "取消",
                onClick = onCancel,
                style = BaButtonStyle.Ghost,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            )
        } else if (platformName != null) {
            Spacer(Modifier.width(MuseSpacing.sm))
            BaTag(text = platformName, style = BaTagStyle.Pale)
        }
    }
}

/** 搜索失败：BaNotice(Error) + 内嵌「重试」（复用 searchNow()，不新增业务逻辑） */
@Composable
private fun SearchFailure(message: String, onRetry: () -> Unit) {
    BaNotice(
        text = message,
        tone = BaNoticeTone.Error,
        modifier = Modifier.padding(horizontal = MuseSpacing.pageHorizontal, vertical = MuseSpacing.xs),
        action = {
            BaButton(
                text = "重试",
                onClick = onRetry,
                style = BaButtonStyle.White,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            )
        },
    )
}

private fun formatDuration(ms: Long?): String {
    if (ms == null || ms <= 0) return "--:--"
    val s = ms / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}
