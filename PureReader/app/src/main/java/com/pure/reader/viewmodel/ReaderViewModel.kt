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
import kotlinx.coroutines.sync.withLock

/** 瀑布流中的一章：下标、标题、已按当前图片开关过滤后的正文块 */
data class StreamChapter(
    val index: Int,
    val title: String,
    val blocks: List<ReaderBlock>
)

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
        // 瀑布流：按章节号重建可见块（图片开关变化只影响过滤，无需重新抓取）
        val range = streamRange
        if (range != null) {
            val rebuilt = ArrayList<StreamItem>()
            for (i in range) {
                val all = chapterCache[i] ?: continue
                visibleBlocks(all).forEachIndexed { bi, b -> rebuilt.add(StreamItem(i, bi, b)) }
            }
            if (rebuilt.isNotEmpty()) _stream.value = rebuilt
        }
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

    // ===== 瀑布流（上下滚动模式）=====
    /**
     * 连续正文流：按章节顺序拼接的一个窗口。UI 用单个 LazyColumn 渲染，
     * 向下滚到接近末尾时 append 下一章，向上滚到接近顶部时 prepend 上一章，全程不“切章”。
     * 列表元素为 (章节下标, 该章正文块)。章节标题由 UI 在每章首个块前插入。
     */
    data class StreamItem(val chapterIndex: Int, val blockInChapter: Int, val block: ReaderBlock)

    private val _stream = MutableStateFlow<List<StreamItem>>(emptyList())
    val stream: StateFlow<List<StreamItem>> = _stream.asStateFlow()

    /** 瀑布流就绪后 UI 应滚动到的全局块下标（恢复进度用）；APPLIED 表示已应用或无需滚动 */
    private val _streamTarget = MutableStateFlow(APPLIED)
    val streamTarget: StateFlow<Int> = _streamTarget.asStateFlow()

    /** 在流顶部 prepend 了一章后，头部新增的元素数；UI 据此把滚动位置补偿回去，避免视觉跳动 */
    private val _prependedCount = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val prependedCount: SharedFlow<Int> = _prependedCount.asSharedFlow()

    /** 当前流已覆盖的章节区间；null 表示尚未建立 */
    private var streamRange: IntRange? = null
    private var streamJob: Job? = null
    private val streamLock = kotlinx.coroutines.sync.Mutex()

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
        // 打开时不要立即写 lastReadAt：书架默认按“最近阅读”排序，若在点击瞬间就更新时间，
        // 用户在书架上的第二次点击会落到被重排后的另一本书上。真正翻页/滚动时才记时间。
        book = b
        chapterCache.clear()
        _cachedChapters.value = emptySet()
        _stream.value = emptyList()
        streamRange = null
        streamJob?.cancel()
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

    /**
     * 加载指定章节的原始 blocks（内存 → 磁盘 → 网络/本地），不发布到 UI，供瀑布流拼接复用。
     * 与 loadChapter 共用同一套 chapterCache / 磁盘缓存，翻章与瀑布流之间零重复抓取。
     */
    private suspend fun fetchBlocks(index: Int): List<ReaderBlock>? {
        val b = book ?: return null
        val chs = _catalog.value ?: return null
        if (index !in chs.indices) return null
        // 1) 内存
        chapterCache[index]?.let { return it }
        // 2) 磁盘
        if (!b.isLocal) {
            val disk = bookRepo.cachedChapterText(b.id, index)
            if (disk != null) {
                val blocks = textToBlocks(disk)
                chapterCache[index] = blocks
                markCached(index)
                return blocks
            }
        }
        // 3) 网络 / 本地文件
        val blocks = try {
            if (b.isLocal) {
                val isEpub = b.localPath?.endsWith(".epub", true) == true
                val entry = if (isEpub) chs[index].url else ""
                val entryAfter = if (isEpub) chs.getOrNull(index + 1)?.url else null
                bookRepo.readLocalChapterBlocks(b, index, entry, entryAfter)
            } else {
                val s = source ?: return null
                val text = sourceRepo.getChapterContent(s, chs[index].url)
                bookRepo.saveCachedChapterText(b.id, index, text)
                markCached(index)
                textToBlocks(text)
            }
        } catch (e: Exception) {
            null
        }
        if (blocks != null) chapterCache[index] = blocks
        return blocks
    }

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
        book?.let {
            val updated = it.copy(
                chapterIndex = index,
                pageInChapter = 0,
                lastReadAt = System.currentTimeMillis()
            )
            book = updated
            onProgress?.invoke(updated)
        }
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
        // 位置没变就不写：刚进入阅读器恢复进度、退出时保存都会走到这里。若照写 lastReadAt，
        // 书架会在“只打开、没读”的情况下也重排，正是点击误触的根源。
        if (b.chapterIndex == _chapterIndex.value && b.pageInChapter == pageInChapter) return
        val updated = b.copy(
            chapterIndex = _chapterIndex.value,
            pageInChapter = pageInChapter,
            lastReadAt = System.currentTimeMillis()
        )
        book = updated
        onProgress?.invoke(updated)
    }

    // ==================== 瀑布流（无限滚动）核心 ====================

    /**
     * 建立瀑布流：以 anchor 章为中心，加载它及前后各一章拼成连续正文。
     * 加载完成后把 streamTarget 指向恢复进度对应的全局块下标，UI 据此定位。
     */
    fun initStream(anchor: Int, resumeBlock: Int) {
        val chs = _catalog.value ?: return
        if (chs.isEmpty()) return
        streamJob?.cancel()
        streamJob = viewModelScope.launch {
            _loading.value = true
            _loadError.value = null
            val safe = anchor.coerceIn(0, chs.lastIndex)
            val (start, end) = streamWindow(safe, chs.size)
            val acc = ArrayList<StreamItem>()
            var firstOk = -1
            for (i in start..end) {
                val blocks = fetchBlocks(i) ?: continue
                val vb = visibleBlocks(blocks)
                if (vb.isEmpty()) continue
                if (i == safe && firstOk < 0) firstOk = acc.size
                vb.forEachIndexed { bi, b -> acc.add(StreamItem(i, bi, b)) }
            }
            streamLock.withLock {
                _stream.value = acc
                streamRange = if (acc.isEmpty()) null else acc.first().chapterIndex..acc.last().chapterIndex
            }
            _loading.value = false
            if (acc.isEmpty()) {
                _loadError.value = "正文加载失败，请检查书源或文件"
            } else {
                // 定位到当前章的恢复段落；resumeBlock 是章内块下标
                val target = if (firstOk >= 0) firstOk + resumeBlock.coerceAtLeast(0) else 0
                _streamTarget.value = target.coerceIn(0, acc.lastIndex)
            }
        }
    }

    /** 计算以 anchor 为中心、最多 3 章的窗口区间 */
    private fun streamWindow(anchor: Int, size: Int): Pair<Int, Int> {
        val start = (anchor - 1).coerceAtLeast(0)
        val end = (anchor + 1).coerceAtMost(size - 1)
        return start to end
    }

    /** 向下加载下一章并追加到流末尾 */
    fun appendNext() {
        val chs = _catalog.value ?: return
        val range = streamRange ?: return
        if (range.last >= chs.lastIndex) return
        val next = range.last + 1
        if (streamJob?.isActive == true) return  // 正在初始化，避免竞争
        streamJob = viewModelScope.launch {
            val blocks = fetchBlocks(next) ?: return@launch
            val vb = visibleBlocks(blocks)
            if (vb.isEmpty()) return@launch
            streamLock.withLock {
                if (next <= (streamRange?.last ?: -1)) return@withLock
                _stream.value = _stream.value + vb.mapIndexed { bi, b -> StreamItem(next, bi, b) }
                streamRange = (streamRange?.first ?: next)..next
            }
        }
    }

    /** 向上加载上一章并 prepend 到流首部；发射新增块数供 UI 补偿滚动位置 */
    fun prependPrev() {
        val chs = _catalog.value ?: return
        val range = streamRange ?: return
        if (range.first <= 0) return
        val prev = range.first - 1
        if (streamJob?.isActive == true) return
        streamJob = viewModelScope.launch {
            val blocks = fetchBlocks(prev) ?: return@launch
            val vb = visibleBlocks(blocks)
            if (vb.isEmpty()) return@launch
            val added = vb.mapIndexed { bi, b -> StreamItem(prev, bi, b) }
            streamLock.withLock {
                if (prev >= (streamRange?.first ?: Int.MAX_VALUE)) return@withLock
                _stream.value = added + _stream.value
                streamRange = prev..(streamRange?.last ?: prev)
                _prependedCount.tryEmit(added.size)
            }
        }
    }

    /** 瀑布流滚动时保存进度：由全局块下标反查章号与章内块号 */
    fun saveStreamProgress(globalIndex: Int) {
        val b = book ?: return
        val item = _stream.value.getOrNull(globalIndex.coerceAtLeast(0)) ?: return
        val updated = b.copy(
            chapterIndex = item.chapterIndex,
            pageInChapter = item.blockInChapter,
            lastReadAt = System.currentTimeMillis()
        )
        book = updated
        onProgress?.invoke(updated)
    }

    fun markStreamTargetApplied() {
        _streamTarget.value = APPLIED
    }

    /** 退出阅读器时无条件刷新“最近阅读”时间：点进去即使没翻页，退出也排到书架首位 */
    fun markReadOnExit() {
        val b = book ?: return
        val updated = b.copy(lastReadAt = System.currentTimeMillis())
        book = updated
        onProgress?.invoke(updated)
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
        streamJob?.cancel()
        super.onCleared()
    }
}
