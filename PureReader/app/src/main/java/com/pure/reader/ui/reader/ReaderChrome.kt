package com.pure.reader.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pure.reader.data.Chapter
import com.pure.reader.data.ReaderSettings
import com.pure.reader.ui.ReaderColors
import com.pure.reader.ui.readerColors
import com.pure.reader.ui.readerThemeNames

/** 阅读器菜单：遮罩 + 顶栏 + 底栏（带动画） */
@Composable
fun BoxScope.ReaderMenu(
    rc: ReaderColors,
    visible: Boolean,
    bookTitle: String,
    chapterTitle: String,
    chapterIndex: Int,
    chapterCount: Int,
    pageCount: Int,
    currentPage: Int,
    scrollMode: Boolean,
    streamMode: Boolean,
    onDismiss: () -> Unit,
    onBack: () -> Unit,
    onShowChapters: () -> Unit,
    onShowSettings: () -> Unit,
    onJumpChapter: (Int) -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(180)),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f))
                .clickable { onDismiss() }
        )
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(tween(220)) { -it } + fadeIn(tween(220)),
        exit = slideOutVertically(tween(220)) { -it } + fadeOut(tween(180)),
        modifier = Modifier.align(Alignment.TopCenter)
    ) {
        Column(Modifier.fillMaxWidth().background(rc.barBg)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = rc.text)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        chapterTitle,
                        color = rc.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Serif,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        bookTitle,
                        color = rc.subText,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onShowChapters) {
                    Text("目录", color = rc.text)
                }
                IconButton(onClick = onShowSettings) {
                    Icon(Icons.Default.Settings, "阅读设置", tint = rc.text)
                }
            }
            HorizontalDivider(color = rc.text.copy(alpha = 0.08f))
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(tween(220)) { it } + fadeIn(tween(220)),
        exit = slideOutVertically(tween(220)) { it } + fadeOut(tween(180)),
        modifier = Modifier.align(Alignment.BottomCenter)
    ) {
        Column(Modifier.fillMaxWidth().background(rc.barBg)) {
            HorizontalDivider(color = rc.text.copy(alpha = 0.08f))
            Column(Modifier.padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 14.dp)) {
                // 位置信息：章节位置 + 页码，比拖拽条更能说明"现在读到哪"
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (chapterCount > 0) "第 ${chapterIndex + 1} / $chapterCount 章" else "目录加载中",
                        color = rc.text,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        when {
                            streamMode -> "无限滚动"
                            scrollMode -> "上下滚动"
                            pageCount > 0 -> "第 ${currentPage + 1} / $pageCount 页"
                            else -> ""
                        },
                        color = rc.subText,
                        fontSize = 12.sp
                    )
                }
                if (chapterCount > 1) {
                    Spacer(Modifier.height(10.dp))
                    // 全书进度指示（纯展示，不可拖动：几千章时拖动没有可控性）
                    ChapterProgressLine(
                        rc,
                        chapterProgress(chapterIndex, pageCount, currentPage, chapterCount)
                    )
                }
                Spacer(Modifier.height(14.dp))
                // 换章与目录：用文字按钮，明确写出动作，不用 < > 图标
                Row(
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)
                ) {
                    MenuAction(
                        rc = rc,
                        label = "上一章",
                        enabled = chapterIndex > 0,
                        modifier = Modifier.weight(1f)
                    ) { onJumpChapter(chapterIndex - 1) }
                    MenuAction(
                        rc = rc,
                        label = "目录",
                        enabled = chapterCount > 0,
                        filled = true,
                        modifier = Modifier.weight(1f)
                    ) { onShowChapters() }
                    MenuAction(
                        rc = rc,
                        label = "下一章",
                        enabled = chapterCount > 0 && chapterIndex < chapterCount - 1,
                        modifier = Modifier.weight(1f)
                    ) { onJumpChapter(chapterIndex + 1) }
                }
            }
        }
    }
}

