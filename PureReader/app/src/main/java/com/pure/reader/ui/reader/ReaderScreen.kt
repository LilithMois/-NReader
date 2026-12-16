package com.pure.reader.ui.reader

import android.app.Activity
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.text.TextPaint
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pure.reader.data.Book
import com.pure.reader.data.ReaderBlock
import com.pure.reader.data.ReaderSettings
import com.pure.reader.ui.ReaderColors
import com.pure.reader.ui.readerColors
import com.pure.reader.viewmodel.ReaderViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 正文左右留白 */
private val PAGE_PAD_H = 22.dp
/** 正文上下留白 */
private val PAGE_PAD_V = 16.dp
/** 正文顶部额外预留（给顶部居中的章节名） */
private val PAGE_PAD_TOP_EXTRA = 30.dp

/** 采样解码本地 epub 插图：大图按目标宽度缩小，避免扫描版图片一次占满内存 */
private fun decodeEpubImage(path: String, maxWidthPx: Int): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val sample = if (maxWidthPx > 0 && bounds.outWidth > maxWidthPx)
        (bounds.outWidth / maxWidthPx).coerceAtLeast(1)
    else 1
    return BitmapFactory.decodeFile(
        path,
        BitmapFactory.Options().apply { inSampleSize = sample }
    )
}

/**
 * 阅读器入口：只负责把 ViewModel 状态接到 UI、计算分页、协调滚动/翻页两种模式。
 * 业务逻辑（目录/正文加载、缓存、预取、进度）全部在 ReaderViewModel。
 */
