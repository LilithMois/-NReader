package com.pure.reader.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pure.reader.data.Book
import com.pure.reader.data.BookSource
import com.pure.reader.data.ReaderSettings
import com.pure.reader.data.repository.BookRepository
import com.pure.reader.data.repository.SettingsRepository
import com.pure.reader.data.repository.SourceRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 应用级共享状态：书架、书源、全局阅读设置。
 * 生命周期跟随 Activity（Navigation 的 viewModel 作用域），配置变更/旋转不丢失。
 * 所有持久化写入在此收敛，UI 只发意图、不直接碰 Store。
 */
class AppViewModel(
    private val bookRepo: BookRepository,
    private val sourceRepo: SourceRepository,
    private val settingsRepo: SettingsRepository
) : ViewModel() {

    private val _books = MutableStateFlow<List<Book>>(emptyList())
    val books: StateFlow<List<Book>> = _books.asStateFlow()

    private val _sources = MutableStateFlow<List<BookSource>>(emptyList())
    val sources: StateFlow<List<BookSource>> = _sources.asStateFlow()

    private val _settings = MutableStateFlow(ReaderSettings())
    val settings: StateFlow<ReaderSettings> = _settings.asStateFlow()

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** 封面落地一次 +1：书架据此重新读取封面文件（在线书封面可能晚于入架完成） */
    private val _coverRevision = MutableStateFlow(0)
    val coverRevision: StateFlow<Int> = _coverRevision.asStateFlow()

    /** 串行化书籍写库，避免快速翻章/拖进度条时多笔 clear+upsert 相互覆盖 */
    private val bookWriteMutex = Mutex()

    init {
        viewModelScope.launch {
            // 旧版本 JSON 文件数据一次性迁移进 Room（幂等，已迁移则跳过）
            bookRepo.migrateLegacyJson()
            // 并行加载三类状态 + 首次预置书源
        val loadedBooks = bookRepo.loadBooks()
        // 回填老书缺失的章节数：以前读过、目录已缓存的书无需重新打开即可显示进度
        val fixedBooks = loadedBooks.map { b ->
            if (b.chapterCount <= 0) {
                val cached = bookRepo.cachedCatalogSize(b.id)
                if (cached > 0) b.copy(chapterCount = cached) else b
            } else b
        }
        if (fixedBooks != loadedBooks) bookRepo.saveBooks(fixedBooks)
            val loadedSettings = settingsRepo.load()
            // 老用户升级：清理已确认失效的内置源
            sourceRepo.pruneDeadSources()
            val loadedSources = sourceRepo.ensurePreinstalled()
        _books.value = fixedBooks
            _settings.value = loadedSettings
            _sources.value = loadedSources
            _ready.value = true
            // 老版本已导入的 epub 补提封面（幂等：封面文件已存在会直接跳过）
            fixedBooks.filter { it.isLocal && it.localPath?.endsWith(".epub", true) == true }
                .forEach { bookRepo.extractCover(it) }
        }
    }

    fun updateBook(book: Book) {
        _books.update { list -> list.map { if (it.id == book.id) book else it } }
        viewModelScope.launch { bookWriteMutex.withLock { bookRepo.upsertBook(book) } }
    }

    fun addBook(book: Book) {
        if (_books.value.any { it.id == book.id }) return
        _books.update { it + book }
        viewModelScope.launch { bookWriteMutex.withLock { bookRepo.upsertBook(book) } }
        // 在线书封面兜底：文件没落地就补下，完成后通知书架重新读图
        if (!book.isLocal && !book.coverUrl.isNullOrBlank()) {
            viewModelScope.launch {
                bookRepo.downloadCover(book.id, book.coverUrl, book.detailUrl)
                _coverRevision.update { it + 1 }
            }
        }
    }

    fun addBookDistinct(book: Book): Boolean {
        if (_books.value.any { it.title == book.title && it.author == book.author && it.sourceId == book.sourceId }) {
            return false
        }
        addBook(book)
        return true
    }

    fun deleteBook(book: Book) {
        _books.update { it.filterNot { b -> b.id == book.id } }
        viewModelScope.launch { bookWriteMutex.withLock { bookRepo.deleteBook(book.id) } }
    }

    fun saveCatalog(bookId: String, chapters: List<com.pure.reader.data.Chapter>) {
        viewModelScope.launch { bookRepo.saveCatalog(bookId, chapters) }
    }

    fun updateSources(next: List<BookSource>) {
        _sources.value = next
        viewModelScope.launch { sourceRepo.saveSources(next) }
    }

    fun addSources(newOnes: List<BookSource>) {
        val current = _sources.value
        val merged = current + newOnes.filter { n -> current.none { it.id == n.id } }
        updateSources(merged)
    }

    fun setSourceEnabled(source: BookSource, enabled: Boolean) {
        updateSources(_sources.value.map { if (it.id == source.id) it.copy(enabled = enabled) else it })
    }

    fun deleteSources(targets: List<BookSource>) {
        val ids = targets.map { it.id }.toSet()
        updateSources(_sources.value.filterNot { it.id in ids })
    }

    fun deleteSource(source: BookSource) {
        updateSources(_sources.value.filterNot { it.id == source.id })
    }

    fun updateSettings(settings: ReaderSettings) {
        _settings.value = settings
        viewModelScope.launch { settingsRepo.save(settings) }
    }
}
