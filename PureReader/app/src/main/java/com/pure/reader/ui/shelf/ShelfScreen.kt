package com.pure.reader.ui.shelf

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pure.reader.data.Book
import com.pure.reader.data.BookSource
import com.pure.reader.data.progressFraction
import com.pure.reader.ui.components.EmptyState
import com.pure.reader.viewmodel.SourceViewModel
import java.io.File

/** 书架排序方式 */
private enum class SortMode(val label: String) {
    LAST_READ("最近阅读"), RECENT("最近添加"), TITLE("书名"), PROGRESS("阅读进度")
}

/** 封面底色池：低饱和、有质感的莫兰迪色系 */
private val coverColors = listOf(
    Color(0xFF6E7F9E), Color(0xFF7D9C88), Color(0xFFC29B6C),
    Color(0xFFB08074), Color(0xFF8B7BA5), Color(0xFF6E93A8)
)

/** 颜色加深 */
private fun Color.darken(k: Float = 0.78f): Color =
    Color(red * k, green * k, blue * k, alpha)

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ShelfScreen(
    books: List<Book>,
    importVM: SourceViewModel,
    coverRevision: Int = 0,
    onOpenBook: (Book) -> Unit,
    onDeleteBook: (Book) -> Unit,
    onAddSources: (List<BookSource>) -> Unit,
    onAddBookWithCatalog: (Book, List<com.pure.reader.data.Chapter>) -> Unit,
    onGoSources: () -> Unit,
    onGoSearch: () -> Unit,
    onImportLocal: () -> Unit
) {
    val context = LocalContext.current
    val state by importVM.ui.collectAsState()
    var deleteTarget by remember { mutableStateOf<Book?>(null) }
    // 默认按最近阅读排序：刚读过的排最前，从没读过的按加入时间兜底
    var sortMode by remember { mutableStateOf(SortMode.LAST_READ) }
    var sortExpanded by remember { mutableStateOf(false) }
    var importSheet by remember { mutableStateOf(false) }

    // 贴链接导入产生的一次性事件：转交应用层落库
    LaunchedEffect(Unit) {
        importVM.events.collect { event ->
            when (event) {
                is SourceViewModel.Event.AddSources -> onAddSources(event.sources)
                is SourceViewModel.Event.AddBookWithCatalog ->
                    onAddBookWithCatalog(event.book, event.chapters)
                else -> {}
            }
        }
    }

    // 按排序方式派生展示列表（不改动数据源）
    val sortedBooks = remember(books, sortMode) {
        when (sortMode) {
            SortMode.LAST_READ -> books.sortedWith(
                compareByDescending<Book> { it.lastReadAt }
                    .thenByDescending { it.addedAt }
            )
            SortMode.RECENT -> books.sortedByDescending { it.addedAt }
            SortMode.TITLE -> books.sortedBy { it.title }
            SortMode.PROGRESS -> books.sortedByDescending {
                it.progressFraction() ?: -1f
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                Modifier.fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "书架",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            if (books.isEmpty()) "静读时光，由此开始" else "共 ${books.size} 本 · 阅读未完待续",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    // 排序下拉：放在右上角搜索/设置的左侧，与它们同一行，不再单独占一行
                    Box {
                        AssistChip(
                            onClick = { sortExpanded = true },
                            label = { Text(sortMode.label, fontSize = 12.sp) },
                            trailingIcon = {
                                Icon(Icons.Default.ArrowDropDown, null, Modifier.size(16.dp))
                            },
                            shape = RoundedCornerShape(50)
                        )
                        DropdownMenu(
                            expanded = sortExpanded,
                            onDismissRequest = { sortExpanded = false }
                        ) {
                            SortMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(mode.label, fontSize = 13.sp) },
                                    leadingIcon = if (sortMode == mode) {
                                        { Icon(Icons.Default.Check, null, Modifier.size(18.dp)) }
                                    } else null,
                                    onClick = {
                                        sortMode = mode
                                        sortExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = onGoSources) {
                        Icon(Icons.Default.Settings, "书源管理", tint = MaterialTheme.colorScheme.onSurface)
                    }
                    IconButton(onClick = onGoSearch) {
                        Icon(Icons.Default.Search, "搜书", tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { importSheet = true },
                shape = RoundedCornerShape(18.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 6.dp)
            ) {
                Icon(Icons.Default.Link, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("贴链接导入")
            }
        }
    ) { pad ->
        if (books.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(pad).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                EmptyState(
                    iconGlyph = "书",
                    title = "书架还是空的",
                    description = "贴入小说站链接一键导入，\n搜索在线小说，或导入本地 txt / epub 文件"
                )
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { importSheet = true },
                        shape = RoundedCornerShape(22.dp),
                        contentPadding = PaddingValues(horizontal = 22.dp)
                    ) {
                        Text("贴链接导入")
                    }
                    OutlinedButton(
                        onClick = onGoSearch,
                        shape = RoundedCornerShape(22.dp),
                        contentPadding = PaddingValues(horizontal = 22.dp)
                    ) {
                        Text("搜书")
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 110.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
                modifier = Modifier.padding(pad)
            ) {
                items(sortedBooks, key = { it.id }) { book ->
                    Column(
                        // 最近阅读排序变化时让卡片平滑移动到新位置，而不是瞬间跳变
                        Modifier.animateItem()
                            .combinedClickable(
                                onClick = { onOpenBook(book) },
                                onLongClick = { deleteTarget = book }
                            ).semantics(mergeDescendants = true) {
                            contentDescription = "打开《${book.title}》，长按可移出书架"
                        }
                    ) {
                        val base = coverColors[(book.id.hashCode() % 6 + 6) % 6]
                        val coverFile = remember(book.id) {
                            val canonical = File(context.filesDir, "data/epub_cover/${book.id.hashCode()}.jpg")
                            // 兼容旧版按 book.id 命名的封面（导入时写过一份），避免老书显示首字占位
                            if (canonical.exists() && canonical.length() > 0) {
                                canonical
                            } else {
                                val legacy = File(context.filesDir, "data/epub_cover/${book.id}.jpg")
                                if (legacy.exists() && legacy.length() > 0) legacy else canonical
                            }
                        }
                        // 本地 epub 与在线书（搜索/贴链接导入）共用同一封面路径，有文件就显示
                        val coverBitmap = remember(coverFile.absolutePath, coverRevision) {
                            if (coverFile.exists() && coverFile.length() > 0) {
                                try {
                                    BitmapFactory.decodeFile(coverFile.absolutePath)?.asImageBitmap()
                                } catch (e: Exception) {
                                    null
                                }
                            } else null
                        }
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(0.72f)
                                .shadow(8.dp, RoundedCornerShape(14.dp), clip = true)
                                .background(
                                    Brush.verticalGradient(listOf(base, base.darken()))
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (coverBitmap != null) {
                                Image(
                                    bitmap = coverBitmap,
                                    contentDescription = "《${book.title}》封面",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                // 书脊高光（无封面时的回退）
                                Box(
                                    Modifier.align(Alignment.CenterStart)
                                        .fillMaxHeight()
                                        .width(5.dp)
                                        .background(Color.White.copy(alpha = 0.16f))
                                )
                                // 没有封面就显示完整书名（按长度自适应字号，最多 4 行）
                                val fullTitle = book.title.ifBlank { "未命名" }
                                val titleSize = when {
                                    fullTitle.length <= 5 -> 21.sp
                                    fullTitle.length <= 10 -> 18.sp
                                    fullTitle.length <= 16 -> 15.sp
                                    else -> 13.sp
                                }
                                Text(
                                    fullTitle,
                                    color = Color.White.copy(alpha = 0.95f),
                                    fontSize = titleSize,
                                    lineHeight = titleSize * 1.35f,
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp).padding(bottom = 26.dp)
                                )
                            }
                            // 封面底部：阅读进度条 + 百分比
                            book.progressFraction()?.let { frac ->
                                Column(
                                    Modifier.align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(Color.Black.copy(alpha = 0.45f))
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier.fillMaxWidth().height(3.dp),
                                        color = Color.White.copy(alpha = 0.95f),
                                        trackColor = Color.White.copy(alpha = 0.25f),
                                        strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "已读 ${(frac * 100).toInt()}%",
                                        fontSize = 10.sp,
                                        color = Color.White.copy(alpha = 0.92f),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            book.title,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            if (book.isLocal) "本地" else book.author.ifEmpty { "在线" },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
        }
    }

    // ---------- 贴链接导入底部面板（一级入口） ----------
    if (importSheet) {
        ModalBottomSheet(
            onDismissRequest = { importSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 32.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) {
                        Text(
                            "导入",
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "贴入小说站链接，一键入书架",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "支持主页、搜索页、书籍详情页或章节页链接：书籍/章节链接直接加入书架，站点链接保存为书源。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = state.urlInput,
                    onValueChange = importVM::updateUrlInput,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("https://www.example.com  （小说站/书籍链接）") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = importVM::analyze,
                    enabled = state.urlInput.isNotBlank() && !state.analyzing,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Text(if (state.analyzing) "正在分析…" else "自动适配")
                }
                state.resultMsg?.let { msg ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state.resultOk) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error
                    )
                    val r = state.pendingAnalyze
                    if (r != null && r.bookTitle != null) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                importVM.confirmAddBook()
                                importSheet = false
                            },
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(22.dp)
                        ) { Text("加入书架《${r.bookTitle}》（${r.chapters.size}章）") }
                    } else if (r != null && r.source != null) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                importVM.confirmSaveSource()
                                importSheet = false
                            },
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                            shape = RoundedCornerShape(22.dp)
                        ) { Text("保存书源「${r.source.name}」") }
                    }
                }
                HorizontalDivider(
                    Modifier.padding(vertical = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                OutlinedButton(
                    onClick = {
                        importSheet = false
                        onImportLocal()
                    },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(22.dp)
                ) { Text("或导入本地 txt / epub 文件") }
            }
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("移出书架", fontFamily = FontFamily.Serif) },
            text = { Text("将《${target.title}》从书架移除？\n已缓存的章节正文会一并清除，本地 epub 文件不会被删除。") },
            confirmButton = {
                TextButton(onClick = { onDeleteBook(target); deleteTarget = null }) {
                    Text("移除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }
}
