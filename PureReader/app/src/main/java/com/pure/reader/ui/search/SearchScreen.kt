package com.pure.reader.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pure.reader.data.BookSource
import com.pure.reader.viewmodel.SearchViewModel
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    sources: List<BookSource>,
    vm: SearchViewModel,
    onAddBook: (com.pure.reader.data.Book) -> Unit,
    onOpenBook: (com.pure.reader.data.Book) -> Unit,
    onBack: () -> Unit
) {
    val state by vm.ui.collectAsState()
    val context = LocalContext.current
    var pickerOpen by remember { mutableStateOf(false) }
    var pickerQuery by remember { mutableStateOf("") }

    // 手机系统返回键返回书架
    BackHandler { onBack() }

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = MaterialTheme.colorScheme.onSurface)
            }
            Text(
                "搜书",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "${sources.size} 个书源",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.keyword,
                onValueChange = vm::updateKeyword,
                modifier = Modifier.weight(1f),
                placeholder = { Text("输入书名或作者") },
                singleLine = true,
                enabled = !state.searching,
                shape = RoundedCornerShape(26.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedBorderColor = Color.Transparent,
                    focusedBorderColor = MaterialTheme.colorScheme.primary
                )
            )
            Spacer(Modifier.width(10.dp))
            Button(
                onClick = { vm.search(sources) },
                enabled = !state.searching && state.keyword.isNotBlank(),
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Text(if (state.searching) "搜索中" else "搜索")
            }
        }
        // 书源筛选：不再横向铺开所有书源，改为可搜索的选择弹层
        if (sources.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            val selectedName = if (state.selectedSourceId == null) "全部书源"
            else sources.firstOrNull { it.id == state.selectedSourceId }?.name ?: "全部书源"
            Button(
                onClick = { pickerOpen = true; pickerQuery = "" },
                modifier = Modifier.fillMaxWidth().height(40.dp),
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ),
                contentPadding = PaddingValues(horizontal = 16.dp)
            ) {
                Text("书源：$selectedName", fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text("${sources.size} 个", fontSize = 11.sp)
            }
        }
        state.progressText.takeIf { it.isNotEmpty() }?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!state.searching && state.totalHits > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                "共 ${state.totalHits} 条结果 · ${state.groups.size} 个书源",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        state.error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(12.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            state.groups.forEach { group ->
                item(key = "hdr_${group.sourceId}") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            group.sourceName,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${group.hits.size} 项",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                items(group.hits, key = { it.detailUrl }) { hit ->
                    Card(
                        onClick = { vm.openHit(hit, sources) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(
                                hit.title,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Serif,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    hit.author.ifEmpty { "佚名" },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Text("  ·  ", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    if (hit.chapterCount > 0) "共 ${hit.chapterCount} 章" else "章节数未知",
                                    fontSize = 12.sp,
                                    color = if (hit.chapterCount > 0)
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 书源选择弹层
    if (pickerOpen) {
        ModalBottomSheet(
            onDismissRequest = { pickerOpen = false },
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            val filtered = sources.filter {
                pickerQuery.isBlank() || it.name.contains(pickerQuery, true) ||
                    it.homeUrl.contains(pickerQuery, true) || it.group.contains(pickerQuery, true)
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
                Text("选择书源", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = pickerQuery,
                    onValueChange = { pickerQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("搜索书源名称 / 域名 / 分组") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    leadingIcon = { Icon(androidx.compose.material.icons.Icons.Default.Search, null) }
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    item {
                        ListItem(
                            headlineContent = { Text("全部书源（${sources.size}）") },
                            leadingContent = { Icon(androidx.compose.material.icons.Icons.Default.AutoAwesome, null) },
                            colors = ListItemDefaults.colors(
                                containerColor = if (state.selectedSourceId == null)
                                    MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                            ),
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                                vm.selectSource(null); pickerOpen = false
                            }
                        )
                    }
                    items(filtered, key = { it.id }) { src ->
                        ListItem(
                            headlineContent = { Text(src.name, fontSize = 14.sp) },
                            supportingContent = { Text(src.homeUrl, fontSize = 11.sp, maxLines = 1) },
                            trailingContent = if (src.group.isNotBlank()) {
                                { Text(src.group, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            } else null,
                            colors = ListItemDefaults.colors(
                                containerColor = if (state.selectedSourceId == src.id)
                                    MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                            ),
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                                vm.selectSource(src.id); pickerOpen = false
                            }
                        )
                    }
                }
            }
        }
    }

    // 详情确认（底部抽屉）
    if (state.detailLoading) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("正在获取目录…") },
            text = { CircularProgressIndicator(color = MaterialTheme.colorScheme.primary) },
            confirmButton = {}
        )
    }
    state.detailError?.let { err ->
        AlertDialog(
            onDismissRequest = vm::clearDetailError,
            title = { Text("获取目录失败") },
            text = { Text(err) },
            confirmButton = { TextButton(onClick = vm::clearDetailError) { Text("确定") } }
        )
    }
    state.detail?.let { detail ->
        val bk = detail.book
        ModalBottomSheet(
            onDismissRequest = vm::dismissDetail,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val base = Color(0xFF6E7F9E)
                    val coverFile = remember(bk.id) {
                        File(context.filesDir, "data/epub_cover/${bk.id.hashCode()}.jpg")
                    }
                    val coverBitmap = remember(coverFile.absolutePath, detail.coverVersion) {
                        if (coverFile.exists() && coverFile.length() > 0) {
                            try {
                                android.graphics.BitmapFactory.decodeFile(coverFile.absolutePath)?.asImageBitmap()
                            } catch (e: Exception) {
                                null
                            }
                        } else null
                    }
                    Box(
                        Modifier.size(width = 86.dp, height = 120.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Brush.verticalGradient(listOf(base, Color(0xFF56657E)))),
                        contentAlignment = Alignment.Center
                    ) {
                        if (coverBitmap != null) {
                            Image(
                                bitmap = coverBitmap,
                                contentDescription = "《${bk.title}》封面",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            // 没有封面就显示完整书名，而不是只有一个字
                            val fullTitle = bk.title.ifBlank { "未命名" }
                            val tSize = when {
                                fullTitle.length <= 5 -> 15.sp
                                fullTitle.length <= 10 -> 13.sp
                                else -> 11.sp
                            }
                            Text(
                                fullTitle,
                                color = Color.White.copy(alpha = 0.95f),
                                fontSize = tSize,
                                lineHeight = tSize * 1.3f,
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(
                            "《${bk.title}》",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            bk.author.ifEmpty { "佚名" },
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        Text(
                            "来自书源：${detail.sourceName}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        Text(
                            "共 ${detail.chapters.size} 章",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
                Button(
                    onClick = {
                        onAddBook(bk)
                        onOpenBook(bk)
                        vm.dismissDetail()
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text("加入书架，开始阅读")
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = vm::dismissDetail,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}
