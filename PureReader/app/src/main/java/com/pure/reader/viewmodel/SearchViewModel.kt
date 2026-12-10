package com.pure.reader.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pure.reader.data.Book
import com.pure.reader.data.BookSource
import com.pure.reader.data.SearchHit
import com.pure.reader.data.repository.BookRepository
import com.pure.reader.data.repository.SourceRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * 搜书页状态与业务：多书源并发搜索（协程 + 逐源超时）、目录抓取。
 * 书源列表不在此持有（AppViewModel 是唯一持有者），由 UI 调用时传入。
 */
class SearchViewModel(
    private val sourceRepo: SourceRepository,
    private val bookRepo: BookRepository
) : ViewModel() {

    companion object {
        /** 单个书源搜索超时 */
        private const val PER_SOURCE_TIMEOUT_MS = 25_000L
        /** 每个书源最多展示多少条结果 */
        private const val PER_SOURCE_LIMIT = 8
        /** 后台补全章节数时的并发上限 */
        private const val ENRICH_CONCURRENCY = 3
        /** 单次搜索最多补全多少条的章节数（避免对书源站造成过多请求） */
        private const val ENRICH_MAX = 30
        /** 单条详情页抓目录的超时 */
        private const val ENRICH_TIMEOUT_MS = 12_000L

        private fun relevance(hit: SearchHit, kw: String): Int {
            val t = hit.title
            val a = hit.author
            return when {
                t.equals(kw, true) -> 100
                t.startsWith(kw, true) -> 80
                t.contains(kw, true) -> 60 + (20 - t.length.coerceAtMost(20))
                a.contains(kw, true) -> 40
                else -> 10
            }
        }
    }

    /** 点击搜索结果后进入的确认态：书 + 已抓取的目录 */
    data class DetailUiState(
        val book: Book,
        val chapters: List<com.pure.reader.data.Chapter>,
        val sourceName: String,
        /** 封面下载完成一次 +1，UI 据此重新读取封面文件（不阻塞弹层） */
        val coverVersion: Int = 0
    )

    /** 按书源分组的结果 */
    data class SourceGroup(
        val sourceId: String,
        val sourceName: String,
        val hits: List<SearchHit>
    )

    data class UiState(
        val keyword: String = "",
        val searching: Boolean = false,
        val progressText: String = "",
        val groups: List<SourceGroup> = emptyList(),
        val totalHits: Int = 0,
        val error: String? = null,
        val selectedSourceId: String? = null,   // null = 全部书源
        val detailLoading: Boolean = false,
        val detailError: String? = null,
        val detail: DetailUiState? = null
    )

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    fun updateKeyword(k: String) = _ui.update { it.copy(keyword = k) }

    fun selectSource(sourceId: String?) = _ui.update { it.copy(selectedSourceId = sourceId) }

    fun clearError() = _ui.update { it.copy(error = null) }

    fun clearDetailError() = _ui.update { it.copy(detailError = null) }

    fun dismissDetail() = _ui.update { it.copy(detail = null) }

    /** 多书源并发搜索：每个书源独立 async + 超时，逐个 await 汇报进度 */
    fun search(sources: List<BookSource>) {
        val s = _ui.value
        if (s.searching || s.keyword.isBlank()) return
        val effective = s.selectedSourceId?.let { id -> sources.filter { it.id == id } } ?: sources
        if (effective.isEmpty()) {
            _ui.update { it.copy(error = "还没有书源，请先到书源管理添加") }
            return
        }
        val kw = s.keyword
        _ui.update {
            it.copy(
                searching = true, groups = emptyList(), totalHits = 0,
                error = null, progressText = "开始搜索…"
            )
        }

        viewModelScope.launch {
            val deferreds = effective.map { src ->
                async {
                    try {
                        withTimeoutOrNull(PER_SOURCE_TIMEOUT_MS) { sourceRepo.trySearch(src, kw) } ?: emptyList()
                    } catch (e: Exception) {
                        emptyList()
                    }
                }
            }
            // 收集每个书源的结果，各自排序取前 N 条（不做跨源书名合并，保证每源都能露出多项）
            val groups = ArrayList<SourceGroup>()
            deferreds.forEachIndexed { i, deferred ->
                val src = effective[i]
                val list = deferred.await()
                    .distinctBy { it.detailUrl }
                    .sortedByDescending { relevance(it, kw) }
                    .take(PER_SOURCE_LIMIT)
                if (list.isNotEmpty()) {
                    groups.add(SourceGroup(src.id, src.name, list))
                }
                _ui.update {
                    it.copy(progressText = "已完成 ${i + 1}/${effective.size} 个书源")
                }
            }
            // 组间按“本组最高相关度”排序，让最匹配的书源排在前面
            val sortedGroups = groups.sortedByDescending { g -> g.hits.maxOfOrNull { relevance(it, kw) } ?: 0 }
            val total = sortedGroups.sumOf { it.hits.size }
            _ui.update {
                it.copy(
                    searching = false,
                    groups = sortedGroups,
                    totalHits = total,
                    error = if (total == 0) "没有搜到结果：换关键词试试，或换一个书源" else null,
                    progressText = ""
                )
            }
            // 后台补全章节数（仅对未知的、限量、限并发）
            enrichChapterCounts(sortedGroups, effective)
        }
    }

    /**
     * 后台补全章节数：搜索结果页多数拿不到总章数，这里按书源限并发抓一次目录。
     * 只处理 chapterCount < 0 的条目，总量与并发都设上限，避免拖慢列表或压垮书源站。
     */
    private fun enrichChapterCounts(groups: List<SourceGroup>, sources: List<BookSource>) {
        val targets = groups.flatMap { it.hits }
            .filter { it.chapterCount < 0 }
            .take(ENRICH_MAX)
        if (targets.isEmpty()) return
        viewModelScope.launch {
            val sem = Semaphore(ENRICH_CONCURRENCY)
            targets.map { hit ->
                async {
                    sem.withPermit {
                        val src = sources.firstOrNull { it.id == hit.sourceId } ?: return@withPermit
                        try {
                            val chapters = withTimeoutOrNull(ENRICH_TIMEOUT_MS) {
                                sourceRepo.getChapters(src, hit.detailUrl)
                            }
                            val n = chapters?.size ?: return@withPermit
                            if (n > 0) updateHitChapterCount(hit.detailUrl, n)
                        } catch (e: Exception) { /* 单条失败静默 */ }
                    }
                }
            }.awaitAll()
        }
    }

    /** 把补全到的章节数写回对应结果（按 detailUrl 匹配） */
    private fun updateHitChapterCount(detailUrl: String, count: Int) {
        _ui.update { st ->
            val newGroups = st.groups.map { g ->
                if (g.hits.none { it.detailUrl == detailUrl }) g
                else g.copy(hits = g.hits.map {
                    if (it.detailUrl == detailUrl) it.copy(chapterCount = count) else it
                })
            }
            st.copy(groups = newGroups)
        }
    }

    /** 点开搜索结果：抓取目录并落库，进入确认抽屉 */
    fun openHit(hit: SearchHit, sources: List<BookSource>) {
        if (_ui.value.detailLoading) return
        _ui.update { it.copy(detailLoading = true, detailError = null) }
        viewModelScope.launch {
            val result = try {
                val src = sources.firstOrNull { it.id == hit.sourceId }
                    ?: throw Exception("书源已删除")
                Result.success(sourceRepo.getChapters(src, hit.detailUrl))
            } catch (e: Exception) {
                Result.failure<List<com.pure.reader.data.Chapter>>(e)
            }
            result.fold(
                onSuccess = { chapters ->
                    val bk = Book(
                        id = UUID.randomUUID().toString().take(8),
                        title = hit.title,
                        author = hit.author,
                        sourceId = hit.sourceId,
                        detailUrl = hit.detailUrl,
                        chapterCount = chapters.size,
                        coverUrl = hit.coverUrl
                    )
                    // 目录先行落库（与旧版行为一致：即使用户取消，目录也已缓存）
                    bookRepo.saveCatalog(bk.id, chapters)
                    // 顺手把章节数回写到列表（用户可能取消加入）
                    if (chapters.isNotEmpty()) updateHitChapterCount(hit.detailUrl, chapters.size)
                    // 先弹确认页，封面后台下载；下载完再通知 UI 重新读取（不拖慢弹层）
                    _ui.update {
                        it.copy(
                            detailLoading = false,
                            detail = DetailUiState(
                                book = bk,
                                chapters = chapters,
                                sourceName = sources.firstOrNull { s -> s.id == bk.sourceId }?.name
                                    ?: bk.sourceId.orEmpty()
                            )
                        )
                    }
                    if (hit.coverUrl != null) {
                        launch coverDownload@{
                            val ok = withTimeoutOrNull(6_000) {
                                bookRepo.downloadCover(bk.id, hit.coverUrl, hit.detailUrl)
                            } == true
                            if (ok) {
                                val bumped = _ui.value.detail?.takeIf { it.book.id == bk.id }
                                    ?: return@coverDownload
                                _ui.update { st ->
                                    st.copy(detail = bumped.copy(coverVersion = bumped.coverVersion + 1))
                                }
                            }
                        }
                    }
                },
                onFailure = { e ->
                    _ui.update { it.copy(detailLoading = false, detailError = e.message ?: "目录获取失败") }
                }
            )
        }
    }
}