/** 全书阅读进度 0f~1f：章节位置 + 本章内已读页比例 */
private fun chapterProgress(
    chapterIndex: Int,
    pageCount: Int,
    currentPage: Int,
    chapterCount: Int
): Float {
    if (chapterCount <= 0) return 0f
    val intra = if (pageCount > 0) (currentPage + 1).toFloat() / pageCount else 0f
    return ((chapterIndex + intra) / chapterCount).coerceIn(0f, 1f)
}

/** 细进度线：只表示位置，没有滑块，避免被误当拖动条 */
@Composable
private fun ChapterProgressLine(rc: ReaderColors, progress: Float) {
    Box(
        Modifier.fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(rc.text.copy(alpha = 0.12f))
    ) {
        Box(
            Modifier.fillMaxWidth(progress.coerceIn(0f, 1f))
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(rc.accent)
        )
    }
}

/** 底栏动作按钮：文字标签 + 边框；filled 用于主操作（目录） */
@Composable
private fun MenuAction(
    rc: ReaderColors,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    onClick: () -> Unit
) {
    val bg = if (enabled && filled) rc.accent else Color.Transparent
    val borderColor = when {
        !enabled -> rc.text.copy(alpha = 0.12f)
        filled -> rc.accent
        else -> rc.text.copy(alpha = 0.28f)
    }
    val textColor = when {
        !enabled -> rc.subText.copy(alpha = 0.45f)
        filled -> rc.bg
        else -> rc.text
    }
    Box(
        modifier
            .height(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = textColor,
            fontSize = 14.sp,
            fontWeight = if (filled) FontWeight.Medium else FontWeight.Normal
        )
    }
}

