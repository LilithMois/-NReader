package com.pure.reader.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pure.reader.data.Book
import com.pure.reader.data.BookSource
import com.pure.reader.data.Chapter
import com.pure.reader.data.ReaderBlock
import com.pure.reader.data.repository.BookRepository
import com.pure.reader.data.repository.SettingsRepository
import com.pure.reader.data.repository.SourceRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 阅读器状态与业务逻辑：目录、正文、章节缓存、预取、跳章、进度。
 * UI 只观察状态并发意图；屏幕旋转时因 ViewModel 存活而零丢失。
 *
 * 正文三级缓存：内存（书级） → 磁盘（按书分目录，读过即落盘） → 网络/本地文件。
 * 磁盘层让「读过的章节」在断网或书源失效后仍可翻阅，也是目录里「已缓存」标记的依据。
 */
class ReaderViewModel(
    private val bookRepo: BookRepository,
    private val sourceRepo: SourceRepository,
    private val settingsRepo: SettingsRepository
) : ViewModel() {

    companion object {
        const val APPLIED = Int.MIN_VALUE
    }

    private var book: Book? = null
    private var source: BookSource? = null
    /** 章节正文内存缓存（书级生命周期），始终保留完整 blocks（含图片），来回翻章零等待 */
    private val chapterCache = mutableMapOf<Int, List<ReaderBlock>>()
    /** 是否显示 epub 内文图：默认 false（过滤营销/二维码广告），可在阅读设置中开启 */
    private var showEpubImages: Boolean = false

    /** 已落盘的章节索引，目录据此标记「已缓存」 */
    private val _cachedChapters = MutableStateFlow<Set<Int>>(emptySet())
    val cachedChapters: StateFlow<Set<Int>> = _cachedChapters.asStateFlow()

    /** 一次性提示（重新载入结果等），由阅读页用 Toast 呈现 */
    private val _notice = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notice: SharedFlow<String> = _notice.asSharedFlow()

    /**
     * 按当前开关把完整 blocks 转为 UI 可见 blocks。
     * 缓存始终是完整的，切换开关只需重新发布，无需重新解析文件。
     */
    private fun visibleBlocks(all: List<ReaderBlock>): List<ReaderBlock> =
        if (showEpubImages) all else all.filter { it !is ReaderBlock.Image }

    /** 由 ReaderScreen 在设置变化时调用，即时刷新当前章节正文 */
    fun setShowEpubImages(show: Boolean) {
        if (showEpubImages == show) return
        showEpubImages = show
        val idx = _chapterIndex.value
        chapterCache[idx]?.let { _paragraphs.value = visibleBlocks(it) }
    }

    private val _catalog = MutableStateFlow<List<Chapter>?>(null)
    val catalog: StateFlow<List<Chapter>?> = _catalog.asStateFlow()

    private val _paragraphs = MutableStateFlow<List<ReaderBlock>>(emptyList())
    val paragraphs: StateFlow<List<ReaderBlock>> = _paragraphs.asStateFlow()

    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    private val _chapterIndex = MutableStateFlow(0)
    val chapterIndex: StateFlow<Int> = _chapterIndex.asStateFlow()

    /** 跳页意图：-1 本章最后一页；>=0 指定页；APPLIED 已应用 */
    private val _pendingJump = MutableStateFlow(APPLIED)
    val pendingJump: StateFlow<Int> = _pendingJump.asStateFlow()

    /** 进度保存回调：由 UI 注入，用于把 {chapterIndex,pageInChapter} 写回 AppViewModel */
    var onProgress: ((Book) -> Unit)? = null

    private var catalogJob: Job? = null
    private var contentJob: Job? = null
    private var prefetchJob: Job? = null

    /** 由 ReaderScreen 在进入时调用；bookId 相同则幂等（旋转不重复加载） */
    fun initialize(b: Book, showImages: Boolean = false) {
        showEpubImages = showImages
        if (book?.id == b.id) return
        book = b
        chapterCache.clear()
        _cachedChapters.value = emptySet()
        _chapterIndex.value = b.chapterIndex.coerceAtLeast(0)
        _pendingJump.value = if (b.pageInChapter > 0) b.pageInChapter else APPLIED
        // 先把本机已缓存章节读出来，目录一打开就能看到标记（不等当前章加载完）
        viewModelScope.launch { _cachedChapters.value = bookRepo.cachedChapterIndexes(b.id) }
        loadCatalog()
    }

    private fun loadCatalog() {
        val b = book ?: return
        catalogJob?.cancel()
        catalogJob = viewModelScope.launch {
            _loading.value = true
            source = if (b.sourceId != null) sourceRepo.loadSources().firstOrNull { it.id == b.sourceId } else null
            val result = bookRepo.resolveCatalog(b, source, sourceRepo)
            _catalog.value = result
            _loading.value = false
            if (result == null) {
                _loadError.value = "目录加载失败，请检查书源或文件"
            } else {
                // 目录加载完成后，用真实章节数校正 Book：
                // 本地书/搜索书入库时 chapterCount=0，若不校正书架永远不显示进度；
                // 在线书目录可能更新，旧分母会导致进度百分比错误。
                if (b.chapterCount != result.size) {
                    val synced = b.copy(chapterCount = result.size)
                    book = synced
                    onProgress?.invoke(synced)
                }
                // 目录可能因重新解析而变短（老书升级），把阅读位置夹回有效范围
                val safeIndex = _chapterIndex.value.coerceIn(0, result.lastIndex)
                if (safeIndex != _chapterIndex.value) {
                    _chapterIndex.value = safeIndex
                    // 用最新的 book 副本，避免把上面刚校正的 chapterCount 覆盖回去
                    val cur = book ?: b
                    onProgress?.invoke(cur.copy(chapterIndex = safeIndex, pageInChapter = 0))
                }
                loadChapter(safeIndex)
            }
        }
    }

    /** 加载章节正文：内存缓存 → 磁盘缓存 → 网络/本地，取到后落盘 */
    fun loadChapter(index: Int) {
        val b = book ?: return
        val chs = _catalog.value ?: return
        if (index !in chs.indices) return
        contentJob?.cancel()
        contentJob = viewModelScope.launch {
            // 1) 内存
            chapterCache[index]?.let { cached ->
                _paragraphs.value = visibleBlocks(cached)
                _loading.value = false
                _loadError.value = null
                prefetchAround(index, chs)
                return@launch
            }
            _loading.value = true
            _loadError.value = null

            // 2) 磁盘：读过的章节断网/书源失效也能看
            if (!b.isLocal) {
                val disk = bookRepo.cachedChapterText(b.id, index)
                if (disk != null) {
                    val blocks = textToBlocks(disk)
                    chapterCache[index] = blocks
                    markCached(index)
                    _paragraphs.value = visibleBlocks(blocks)
                    _loading.value = false
                    prefetchAround(index, chs)
                    return@launch
                }
            }

            // 3) 网络 / 本地文件
            var error: Exception? = null
            if (b.isLocal) {
                try {
                    val isEpub = b.localPath?.endsWith(".epub", true) == true
                    val entry = if (isEpub) chs[index].url else ""
                    // epub 章节可能跨文件：把下一章的起点一并传进去作为本章终点
                    val entryAfter = if (isEpub) chs.getOrNull(index + 1)?.url else null
                    val blocks = bookRepo.readLocalChapterBlocks(b, index, entry, entryAfter)
                    chapterCache[index] = blocks
                    _paragraphs.value = visibleBlocks(blocks)
                } catch (e: Exception) {
                    error = e
                }
            } else {
                try {
                    val s = source ?: throw Exception("书源不存在，可能已被删除")
                    val text = sourceRepo.getChapterContent(s, chs[index].url)
                    val blocks = textToBlocks(text)
                    chapterCache[index] = blocks
                    // 读一次即落盘：下次无需联网，目录也会标记已缓存
                    bookRepo.saveCachedChapterText(b.id, index, text)
                    markCached(index)
                    _paragraphs.value = visibleBlocks(blocks)
                } catch (e: Exception) {
                    error = e
                }
            }
            if (error != null) {
                _loadError.value = error.message ?: "加载失败"
                _paragraphs.value = emptyList()
            } else {
                _loadError.value = null
            }
            _loading.value = false
            prefetchAround(index, chs)
        }
    }

    private fun textToBlocks(text: String): List<ReaderBlock> =
        text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.map { ReaderBlock.Text(it) }

    private fun markCached(index: Int) {
        if (index in _cachedChapters.value) return
        _cachedChapters.value = _cachedChapters.value + index
    }

    /** 预取相邻章节（仅在线书），翻过去零等待；同样落盘 */
    private fun prefetchAround(index: Int, chs: List<Chapter>) {
        val b = book ?: return
        if (b.isLocal) return
        val s = source ?: return
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            for (idx in listOf(index + 1, index - 1)) {
                if (idx !in chs.indices || chapterCache[idx] != null) continue
                try {
                    val text = sourceRepo.getChapterContent(s, chs[idx].url)
                    chapterCache[idx] = textToBlocks(text)
                    bookRepo.saveCachedChapterText(b.id, idx, text)
                    markCached(idx)
                } catch (e: Exception) { /* 预取失败静默 */ }
            }
        }
    }

    /**
     * 重新载入某一章：绕过内存与磁盘缓存，从书源重新抓取。
     * 只有抓取成功才覆盖磁盘缓存 —— 书源失效时保住本机那份唯一副本。
     */
    fun reloadChapter(index: Int) {
        val b = book ?: return
        val chs = _catalog.value ?: return
        if (index !in chs.indices) return
        val isCurrent = index == _chapterIndex.value
        if (isCurrent) {
            contentJob?.cancel()
            _loading.value = true
            _loadError.value = null
        }
        viewModelScope.launch {
            try {
                if (b.isLocal) {
                    val isEpub = b.localPath?.endsWith(".epub", true) == true
                    val entry = if (isEpub) chs[index].url else ""
                    val entryAfter = if (isEpub) chs.getOrNull(index + 1)?.url else null
                    val blocks = bookRepo.readLocalChapterBlocks(b, index, entry, entryAfter)
                    chapterCache[index] = blocks
                    if (isCurrent) _paragraphs.value = visibleBlocks(blocks)
                } else {
                    val s = source ?: throw Exception("书源不存在，可能已被删除")
                    val text = sourceRepo.getChapterContent(s, chs[index].url)
                    val blocks = textToBlocks(text)
                    chapterCache[index] = blocks
                    bookRepo.saveCachedChapterText(b.id, index, text)
                    markCached(index)
                    if (isCurrent) _paragraphs.value = visibleBlocks(blocks)
                }
                _notice.tryEmit("第 ${index + 1} 章已重新载入")
            } catch (e: Exception) {
                _notice.tryEmit("第 ${index + 1} 章重新载入失败：${e.message ?: "未知错误"}（已保留本机缓存）")
            } finally {
                if (isCurrent) {
                    _loading.value = false
                    _loadError.value = null
                }
            }
        }
    }

    /** 跳章：设置跳页意图并切换章节 */
    fun jumpChapter(index: Int, toLastPage: Boolean = false) {
        val chs = _catalog.value ?: return
        if (index !in chs.indices) return
        _pendingJump.value = if (toLastPage) -1 else 0
        _chapterIndex.value = index
        book?.let { onProgress?.invoke(it.copy(chapterIndex = index, pageInChapter = 0)) }
        loadChapter(index)
    }

    /** 目录/进度变化时观察章节索引，触发正文加载（供 UI 观察 chapterIndex 后调用） */
    fun onChapterIndexObserved(index: Int) {
        if (_catalog.value != null && chapterCache[index] == null && _paragraphs.value.isEmpty()) {
            loadChapter(index)
        }
    }

    /** 记录翻页进度 */
    fun saveProgress(pageInChapter: Int) {
        val b = book ?: return
        onProgress?.invoke(b.copy(chapterIndex = _chapterIndex.value, pageInChapter = pageInChapter))
    }

    /** 重试加载当前章节（绕过内存缓存；磁盘缓存命中会直接用） */
    fun retry() {
        val idx = _chapterIndex.value
        _loadError.value = null
        chapterCache.remove(idx)
        loadChapter(idx)
    }

    fun markJumpApplied() {
        _pendingJump.value = APPLIED
    }

    fun setJump(jump: Int) {
        _pendingJump.value = jump
    }

    fun currentBook(): Book? = book

    override fun onCleared() {
        catalogJob?.cancel()
        contentJob?.cancel()
        prefetchJob?.cancel()
        super.onCleared()
    }
}
