package com.pure.reader.ui.importscreen

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pure.reader.data.Book
import com.pure.reader.local.EpubParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 本地书籍导入：系统文件选择器选 txt / epub */
@Composable
fun ImportScreen(onImported: (Book) -> Unit, onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("支持 txt（自动识别编码、自动切章）与 epub") }

    BackHandler { onBack() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        status = "正在导入…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val rawName = uri.lastPathSegment?.substringAfterLast('/') ?: "book"
                    val name = java.net.URLDecoder.decode(rawName, "UTF-8")
                    val ext = if (name.endsWith(".epub", true)) ".epub" else ".txt"
                    val id = UUID.randomUUID().toString().take(8)
                    val file = File(
                        File(context.filesDir, "localbooks").apply { mkdirs() },
                        id + "_" + name.substringBeforeLast('.').take(40) + ext
                    )
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        file.outputStream().use { input.copyTo(it) }
                    } ?: throw Exception("无法读取所选文件")
                    val title = name.substringBeforeLast('.').substringAfterLast('/')
                        .ifEmpty { "未命名" }
                    val book = Book(
                        id = id,
                        title = title,
                        author = "本地",
                        isLocal = true,
                        localPath = file.absolutePath
                    )
                    // epub 封面：与 BookRepository/ShelfScreen 统一按 id.hashCode() 命名
                    if (ext == ".epub") {
                        EpubParser.extractCover(
                            file,
                            File(context.filesDir, "data/epub_cover/${id.hashCode()}.jpg")
                        )
                    }
                    Result.success(book)
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            result.fold(
                onSuccess = {
                    onImported(it)
                    status = "导入成功：《${it.title}》已加入书架"
                    delay(700)
                    onBack()
                },
                onFailure = { status = "导入失败：${it.message}" }
            )
        }
    }

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(1.1f))
        Box(
            Modifier.size(84.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.Add, null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(36.dp)
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(
            "导入本地书籍",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(10.dp))
        Text(
            status,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = {
                picker.launch(arrayOf("text/plain", "application/epub+zip", "application/octet-stream", "*/*"))
            },
            shape = RoundedCornerShape(24.dp),
            contentPadding = PaddingValues(horizontal = 32.dp, vertical = 14.dp)
        ) {
            Text("选择文件", style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onBack) { Text("返回书架") }
        Spacer(Modifier.weight(1.4f))
    }
}