@Composable
fun ReaderScreen(
    book: Book,
    settings: ReaderSettings,
    onSettingsChange: (ReaderSettings) -> Unit,
    vm: ReaderViewModel,
    onBack: () -> Unit
) {
    val rc = readerColors(settings.theme)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val catalog by vm.catalog.collectAsStateWithLifecycle()
    val paragraphs by vm.paragraphs.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val loadError by vm.loadError.collectAsStateWithLifecycle()
    val chapterIndex by vm.chapterIndex.collectAsStateWithLifecycle()
    val pendingJump by vm.pendingJump.collectAsStateWithLifecycle()
    val cachedChapters by vm.cachedChapters.collectAsStateWithLifecycle()
    // 瀑布流状态（仅 streamMode 下使用）
    val stream by vm.stream.collectAsStateWithLifecycle()
    val streamTarget by vm.streamTarget.collectAsStateWithLifecycle()
    val streamMode = settings.streamMode

    var menuVisible by remember { mutableStateOf(false) }
    var showChapterList by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var areaSize by remember { mutableStateOf(IntSize.Zero) }
    var showTip by remember { mutableStateOf(!settings.tipShown) }
    var lastPageCount by remember { mutableIntStateOf(0) }
    /**
     * 无缝跨章：只有跳页/恢复进度应用完成后才“上膛”，避免刚切到新章的瞬间
     * 因停在边界（滚动章首/章尾、翻页哨兵页）被误判成又一次跨章，来回抖动。
     */
    var boundaryArmed by remember { mutableStateOf(false) }
    /** 滚动模式：本次章节内滚到过的最大段落下标，用来区分“章首”与“刚进章”。 */
    var maxScrollIndex by remember { mutableIntStateOf(0) }
    /** 滚动模式：跨章落位时的段落下标。只有用户真的从落位处继续滚，才允许再次跨章，防止章末章首来回跳。 */
    var armedScrollIndex by remember { mutableIntStateOf(-1) }

    val currentBook by rememberUpdatedState(book)
    val currentScrollMode by rememberUpdatedState(settings.scrollMode)
    val currentStreamMode by rememberUpdatedState(streamMode)
    val currentSettings by rememberUpdatedState(settings)

    // 同步"显示 epub 内文图"开关到 ViewModel（切换时即时重发布，无需重新解析文件）
    LaunchedEffect(settings.showEpubImages) {
        vm.setShowEpubImages(settings.showEpubImages)
    }

    // 分页（后台线程计算）
    val pages: List<Paginator.Page> by produceState(
        emptyList(), paragraphs, settings.fontSizeSp, settings.lineSpacing, settings.paraSpacing, areaSize
    ) {
        val s = areaSize
        if (s == IntSize.Zero || paragraphs.isEmpty()) { value = emptyList(); return@produceState }
        val padHpx = with(density) { PAGE_PAD_H.toPx() }.toInt()
        val padVpx = with(density) { PAGE_PAD_V.toPx() }.toInt()
        val bottomExtra = with(density) { 24.dp.toPx() }.toInt()
        val topExtra = with(density) { PAGE_PAD_TOP_EXTRA.toPx() }.toInt()
        val fontSizePx = settings.fontSizeSp * density.density
        value = withContext(Dispatchers.Default) {
            Paginator.paginate(
                paragraphs, fontSizePx,
                s.width - padHpx * 2,
                s.height - padVpx * 2 - bottomExtra - topExtra,
                settings.lineSpacing,
                settings.paraSpacing
            )
        }
    }

    val currentPages by rememberUpdatedState(pages)
    // 翻页模式首尾各加一个“哨兵页”：滑到即自动续读上一章/下一章，不再需要点按钮。
    // 真实页的索引区间为 1..pages.size，0 与 pages.size+1 为哨兵。
    val pagerState = rememberPagerState(pageCount = { if (pages.isEmpty()) 0 else pages.size + 2 })
    val listState = rememberLazyListState()

    /** 跨章切换（无缝入口）：带合法性校验与“上膛”机制，防止边界处来回抖动 */
    fun switchChapter(target: Int, toLastPage: Boolean) {
        if (!boundaryArmed) return
        val count = catalog?.size ?: 0
        if (target < 0 || target >= count) return
        boundaryArmed = false
        armedScrollIndex = -1
        maxScrollIndex = 0
        vm.jumpChapter(target, toLastPage)
    }

    /** 菜单/目录主动跳章：瀑布流重建连续流，其余模式沿用单章跳转 */
    fun jumpToChapter(target: Int) {
        boundaryArmed = false
        maxScrollIndex = 0
        if (streamMode) vm.initStream(target, 0) else vm.jumpChapter(target)
    }

    // 应用跳页意图（换章/恢复进度/调字号保持位置）
    LaunchedEffect(pages, settings.scrollMode, streamMode) {
        if (streamMode || currentScrollMode) return@LaunchedEffect
        if (pages.isEmpty()) { lastPageCount = 0; return@LaunchedEffect }
        val prevReal = (pagerState.currentPage - 1).coerceAtLeast(0)
        val target = when {
            pendingJump == -1 -> pages.size
            pendingJump >= 0 -> pendingJump.coerceAtMost(pages.size - 1) + 1
            lastPageCount > 0 && prevReal < lastPageCount ->
                prevReal * pages.size / lastPageCount + 1
            else -> currentBook.pageInChapter.coerceAtMost(pages.size - 1) + 1
        }
        pagerState.scrollToPage(target.coerceIn(1, pages.size))
        vm.markJumpApplied()
        lastPageCount = pages.size
        // 等分页/滚动状态稳定，再允许边界检测，避免刚换章就被当成又一次滑动跨章
        delay(150)
        boundaryArmed = true
    }

    // 翻页模式自动保存进度（真实页 = 哨兵偏移后的 1..pages.size）
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.drop(1).collect { p ->
            if (!currentScrollMode && !currentStreamMode && p in 1..currentPages.size) vm.saveProgress(p - 1)
        }
    }

    // 滚动模式自动保存进度
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.drop(1).collect { p ->
            if (currentScrollMode && !currentStreamMode) vm.saveProgress(p)
        }
    }

    // 滚动模式：应用跳页意图/恢复进度
    LaunchedEffect(settings.scrollMode, paragraphs, streamMode) {
        if (streamMode || !settings.scrollMode || paragraphs.isEmpty()) return@LaunchedEffect
        val target = when {
            pendingJump == -1 -> paragraphs.lastIndex
            pendingJump >= 0 -> pendingJump
            else -> currentBook.pageInChapter
        }
        listState.scrollToItem(target.coerceIn(0, paragraphs.lastIndex))
        vm.markJumpApplied()
        maxScrollIndex = 0
        delay(150)
        armedScrollIndex = listState.firstVisibleItemIndex
        boundaryArmed = true
    }

    // 翻页模式：滑到首尾哨兵页自动跨章（左右滑动即续读，无需点按钮）
    LaunchedEffect(settings.scrollMode, chapterIndex, pages, streamMode) {
        if (streamMode || currentScrollMode || pages.isEmpty()) return@LaunchedEffect
        snapshotFlow { pagerState.currentPage to pagerState.isScrollInProgress }
            .collect { (page, scrolling) ->
                // 同滚动模式：把“是否仍在滚动”一起采样，滑到哨兵页后松手会重新发射一次，
                // 否则唯一一次到达哨兵的事件被丢弃，就一直卡在“下一章”提示页不动。
                if (!boundaryArmed || scrolling) return@collect
                when (page) {
                    0 -> switchChapter(chapterIndex - 1, toLastPage = true)
                    pages.size + 1 -> switchChapter(chapterIndex + 1, toLastPage = false)
                }
            }
    }

    // ============ 瀑布流（无限滚动）副作用 ============

    // 进入瀑布流模式：以当前书的章节/段落为锚点建立连续正文流。
    // key 含 streamMode，故从其他模式切到瀑布流时会重新建流；catalog 由 initStream 内部等待。
    LaunchedEffect(streamMode, book.id) {
        if (!streamMode) return@LaunchedEffect
        // 目录可能还没加载完，等它就绪（从 null 变为非空）再建流
        snapshotFlow { catalog }.first { it != null }
        vm.initStream(currentBook.chapterIndex, currentBook.pageInChapter)
    }

    // 恢复进度：流就绪后滚动到目标块，随后解除标记，避免重复定位打断用户
    LaunchedEffect(streamTarget) {
        if (!streamMode || streamTarget == Int.MIN_VALUE || stream.isEmpty()) return@LaunchedEffect
        listState.scrollToItem(streamTarget.coerceIn(0, stream.lastIndex))
        vm.markStreamTargetApplied()
    }

    // 向上 prepend 新章后，把滚动位置补偿回去，视觉上保持原地不动
    LaunchedEffect(streamMode) {
        if (!streamMode) return@LaunchedEffect
        vm.prependedCount.collect { added ->
            val first = listState.firstVisibleItemIndex
            val offset = listState.firstVisibleItemScrollOffset
            listState.scrollToItem(first + added, offset)
        }
    }

    // 瀑布流进度保存：以当前可见的第一个块为准
    LaunchedEffect(streamMode) {
        if (!streamMode) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }.drop(1).collect { idx ->
            if (idx >= 0) vm.saveStreamProgress(idx)
        }
    }

    // 瀑布流边界加载：接近底部追加下一章，接近顶部 prepend 上一章（留 4 块预加载距离）
    LaunchedEffect(streamMode, stream.size) {
        if (!streamMode || stream.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.firstOrNull()?.index ?: -1) to (info.visibleItemsInfo.lastOrNull()?.index ?: -1)
        }.collect { (first, last) ->
            if (last < 0) return@collect
            val total = stream.size
            // ViewModel 内部以流覆盖的章节区间判边界，越界调用会安全 no-op
            if (last >= total - 4) vm.appendNext()
            if (first >= 0 && first <= 3) vm.prependPrev()
        }
    }

    BackHandler {
        if (menuVisible) menuVisible = false
        else onBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            if (currentStreamMode) {
                // 瀑布流：退出时无条件刷新“最近阅读”，不依赖是否滚动过
                vm.markReadOnExit()
            } else {
                val page = if (currentScrollMode)
                    listState.firstVisibleItemIndex.coerceAtLeast(0)
                else (pagerState.currentPage - 1).coerceAtLeast(0)
                vm.saveProgress(page)
                // 点进去即使没翻页，退出也排到书架首位
                vm.markReadOnExit()
            }
        }
    }

    // 阅读亮度
    val activity = LocalContext.current as? Activity
    LaunchedEffect(settings.brightness) {
        val win = activity?.window ?: return@LaunchedEffect
        win.attributes = win.attributes.apply {
            screenBrightness = if (settings.brightness <= 0f)
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            else settings.brightness.coerceIn(0.05f, 1f)
        }
    }

    LaunchedEffect(Unit) {
        if (!showTip) return@LaunchedEffect
        delay(3500)
        showTip = false
        // 新手提示只弹一次：写回设置，之后进入阅读器不再打扰
        onSettingsChange(currentSettings.copy(tipShown = true))
    }

    // 重新载入等一次性提示
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        vm.notice.collect { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() }
    }

    fun scrollByScreen(dir: Int) {
        val visible = listState.layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) return
        val step = (visible.size - 1).coerceAtLeast(1)
        val target = (visible.first().index + dir * step).coerceAtLeast(0)
        scope.launch { listState.animateScrollToItem(target) }
    }

    Box(Modifier.fillMaxSize().background(rc.bg)) {
        Box(
            Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .onSizeChanged { areaSize = it }
        ) {
            if (streamMode) {
                StreamContent(
                    rc, settings, book, catalog, stream,
                    listState, onTap = { pos ->
                        when {
                            pos.y < areaSize.height / 3f -> scrollByScreen(-1)
                            pos.y > areaSize.height * 2 / 3f -> scrollByScreen(1)
                            else -> menuVisible = !menuVisible
                        }
                    }
                )
            } else if (settings.scrollMode) {
                ScrollContent(
                    rc, settings, book, catalog, paragraphs, chapterIndex,
                    listState, onTap = { pos ->
                        when {
                            pos.y < areaSize.height / 3f -> scrollByScreen(-1)
                            pos.y > areaSize.height * 2 / 3f -> scrollByScreen(1)
                            else -> menuVisible = !menuVisible
                        }
                    },
                    onPrevChapter = {
                        boundaryArmed = false
                        maxScrollIndex = 0
                        vm.jumpChapter(chapterIndex - 1, toLastPage = true)
                    },
                    onNextChapter = {
                        boundaryArmed = false
                        maxScrollIndex = 0
                        vm.jumpChapter(chapterIndex + 1, toLastPage = false)
                    }
                )
            } else if (pages.isNotEmpty()) {
                PagerContent(
                    rc, settings, pages, pagerState, currentPages,
                    onTap = { pos ->
                        val w = areaSize.width
                        val total = currentPages.size
                        val cur = pagerState.currentPage
                        when {
                            pos.x < w / 3f -> {
                                if (cur > 1)
                                    scope.launch { pagerState.animateScrollToPage(cur - 1) }
                                else switchChapter(chapterIndex - 1, toLastPage = true)
                            }
                            pos.x > w * 2 / 3f -> {
                                if (cur < total)
                                    scope.launch { pagerState.animateScrollToPage(cur + 1) }
                                else switchChapter(chapterIndex + 1, toLastPage = false)
                            }
                            else -> menuVisible = !menuVisible
                        }
                    }
                )
            }

            if (loading) {
                CircularProgressIndicator(Modifier.align(Alignment.Center), color = rc.accent)
            }
            loadError?.let { err ->
                ErrorState(rc, err, onRetry = { vm.retry() })
            }
            if (showTip && !menuVisible && (pages.isNotEmpty() || stream.isNotEmpty() || (settings.scrollMode && paragraphs.isNotEmpty()))) {
                TipBubble(rc, streamMode, settings.scrollMode, Modifier.align(Alignment.Center))
            }
            if (!menuVisible && !settings.scrollMode && !streamMode && pages.isNotEmpty()) {
                val realPage = (pagerState.currentPage - 1).coerceIn(0, pages.size - 1)
                BottomInfo(rc, book.title, "${realPage + 1} / ${pages.size}")
            }
            if (!menuVisible && !settings.scrollMode && !streamMode) {
                val chTitle = catalog?.getOrNull(chapterIndex)?.title ?: ""
                if (chTitle.isNotBlank()) TopChapterTitle(rc, chTitle, Modifier.align(Alignment.TopCenter))
            }

            ReaderMenu(
                rc = rc,
                visible = menuVisible,
                bookTitle = book.title,
                chapterTitle = catalog?.getOrNull(chapterIndex)?.title ?: "",
                chapterIndex = chapterIndex,
                chapterCount = catalog?.size ?: 0,
                pageCount = pages.size,
                currentPage = (pagerState.currentPage - 1).coerceAtLeast(0),
                scrollMode = settings.scrollMode,
                streamMode = streamMode,
                onDismiss = { menuVisible = false },
                onBack = onBack,
                onShowChapters = { showChapterList = true },
                onShowSettings = { showSettings = true },
                onJumpChapter = { jumpToChapter(it) }
            )
        }
    }

    if (showChapterList) {
        ChapterListSheet(
            rc, catalog ?: emptyList(), chapterIndex,
            cachedIndexes = cachedChapters,
            onDismiss = { showChapterList = false },
            onSelect = {
                showChapterList = false
                boundaryArmed = false
                maxScrollIndex = 0
                if (streamMode) vm.initStream(it, 0) else vm.jumpChapter(it)
            },
            onReload = { vm.reloadChapter(it) }
        )
    }
    if (showSettings) {
        ReaderSettingsSheet(
            rc, settings, onSettingsChange,
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun ScrollContent(
    rc: ReaderColors,
    settings: ReaderSettings,
    book: Book,
    catalog: List<com.pure.reader.data.Chapter>?,
    paragraphs: List<ReaderBlock>,
    chapterIndex: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onTap: (androidx.compose.ui.geometry.Offset) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit
) {
    val density = LocalDensity.current
    val paraGapDp = with(density) { (settings.fontSizeSp * settings.paraSpacing).sp.toDp() }
    Column(Modifier.fillMaxSize()) {
        // 顶部：左侧“上一章”按钮（非第一章时显示）+ 居中章节标题
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (chapterIndex > 0) {
                Box(
                    Modifier.clip(RoundedCornerShape(16.dp))
                        .border(1.dp, rc.text.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                        .clickable { onPrevChapter() }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("上一章", color = rc.text, fontSize = 12.sp)
                }
            } else {
                Box(Modifier.width(52.dp))
            }
            Text(
                catalog?.getOrNull(chapterIndex)?.title ?: "",
                color = rc.text.copy(alpha = 0.85f),
                fontSize = 13.sp,
                fontFamily = FontFamily.Serif,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)
            )
            Box(Modifier.width(52.dp))
        }
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .pointerInput(book.id, settings.scrollMode) { detectTapGestures(onTap = onTap) }
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 24.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(paraGapDp)
            ) {
                itemsIndexed(paragraphs) { _, block ->
                    when (block) {
                        is ReaderBlock.Text -> Text(
                            "\u3000\u3000" + block.text,
                            color = rc.text,
                            fontSize = settings.fontSizeSp.sp,
                            lineHeight = (settings.fontSizeSp * settings.lineSpacing).sp
                        )
                        is ReaderBlock.Image -> {
                            val bitmap = remember(block.path) {
                                try {
                                    decodeEpubImage(block.path, 1600)?.asImageBitmap()
                                } catch (e: Exception) {
                                    null
                                }
                            }
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap,
                                    contentDescription = "插图",
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                )
                            }
                        }
                    }
                }
                // 章末“下一章”按钮：滚动模式下点按钮切章（非自动续读）
                if ((catalog?.size ?: 0) > chapterIndex + 1) {
                    item {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier.clip(RoundedCornerShape(22.dp))
                                    .border(1.dp, rc.text.copy(alpha = 0.3f), RoundedCornerShape(22.dp))
                                    .clickable { onNextChapter() }
                                    .padding(horizontal = 30.dp, vertical = 10.dp)
                            ) {
                                Text("下一章", color = rc.text, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        }
        ScrollBottomBar(rc, book.title, listState)
    }
}

/**
 * 瀑布流内容：单个 LazyColumn 连续渲染多章正文，章节之间不切换页面。
 * 每章首块前插入章节标题；向下接近末尾时 ViewModel 追加下一章，向上接近顶部时 prepend 上一章。
 */
@Composable
private fun StreamContent(
    rc: ReaderColors,
    settings: ReaderSettings,
    book: Book,
    catalog: List<com.pure.reader.data.Chapter>?,
    stream: List<ReaderViewModel.StreamItem>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onTap: (androidx.compose.ui.geometry.Offset) -> Unit
) {
    val density = LocalDensity.current
    val paraGapDp = with(density) { (settings.fontSizeSp * settings.paraSpacing).sp.toDp() }
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .pointerInput(book.id, settings.streamMode) { detectTapGestures(onTap = onTap) }
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 24.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(paraGapDp)
            ) {
                itemsIndexed(stream, key = { i, item -> "${item.chapterIndex}-${item.blockInChapter}" }) { i, item ->
                    // 每章首块前插入章节标题，视觉上区分章节但内容连续不断开
                    if (item.blockInChapter == 0) {
                        Text(
                            catalog?.getOrNull(item.chapterIndex)?.title ?: "第 ${item.chapterIndex + 1} 章",
                            color = rc.text.copy(alpha = 0.8f),
                            fontSize = 15.sp,
                            fontFamily = FontFamily.Serif,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp)
                        )
                    }
                    when (val block = item.block) {
                        is ReaderBlock.Text -> Text(
                            "\u3000\u3000" + block.text,
                            color = rc.text,
                            fontSize = settings.fontSizeSp.sp,
                            lineHeight = (settings.fontSizeSp * settings.lineSpacing).sp
                        )
                        is ReaderBlock.Image -> {
                            val bitmap = remember(block.path) {
                                try {
                                    decodeEpubImage(block.path, 1600)?.asImageBitmap()
                                } catch (e: Exception) {
                                    null
                                }
                            }
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap,
                                    contentDescription = "插图",
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                )
                            }
                        }
                    }
                }
            }
        }
        ScrollBottomBar(rc, book.title, listState)
    }
}

