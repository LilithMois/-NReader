package com.pure.reader.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pure.reader.data.AnalyzeResult
import com.pure.reader.data.Book
import com.pure.reader.data.BookSource
import com.pure.reader.data.repository.SourceRepository
import com.pure.reader.data.repository.SourceRepository.SourceImportResult
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 书源页状态与业务：贴链接自动适配、导入旧版书源、还原预装、删除书源。
 * 书源列表本身由 AppViewModel 唯一持有；本类只发出一次性事件，由 UI 转交 AppViewModel 落库。
 */
class SourceViewModel(private val sourceRepo: SourceRepository) : ViewModel() {

    /** 一次性事件：要求应用层合并/删除书源、加书 */
    sealed class Event {
        data class AddSources(val sources: List<BookSource>) : Event()
        data class DeleteSource(val source: BookSource) : Event()
        data class DeleteSources(val sources: List<BookSource>) : Event()
        data class SetSourceEnabled(val source: BookSource, val enabled: Boolean) : Event()
        data class AddBookWithCatalog(val book: Book, val chapters: List<com.pure.reader.data.Chapter>) : Event()
    }

    data class UiState(
        // 方式一：贴链接自动适配
        val urlInput: String = "",
        val analyzing: Boolean = false,
        val resultMsg: String? = null,
        val resultOk: Boolean = false,
        val pendingAnalyze: AnalyzeResult? = null,
        // 方式二：导入旧版书源文件
        val importInput: String = "",
        val importing: Boolean = false,
        val importMsg: String? = null,
        val importOk: Boolean = false,
        // 删除确认弹窗
        val pendingDelete: BookSource? = null,
        val pendingDeleteMany: List<BookSource> = emptyList(),
        // 书源管理：搜索与筛选（0=全部 1=已启用 2=已停用 3=分组）
        val sourceQuery: String = "",
        val sourceFilter: Int = 0,
        val groupFilter: String = ""
    )

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 8)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    fun updateUrlInput(v: String) = _ui.update { it.copy(urlInput = v) }

    fun updateImportInput(v: String) = _ui.update { it.copy(importInput = v) }

    fun updateSourceQuery(v: String) = _ui.update { it.copy(sourceQuery = v) }

    fun setSourceFilter(filter: Int) = _ui.update { it.copy(sourceFilter = filter) }

    fun setGroupFilter(group: String) = _ui.update { it.copy(groupFilter = group) }

    fun toggleSource(source: BookSource, enabled: Boolean) {
        _events.tryEmit(Event.SetSourceEnabled(source, enabled))
    }

    fun deleteSources(sources: List<BookSource>) {
        if (sources.isNotEmpty()) _events.tryEmit(Event.DeleteSources(sources))
    }

    fun requestDeleteMany(sources: List<BookSource>) = _ui.update { it.copy(pendingDeleteMany = sources) }

    fun dismissDeleteMany() = _ui.update { it.copy(pendingDeleteMany = emptyList()) }

    fun confirmDeleteMany() {
        val targets = _ui.value.pendingDeleteMany
        _ui.update { it.copy(pendingDeleteMany = emptyList()) }
        deleteSources(targets)
    }

    fun requestDelete(source: BookSource) = _ui.update { it.copy(pendingDelete = source) }

    fun dismissDelete() = _ui.update { it.copy(pendingDelete = null) }

    fun confirmDelete() {
        val target = _ui.value.pendingDelete ?: return
        _ui.update { it.copy(pendingDelete = null) }
        _events.tryEmit(Event.DeleteSource(target))
    }

    /** 贴链接自动适配 */
    fun analyze() {
        val s = _ui.value
        val url = s.urlInput.trim()
        if (url.isBlank() || s.analyzing) return
        _ui.update { it.copy(analyzing = true, resultMsg = null, pendingAnalyze = null) }
        viewModelScope.launch {
            val r = try {
                sourceRepo.analyze(url)
            } catch (e: Exception) {
                AnalyzeResult(ok = false, message = "分析失败：${e.message ?: "网络异常"}")
            }
            _ui.update {
                it.copy(
                    analyzing = false,
                    resultMsg = r.message,
                    resultOk = r.ok,
                    pendingAnalyze = if (r.ok) r else null
                )
            }
        }
    }

    /** 识别成书：确认加入书架（书源随事件一并保存）。封面由 AppViewModel 入架后后台下载并刷新书架 */
    fun confirmAddBook() {
        val r = _ui.value.pendingAnalyze ?: return
        val src = r.source
        val book = Book(
            id = UUID.randomUUID().toString().take(8),
            title = r.bookTitle ?: "未命名",
            author = r.bookAuthor ?: "未知",
            sourceId = src?.id,
            detailUrl = r.detailUrl,
            chapterCount = r.chapters.size,
            coverUrl = r.coverUrl
        )
        if (src != null) _events.tryEmit(Event.AddSources(listOf(src)))
        _events.tryEmit(Event.AddBookWithCatalog(book, r.chapters))
        _ui.update {
            it.copy(
                resultMsg = "《${book.title}》已加入书架（书源已保存）",
                urlInput = "",
                pendingAnalyze = null
            )
        }
    }

    /** 识别成书源：确认保存 */
    fun confirmSaveSource() {
        val r = _ui.value.pendingAnalyze ?: return
        val src = r.source ?: return
        _events.tryEmit(Event.AddSources(listOf(src)))
        _ui.update {
            it.copy(
                resultMsg = "已保存书源：${src.name}",
                urlInput = "",
                pendingAnalyze = null
            )
        }
    }

    /** 导入书源文件（自动识别 Legado / Reader.exe 格式） */
    fun importSources() {
        val s = _ui.value
        val input = s.importInput.trim()
        if (input.isBlank() || s.importing) return
        _ui.update { it.copy(importing = true, importMsg = null) }
        viewModelScope.launch {
            val r = try {
                sourceRepo.importAny(input)
            } catch (e: Exception) {
                SourceImportResult(false, "导入失败：${e.message ?: "网络异常"}", emptyList())
            }
            var msg = r.message
            if (r.ok && r.sources.isNotEmpty()) {
                _events.tryEmit(Event.AddSources(r.sources))
                msg = "${r.message}，已合并到书源列表"
            }
            _ui.update {
                it.copy(
                    importing = false,
                    importMsg = msg,
                    importOk = r.ok,
                    importInput = if (r.ok && r.sources.isNotEmpty()) "" else it.importInput
                )
            }
        }
    }

    /** 还原预装书源：与当前列表去重后补齐缺失的 */
    fun restorePreinstalled(currentSources: List<BookSource>) {
        viewModelScope.launch {
            val r = try {
                sourceRepo.parsePreinstalled()
            } catch (e: Exception) {
                LegacyResult.fail("内置书源包读取异常")
            }
            if (!r.ok || r.sources.isEmpty()) {
                _ui.update { it.copy(resultMsg = "还原失败：内置书源包读取异常", resultOk = false) }
                return@launch
            }
            val missing = r.sources.filter { n -> currentSources.none { it.id == n.id } }
            if (missing.isEmpty()) {
                _ui.update { it.copy(resultMsg = "预装书源均已在列表中，无需还原", resultOk = true) }
            } else {
                _events.tryEmit(Event.AddSources(missing))
                _ui.update { it.copy(resultMsg = "已还原 ${missing.size} 个预装书源", resultOk = true) }
            }
        }
    }

    /** 兼容 ImportResult 形状的简单失败结果 */
    private object LegacyResult {
        fun fail(msg: String) = com.pure.reader.source.LegacySourceImporter.ImportResult(false, msg)
    }
}
