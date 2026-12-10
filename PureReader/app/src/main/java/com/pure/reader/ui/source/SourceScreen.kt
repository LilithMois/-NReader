package com.pure.reader.ui.source

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pure.reader.data.BookSource
import com.pure.reader.viewmodel.SourceViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceScreen(
    sources: List<BookSource>,
    vm: SourceViewModel,
    onAddSources: (List<BookSource>) -> Unit,
    onDeleteSource: (BookSource) -> Unit,
    onDeleteSources: (List<BookSource>) -> Unit,
    onSetSourceEnabled: (BookSource, Boolean) -> Unit,
    onAddBookWithCatalog: (com.pure.reader.data.Book, List<com.pure.reader.data.Chapter>) -> Unit,
    onBack: () -> Unit
) {
    val state by vm.ui.collectAsState()

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is SourceViewModel.Event.AddSources -> onAddSources(event.sources)
                is SourceViewModel.Event.DeleteSource -> onDeleteSource(event.source)
                is SourceViewModel.Event.DeleteSources -> onDeleteSources(event.sources)
                is SourceViewModel.Event.SetSourceEnabled -> onSetSourceEnabled(event.source, event.enabled)
                is SourceViewModel.Event.AddBookWithCatalog ->
                    onAddBookWithCatalog(event.book, event.chapters)
            }
        }
    }

    BackHandler { onBack() }

    val enabledCount = sources.count { it.enabled }
    val groups = remember(sources) {
        sources.map { it.group }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val shown = remember(sources, state.sourceQuery, state.sourceFilter, state.groupFilter) {
        val q = state.sourceQuery.trim()
        sources.filter { s ->
            val matchQ = q.isBlank() || s.name.contains(q, true) || s.homeUrl.contains(q, true) ||
                s.group.contains(q, true) || s.sourceType.contains(q, true)
            val matchF = when (state.sourceFilter) {
                1 -> s.enabled
                2 -> !s.enabled
                3 -> state.groupFilter.isBlank() || s.group == state.groupFilter
                else -> true
            }
            matchQ && matchF
        }
    }

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = MaterialTheme.colorScheme.onSurface)
            }
            Text("书源", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.width(10.dp))
            Text(
                "启用 $enabledCount / 共 ${sources.size}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            // ---------- 方式一：贴链接自动适配 ----------
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ) {
                                Text("方式一", fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text("贴入小说站链接，自动适配书源", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "支持主页、搜索页、书籍详情页或章节页链接：站点链接自动识别为书源，书籍/章节链接自动识别为书并可直接加入书架。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = state.urlInput,
                            onValueChange = vm::updateUrlInput,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("https://www.example.com  （小说站/书籍链接）") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = vm::analyze,
                            enabled = state.urlInput.isNotBlank() && !state.analyzing,
                            shape = RoundedCornerShape(22.dp),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                        ) { Text(if (state.analyzing) "正在分析…" else "自动适配") }
                        state.resultMsg?.let { msg ->
                            Spacer(Modifier.height(10.dp))
                            Text(
                                msg, style = MaterialTheme.typography.bodyMedium,
                                color = if (state.resultOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                            val r = state.pendingAnalyze
                            if (r != null && r.bookTitle != null) {
                                Spacer(Modifier.height(10.dp))
                                Button(onClick = vm::confirmAddBook, shape = RoundedCornerShape(22.dp), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)) {
                                    Text("加入书架《${r.bookTitle}》（${r.chapters.size}章）")
                                }
                            } else if (r != null && r.source != null) {
                                Spacer(Modifier.height(10.dp))
                                OutlinedButton(onClick = vm::confirmSaveSource, shape = RoundedCornerShape(22.dp), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)) {
                                    Text("保存书源「${r.source.name}」")
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            // ---------- 方式二：导入书源文件（Legado / Reader.exe 自动识别） ----------
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            ) {
                                Text("方式二", fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text("导入书源文件", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "支持开源阅读（Legado）书源 JSON（ruleSearch / ruleToc / ruleContent，兼容 CSS、JSONPath、正则子集），也兼容 binbyu/Reader 的 .bs_bak.json / bs.json。可贴 http 链接或直接粘贴 JSON。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = state.importInput,
                            onValueChange = vm::updateImportInput,
                            modifier = Modifier.fillMaxWidth().height(96.dp),
                            placeholder = { Text("粘贴 Legado 书源 JSON / 链接\n或 Reader.exe bs.json") },
                            singleLine = false,
                            shape = RoundedCornerShape(14.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = vm::importSources,
                            enabled = state.importInput.isNotBlank() && !state.importing,
                            shape = RoundedCornerShape(22.dp),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                        ) { Text(if (state.importing) "正在导入…" else "导入书源") }
                        state.importMsg?.let { msg ->
                            Spacer(Modifier.height(10.dp))
                            Text(
                                msg, style = MaterialTheme.typography.bodyMedium,
                                color = if (state.importOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }

            // ---------- 书源管理 ----------
            item {
                Text("书源管理", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = state.sourceQuery,
                    onValueChange = vm::updateSourceQuery,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("搜索名称 / 域名 / 分组") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    leadingIcon = { Icon(androidx.compose.material.icons.Icons.Default.Search, null) }
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("全部" to 0, "已启用" to 1, "已停用" to 2).forEach { (label, f) ->
                        FilterChip(
                            selected = state.sourceFilter == f,
                            onClick = { vm.setSourceFilter(f) },
                            label = { Text(label, fontSize = 13.sp) }
                        )
                    }
                }
                if (groups.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = state.sourceFilter == 3 && state.groupFilter.isBlank(),
                            onClick = { vm.setSourceFilter(3); vm.setGroupFilter("") },
                            label = { Text("全部分组", fontSize = 12.sp) }
                        )
                        groups.forEach { g ->
                            FilterChip(
                                selected = state.sourceFilter == 3 && state.groupFilter == g,
                                onClick = { vm.setSourceFilter(3); vm.setGroupFilter(g) },
                                label = { Text(g, fontSize = 12.sp, maxLines = 1) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("显示 ${shown.size} 个", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    if (shown.isNotEmpty()) {
                        TextButton(onClick = { vm.requestDeleteMany(shown) }) {
                            Text("删除当前列表", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    TextButton(onClick = { vm.restorePreinstalled(sources) }) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("还原预装", fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            if (shown.isEmpty()) {
                item {
                    Text(
                        if (sources.isEmpty()) "还没有书源，用上面的方式添加" else "没有符合条件的书源",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
            } else {
                items(shown, key = { it.id }) { src ->
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    src.name.take(1).ifEmpty { "源" }, fontSize = 15.sp,
                                    fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(src.name, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                        color = if (src.enabled) MaterialTheme.colorScheme.onSurface
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (src.sourceType == "legado") {
                                        Spacer(Modifier.width(6.dp))
                                        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.tertiaryContainer) {
                                            Text("Legado", fontSize = 9.sp, color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                        }
                                    }
                                }
                                Text(src.homeUrl, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (src.group.isNotBlank()) {
                                    Text("分组：${src.group}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Switch(checked = src.enabled, onCheckedChange = { vm.toggleSource(src, it) })
                            IconButton(onClick = { vm.requestDelete(src) }) {
                                Icon(Icons.Default.Delete, "删除", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    state.pendingDeleteMany.takeIf { it.isNotEmpty() }?.let { targets ->
        AlertDialog(
            onDismissRequest = vm::dismissDeleteMany,
            title = { Text("批量删除书源") },
            text = { Text("确定删除当前列表中的 ${targets.size} 个书源吗？\n此操作不可撤销（可用「还原预装」找回内置书源）。") },
            confirmButton = { TextButton(onClick = vm::confirmDeleteMany) { Text("删除 ${targets.size} 个", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = vm::dismissDeleteMany) { Text("取消") } }
        )
    }

    state.pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = vm::dismissDelete,
            title = { Text("删除书源", fontFamily = FontFamily.Serif) },
            text = { Text("确定删除书源「${target.name}」吗？\n已加入书架的书籍仍保留，但需重新适配书源才能继续更新章节。") },
            confirmButton = { TextButton(onClick = vm::confirmDelete) { Text("删除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = vm::dismissDelete) { Text("取消") } }
        )
    }
}