/** 目录底部抽屉：章节列表 + 章节号直达 + 已缓存标记（可重新载入） */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ChapterListSheet(
    rc: ReaderColors,
    chapters: List<Chapter>,
    currentIndex: Int,
    cachedIndexes: Set<Int>,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    onReload: (Int) -> Unit
) {
    var jumpText by remember { mutableStateOf("") }
    var onlyCached by remember { mutableStateOf(false) }
    var pendingReload by remember { mutableStateOf<Int?>(null) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    fun jumpToInput() {
        val n = jumpText.trim().toIntOrNull() ?: return
        val last = chapters.lastIndex.coerceAtLeast(0)
        val idx = (n - 1).coerceIn(0, last)
        jumpText = ""
        keyboard?.hide()
        onSelect(idx)
    }

    /** 列表展示的章节下标；「只看已缓存」会过滤出读过的章节 */
    val shown: List<Int> = remember(chapters, cachedIndexes, onlyCached) {
        if (onlyCached) chapters.indices.filter { it in cachedIndexes } else chapters.indices.toList()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = rc.barBg,
        contentColor = rc.text
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "目录",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Serif,
                    color = rc.text
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "共 ${chapters.size} 章" +
                            if (chapters.isNotEmpty())
                                " · 当前第 ${(currentIndex + 1).coerceIn(1, chapters.size)} 章"
                            else "",
                    fontSize = 12.sp,
                    color = rc.subText
                )
            }
            // 缓存筛选 + 说明：读过的章节已存本机，断网/书源失效也能翻
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !onlyCached,
                    onClick = { onlyCached = false },
                    label = { Text("全部 ${chapters.size}", fontSize = 12.sp) }
                )
                if (cachedIndexes.isNotEmpty()) {
                    FilterChip(
                        selected = onlyCached,
                        onClick = { onlyCached = true },
                        label = { Text("已缓存 ${cachedIndexes.size}", fontSize = 12.sp) }
                    )
                }
            }
            // 章节号直达：几千章时靠滑动找章不现实
            if (chapters.size > 30) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("跳到第", fontSize = 13.sp, color = rc.subText)
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = jumpText,
                        onValueChange = { s -> jumpText = s.filter { it.isDigit() }.take(6) },
                        singleLine = true,
                        placeholder = {
                            Text("章节号", fontSize = 13.sp, color = rc.subText.copy(alpha = 0.65f))
                        },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = rc.text),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                            imeAction = androidx.compose.ui.text.input.ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { jumpToInput() }),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = rc.accent,
                            unfocusedBorderColor = rc.text.copy(alpha = 0.2f),
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            cursorColor = rc.accent
                        ),
                        modifier = Modifier.width(100.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("章", fontSize = 13.sp, color = rc.subText)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { jumpToInput() }, enabled = jumpText.isNotEmpty()) {
                        Text(
                            "跳转",
                            fontSize = 14.sp,
                            color = if (jumpText.isEmpty()) rc.subText.copy(alpha = 0.45f) else rc.accent
                        )
                    }
                }
            }
            if (cachedIndexes.isNotEmpty()) {
                Text(
                    "点章节右侧「已缓存」可重新载入最新内容",
                    fontSize = 11.sp,
                    color = rc.subText.copy(alpha = 0.75f),
                    modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 4.dp)
                )
            }
            val listState = rememberLazyListState()
            LaunchedEffect(chapters, onlyCached) {
                val pos = shown.indexOf(currentIndex)
                if (pos >= 0) listState.scrollToItem(pos)
            }
            if (shown.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().height(200.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "还没有已缓存的章节\n读过的章节会自动缓存到本机",
                        fontSize = 13.sp,
                        color = rc.subText,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().height(400.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)
                ) {
                    items(shown, key = { it }) { i ->
                        val ch = chapters[i]
                        val cur = i == currentIndex
                        val cached = i in cachedIndexes
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { onSelect(i) }
                                .background(if (cur) rc.accent.copy(alpha = 0.10f) else Color.Transparent)
                                .padding(horizontal = 24.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${i + 1}",
                                fontSize = 11.sp,
                                color = if (cur) rc.accent else rc.subText.copy(alpha = 0.7f),
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(44.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                ch.title,
                                fontSize = 14.sp,
                                fontWeight = if (cur) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (cur) rc.accent else rc.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (cached) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "已缓存",
                                    fontSize = 10.sp,
                                    color = rc.accent,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(rc.accent.copy(alpha = 0.12f))
                                        .clickable { pendingReload = i }
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                            if (cur) {
                                Spacer(Modifier.width(6.dp))
                                Text("当前", fontSize = 11.sp, color = rc.accent)
                            }
                        }
                    }
                }
            }
        }
    }

    // 重新载入确认：会覆盖本机缓存，先讲清楚风险
    pendingReload?.let { idx ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingReload = null },
            containerColor = rc.barBg,
            titleContentColor = rc.text,
            textContentColor = rc.subText,
            title = {
                Text(
                    "重新载入第 ${idx + 1} 章？",
                    fontSize = 16.sp,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    "将从当前书源重新抓取该章，覆盖本机缓存。\n如果书源已失效，抓取失败会保留现有缓存不动。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingReload = null
                    onReload(idx)
                }) {
                    Text("重新载入", color = rc.accent, fontSize = 14.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingReload = null }) {
                    Text("取消", color = rc.subText, fontSize = 14.sp)
                }
            }
        )
    }
}

