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

    var menuVisible by remember { mutableStateOf(false) }
    var showChapterList by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var areaSize by remember { mutableStateOf(IntSize.Zero) }
    var showTip by remember { mutableStateOf(true) }
    var lastPageCount by remember { mutableIntStateOf(0) }

    val currentBook by rememberUpdatedState(book)
    val currentScrollMode by rememberUpdatedState(settings.scrollMode)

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
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val listState = rememberLazyListState()

    // 应用跳页意图（换章/恢复进度/调字号保持位置）
    LaunchedEffect(pages) {
        if (currentScrollMode) return@LaunchedEffect
        if (pages.isEmpty()) { lastPageCount = 0; return@LaunchedEffect }
        val target = when {
            pendingJump == -1 -> pages.size - 1
            pendingJump >= 0 -> pendingJump.coerceAtMost(pages.size - 1)
            lastPageCount > 0 && pagerState.currentPage < lastPageCount ->
                pagerState.currentPage * pages.size / lastPageCount
            else -> 0
        }
        pagerState.scrollToPage(target)
        vm.markJumpApplied()
        lastPageCount = pages.size
    }

    // 翻页模式自动保存进度
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.drop(1).collect { p ->
            if (!currentScrollMode) vm.saveProgress(p)
        }
    }

    // 滚动模式自动保存进度
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.drop(1).collect { p ->
            if (currentScrollMode) vm.saveProgress(p)
        }
    }

    // 滚动模式：应用跳页意图/恢复进度
    LaunchedEffect(settings.scrollMode, paragraphs) {
        if (!settings.scrollMode || paragraphs.isEmpty()) return@LaunchedEffect
        val target = when {
            pendingJump == -1 -> paragraphs.lastIndex
            pendingJump >= 0 -> pendingJump
            else -> currentBook.pageInChapter
        }
        listState.scrollToItem(target.coerceIn(0, paragraphs.lastIndex))
        vm.markJumpApplied()
    }

    BackHandler {
        if (menuVisible) menuVisible = false
        else onBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            val page = if (currentScrollMode)
                listState.firstVisibleItemIndex.coerceAtLeast(0)
            else pagerState.currentPage.coerceAtLeast(0)
            vm.saveProgress(page)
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

    LaunchedEffect(Unit) { delay(3500); showTip = false }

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
            if (settings.scrollMode) {
                ScrollContent(
                    rc, settings, book, catalog, paragraphs, chapterIndex,
                    listState, onTap = { pos ->
                        when {
                            pos.y < areaSize.height / 3f -> scrollByScreen(-1)
                            pos.y > areaSize.height * 2 / 3f -> scrollByScreen(1)
                            else -> menuVisible = !menuVisible
                        }
                    },
                    onNextChapter = { vm.jumpChapter(chapterIndex + 1) }
                )
            } else if (pages.isNotEmpty()) {
                PagerContent(
                    rc, settings, pages, pagerState, currentPages,
                    onTap = { pos ->
                        val w = areaSize.width
                        val total = currentPages.size
                        when {
                            pos.x < w / 3f -> {
                                if (pagerState.currentPage > 0)
                                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                                else vm.jumpChapter(chapterIndex - 1, toLastPage = true)
                            }
                            pos.x > w * 2 / 3f -> {
                                if (pagerState.currentPage < total - 1)
                                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                                else vm.jumpChapter(chapterIndex + 1)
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
            if (showTip && !menuVisible && (pages.isNotEmpty() || (settings.scrollMode && paragraphs.isNotEmpty()))) {
                TipBubble(rc, Modifier.align(Alignment.Center))
            }
            if (!menuVisible && !settings.scrollMode && pages.isNotEmpty()) {
                BottomInfo(rc, book.title, "${pagerState.currentPage + 1} / ${pages.size}")
            }
            if (!menuVisible && !settings.scrollMode) {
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
                currentPage = pagerState.currentPage,
                scrollMode = settings.scrollMode,
                onDismiss = { menuVisible = false },
                onBack = onBack,
                onShowChapters = { showChapterList = true },
                onShowSettings = { showSettings = true },
                onJumpChapter = { vm.jumpChapter(it) }
            )
        }
    }

    if (showChapterList) {
        ChapterListSheet(
            rc, catalog ?: emptyList(), chapterIndex,
            cachedIndexes = cachedChapters,
            onDismiss = { showChapterList = false },
            onSelect = { showChapterList = false; vm.jumpChapter(it) },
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
    onNextChapter: () -> Unit
) {
    val density = LocalDensity.current
    val paraGapDp = with(density) { (settings.fontSizeSp * settings.paraSpacing).sp.toDp() }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                catalog?.getOrNull(chapterIndex)?.title ?: "",
                color = rc.text.copy(alpha = 0.85f),
                fontSize = 13.sp,
                fontFamily = FontFamily.Serif,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(0.86f).padding(horizontal = 8.dp, vertical = 6.dp)
            )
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
            PageCanvas(currentPages.getOrNull(idx) ?: pages[idx], settings.fontSizeSp, settings.lineSpacing, rc.text)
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
private fun TipBubble(rc: ReaderColors, modifier: Modifier) {
    Text(
        "左右区域点击或左右滑动翻页\n点屏幕中间呼出菜单",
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