@Composable
private fun ScrollBottomBar(
    rc: ReaderColors,
    title: String,
    listState: androidx.compose.foundation.lazy.LazyListState
) {
    Row(Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val info = listState.layoutInfo
        val visible = info.visibleItemsInfo
        val pct = if (visible.isEmpty() || info.totalItemsCount == 0) 0 else {
            val first = visible.first()
            val inItem = if (first.size > 0) (-first.offset).coerceIn(0, first.size) / first.size.toFloat() else 0f
            val pos = first.index + inItem
            val denom = (info.totalItemsCount - visible.size).coerceAtLeast(1)
            ((pos / denom) * 100).toInt().coerceIn(0, 100)
        }
        Text(title, color = rc.subText.copy(alpha = 0.7f), fontSize = 11.sp,
            fontFamily = FontFamily.Serif, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        Text("已读 $pct%", color = rc.subText.copy(alpha = 0.7f), fontSize = 11.sp,
            fontFamily = FontFamily.Serif, textAlign = TextAlign.End)
    }
}

@Composable
private fun PagerContent(
    rc: ReaderColors,
    settings: ReaderSettings,
    pages: List<Paginator.Page>,
    pagerState: androidx.compose.foundation.pager.PagerState,
    currentPages: List<Paginator.Page>,
    onTap: (androidx.compose.ui.geometry.Offset) -> Unit
) {
    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        beyondViewportPageCount = 1
    ) { idx ->
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = onTap) }) {
            when (idx) {
                // 首尾哨兵页保持空白过渡：滑到这里即自动续读上一章/下一章，不再显示“下一章”提示文字
                0, pages.size + 1 -> Box(Modifier.fillMaxSize().background(rc.bg))
                else -> {
                    val real = idx - 1
                    PageCanvas(
                        currentPages.getOrNull(real) ?: pages[real],
                        settings.fontSizeSp, settings.lineSpacing, rc.text
                    )
                }
            }
        }
    }
}