/** 阅读设置底部抽屉 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ReaderSettingsSheet(
    rc: ReaderColors,
    settings: ReaderSettings,
    onSettingsChange: (ReaderSettings) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = rc.barBg,
        contentColor = rc.text
    ) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 36.dp)
        ) {
            // 排版实时预览
            Text("排版预览", fontSize = 13.sp, color = rc.subText)
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(rc.bg)
                    .border(1.dp, rc.text.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                val previewSize = settings.fontSizeSp.coerceAtMost(22).sp
                val previewLine = (settings.fontSizeSp * settings.lineSpacing).coerceAtMost(32f).sp
                val previewParaGap = with(density) { (settings.fontSizeSp * settings.paraSpacing).sp.toDp() }
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(
                    previewParaGap
                )) {
                    Text(
                        "\u3000\u3000秋风起，书页轻翻，字里行间皆是静好时光。",
                        color = rc.text,
                        fontSize = previewSize,
                        lineHeight = previewLine
                    )
                    Text(
                        "\u3000\u3000调整字号与间距，所见即所得。",
                        color = rc.text,
                        fontSize = previewSize,
                        lineHeight = previewLine
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = rc.text.copy(alpha = 0.08f))
            Spacer(Modifier.height(18.dp))

            // 阅读模式：三选一，互斥。无限滚动为连续正文流，覆盖普通上下滚动。
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("阅读模式", fontSize = 13.sp, color = rc.subText)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ModeChip(rc, "左右翻页", !settings.scrollMode && !settings.streamMode) {
                        onSettingsChange(settings.copy(scrollMode = false, streamMode = false))
                    }
                    Spacer(Modifier.width(10.dp))
                    ModeChip(rc, "上下滚动", settings.scrollMode && !settings.streamMode) {
                        onSettingsChange(settings.copy(scrollMode = true, streamMode = false))
                    }
                    Spacer(Modifier.width(10.dp))
                    ModeChip(rc, "无限滚动", settings.streamMode) {
                        onSettingsChange(settings.copy(scrollMode = false, streamMode = true))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "无限滚动：上下无限续读，不打断章节；左右翻页：滑到章末自动续读；上下滚动：单章滚动，点按钮换章",
                    fontSize = 10.sp,
                    color = rc.subText.copy(alpha = 0.7f),
                    lineHeight = 14.sp
                )
            }
            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = rc.text.copy(alpha = 0.08f))
            Spacer(Modifier.height(18.dp))

            // 阅读主题
            Text("阅读主题", fontSize = 13.sp, color = rc.subText)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
                (0..4).forEach { t ->
                    val sel = settings.theme == t
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(42.dp)
                                .clip(CircleShape)
                                .background(readerColors(t).bg)
                                .border(
                                    width = if (sel) 2.dp else 1.dp,
                                    color = if (sel) rc.accent else rc.text.copy(alpha = 0.18f),
                                    shape = CircleShape
                                )
                                .clickable { onSettingsChange(settings.copy(theme = t)) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("文", fontSize = 13.sp, color = readerColors(t).text)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            readerThemeNames[t],
                            fontSize = 11.sp,
                            color = if (sel) rc.accent else rc.subText
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = rc.text.copy(alpha = 0.08f))
            Spacer(Modifier.height(18.dp))

            // 字号 / 行距 / 段距：可手动输入 + 加减号，精准调节
            NumberFieldWithStepper(
                rc, "字号", settings.fontSizeSp.toFloat(), 13f..30f, 1f, 0
            ) { onSettingsChange(settings.copy(fontSizeSp = it.toInt())) }
            Spacer(Modifier.height(6.dp))
            NumberFieldWithStepper(
                rc, "行距", settings.lineSpacing, 1.0f..2.0f, 0.05f, 2
            ) { onSettingsChange(settings.copy(lineSpacing = it)) }
            Spacer(Modifier.height(6.dp))
            NumberFieldWithStepper(
                rc, "段距", settings.paraSpacing, 0.1f..1.2f, 0.05f, 2
            ) { onSettingsChange(settings.copy(paraSpacing = it)) }
            Spacer(Modifier.height(6.dp))

            // 亮度
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("亮度", fontSize = 13.sp, color = rc.subText, modifier = Modifier.weight(1f))
                Slider(
                    value = if (settings.brightness <= 0f) 0.5f
                    else settings.brightness.coerceIn(0.05f, 1f),
                    onValueChange = { onSettingsChange(settings.copy(brightness = it)) },
                    colors = SliderDefaults.colors(
                        thumbColor = rc.accent,
                        activeTrackColor = rc.accent,
                        inactiveTrackColor = rc.text.copy(alpha = 0.15f)
                    ),
                    modifier = Modifier.weight(2f)
                )
                FilterChip(
                    selected = settings.brightness <= 0f,
                    onClick = { onSettingsChange(settings.copy(brightness = -1f)) },
                    label = { Text("系统") },
                    modifier = Modifier.width(72.dp)
                )
            }
            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = rc.text.copy(alpha = 0.08f))
            Spacer(Modifier.height(18.dp))

            // 显示 epub 内文图（默认关闭，过滤营销/二维码广告）
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("显示 epub 内文图", fontSize = 14.sp, color = rc.text)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "关闭可过滤正文中的广告/二维码；仅对本地 epub 生效",
                        fontSize = 11.sp,
                        color = rc.subText
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = settings.showEpubImages,
                    onCheckedChange = { onSettingsChange(settings.copy(showEpubImages = it)) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = rc.accent,
                        checkedTrackColor = rc.accent.copy(alpha = 0.5f),
                        uncheckedThumbColor = rc.subText,
                        uncheckedTrackColor = rc.text.copy(alpha = 0.12f)
                    )
                )
            }
        }
    }
}

/**
 * 数值调节行：左侧标签 + 中间可手动输入框 + 两侧加减按钮。
 * 输入框支持直接键入精确数值（失焦或回车提交，越界自动钳制），加减按钮按 step 步进。
 *
 * @param decimals 显示小数位数，字号传 0，行距/段距传 2
 */