@Composable
private fun BoxScope.ErrorState(rc: ReaderColors, err: String, onRetry: () -> Unit) {
    Column(
        Modifier.align(Alignment.Center).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(err, color = rc.subText, fontSize = 14.sp)
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier.clip(RoundedCornerShape(22.dp))
                .background(rc.accent)
                .clickable { onRetry() }
                .padding(horizontal = 28.dp, vertical = 10.dp)
        ) {
            Text("重试", color = rc.bg, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
        }
    }
}

@Composable
private fun TipBubble(rc: ReaderColors, streamMode: Boolean, scrollMode: Boolean, modifier: Modifier) {
    val tip = when {
        streamMode -> "无限滚动阅读，上下滑动无限续读\n点屏幕中间呼出菜单"
        scrollMode -> "上下滚动阅读，滑到章末点“下一章”切章\n点屏幕中间呼出菜单"
        else -> "左右滑动翻页，滑到末页自动续读下一章\n点屏幕中间呼出菜单"
    }
    Text(
        tip,
        color = rc.subText,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        textAlign = TextAlign.Center,
        modifier = modifier
            .background(rc.barBg.copy(alpha = 0.94f), RoundedCornerShape(20.dp))
            .padding(horizontal = 20.dp, vertical = 12.dp)
    )
}

@Composable
private fun BoxScope.BottomInfo(rc: ReaderColors, title: String, pageInfo: String) {
    Row(
        Modifier.fillMaxWidth().align(Alignment.BottomCenter)
            .padding(horizontal = 22.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = rc.subText.copy(alpha = 0.7f), fontSize = 11.sp,
            fontFamily = FontFamily.Serif, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        Text(pageInfo, color = rc.subText.copy(alpha = 0.7f), fontSize = 11.sp,
            fontFamily = FontFamily.Serif, textAlign = TextAlign.End)
    }
}

@Composable
private fun TopChapterTitle(rc: ReaderColors, title: String, modifier: Modifier) {
    Text(
        title,
        color = rc.text.copy(alpha = 0.85f),
        fontSize = 13.sp,
        fontFamily = FontFamily.Serif,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth(0.86f).padding(top = 6.dp)
    )
}

/** 单页渲染（文字 + epub 插图） */
@Composable
private fun PageCanvas(
    page: Paginator.Page,
    fontSizeSp: Int,
    lineSpacing: Float,
    textColor: Color
) {
    val density = LocalDensity.current
    val paint = remember(fontSizeSp, textColor) {
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = fontSizeSp * density.density
            color = textColor.toArgb()
            isSubpixelText = true
            hinting = Paint.HINTING_ON
        }
    }
    // 本页图片一次性解码并缓存；范围为当前页，翻页后自动释放
    val bitmaps = remember(page) {
        val map = HashMap<String, ImageBitmap>()
        for (path in page.lines.mapNotNull { it.imagePath }.distinct()) {
            try {
                decodeEpubImage(path, 1600)?.let { map[path] = it.asImageBitmap() }
            } catch (e: Exception) { /* 损坏图片跳过 */ }
        }
        map
    }
    val lineHeight = paint.fontSpacing * lineSpacing
    val padHpx = with(density) { PAGE_PAD_H.toPx() }
    val padVpx = with(density) { PAGE_PAD_V.toPx() }
    val topExtraPx = with(density) { PAGE_PAD_TOP_EXTRA.toPx() }
    Canvas(Modifier.fillMaxSize()) {
        var y = padVpx + topExtraPx
        val baseline = paint.textSize * 0.85f
        val imageWidth = (size.width - padHpx * 2).toInt().coerceAtLeast(1)
        for (line in page.lines) {
            y += line.extraBeforePx
            if (line.imagePath != null) {
                bitmaps[line.imagePath]?.let { bitmap ->
                    drawImage(
                        image = bitmap,
                        dstOffset = IntOffset(padHpx.toInt(), y.toInt()),
                        dstSize = IntSize(imageWidth, line.imageHeightPx)
                    )
                }
                y += line.imageHeightPx + line.extraAfterPx
            } else {
                drawContext.canvas.nativeCanvas.drawText(line.text, padHpx, y + baseline, paint)
                y += lineHeight + line.extraAfterPx
            }
        }
    }
}