@Composable
private fun NumberFieldWithStepper(
    rc: ReaderColors,
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    decimals: Int,
    onValueChange: (Float) -> Unit
) {
    val focusManager = LocalFocusManager.current
    fun fmt(v: Float) = if (decimals == 0) "${v.toInt()}" else String.format("%.${decimals}f", v)
    // 输入框内的临时文本，允许输入过程中的中间态（如 "1."），提交时才写回设置
    var text by remember(value) { mutableStateOf(fmt(value)) }

    fun commit() {
        val parsed = text.toFloatOrNull()
        val next = if (parsed == null) value else parsed.coerceIn(range)
        val rounded = if (decimals == 0) next.toInt().toFloat()
        else (next * pow10(decimals)).toInt() / pow10(decimals)
        onValueChange(rounded)
        text = fmt(rounded)
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = rc.subText, modifier = Modifier.weight(1f))
        StepperButton(rc, "−") {
            val next = (value - step).coerceIn(range)
            onValueChange(next)
            text = fmt(next)
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = TextStyle(
                fontSize = 14.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Medium,
                color = rc.text,
                textAlign = TextAlign.Center
            ),
            keyboardOptions = KeyboardOptions(
                keyboardType = if (decimals == 0) KeyboardType.Number else KeyboardType.Decimal
            ),
            keyboardActions = KeyboardActions(onDone = {
                commit()
                focusManager.clearFocus()
            }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = rc.text,
                unfocusedTextColor = rc.text,
                focusedBorderColor = rc.accent,
                unfocusedBorderColor = rc.text.copy(alpha = 0.25f),
                cursorColor = rc.accent
            ),
            // OutlinedTextField 内部左右各约 16dp 留白，宽度需足够大才能完整显示“1.40”
            modifier = Modifier
                .width(88.dp)
                .height(48.dp)
                .onFocusChanged { focusState ->
                    if (!focusState.isFocused) {
                        // 失焦时提交并强制规整显示为当前值，避免残留“1.”这类输入中间态
                        commit()
                        text = fmt(value)
                    }
                }
        )
        StepperButton(rc, "+") {
            val next = (value + step).coerceIn(range)
            onValueChange(next)
            text = fmt(next)
        }
    }
}

/** 10 的 n 次方，用于按小数位取整 */
private fun pow10(n: Int): Float {
    var r = 1f
    repeat(n) { r *= 10f }
    return r
}

/** 圆形步进小按钮（− / +） */
@Composable
private fun StepperButton(rc: ReaderColors, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp)
            .clip(CircleShape)
            .border(1.dp, rc.text.copy(alpha = 0.22f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 18.sp, color = rc.text, fontWeight = FontWeight.Medium)
    }
}

/** 阅读模式切换胶囊（翻页 / 滚动） */
@Composable
private fun ModeChip(rc: ReaderColors, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(18.dp))
            .background(if (selected) rc.accent else Color.Transparent)
            .border(
                1.dp,
                if (selected) rc.accent else rc.text.copy(alpha = 0.25f),
                RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            label,
            fontSize = 13.sp,
            color = if (selected) rc.bg else rc.text,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
        )
    }
}
