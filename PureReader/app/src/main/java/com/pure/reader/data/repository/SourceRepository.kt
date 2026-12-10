package com.pure.reader.data.repository

import android.content.Context
import com.pure.reader.data.AnalyzeResult
import com.pure.reader.data.BookSource
import com.pure.reader.data.Chapter
import com.pure.reader.data.SearchHit
import com.pure.reader.data.Store
import com.pure.reader.data.local.AppDatabase
import com.pure.reader.data.local.MetaEntity
import com.pure.reader.data.local.SourceEntity
import com.pure.reader.source.LegacySourceImporter
import com.pure.reader.source.LegadoSourceImporter
import com.pure.reader.source.SourceAnalyzer
import com.pure.reader.source.SourceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 书源数据仓库：书源持久化走 Room；网络抓取用 runInterruptible 支持真取消 */
class SourceRepository(private val context: Context, private val db: AppDatabase) {

    suspend fun loadSources(): List<BookSource> = withContext(Dispatchers.IO) {
        val gson = com.google.gson.Gson()
        db.sourceDao().getAll().map { it.toModel(gson) }
    }

    suspend fun saveSources(sources: List<BookSource>) = withContext(Dispatchers.IO) {
        val gson = com.google.gson.Gson()
        db.sourceDao().replaceAll(sources.map { SourceEntity.from(it, gson) })
    }

    suspend fun isPreinstalledDone(): Boolean = withContext(Dispatchers.IO) { Store.isPreinstalledDone() }

    suspend fun markPreinstalledDone() = withContext(Dispatchers.IO) { Store.markPreinstalledDone() }

    /** 一次性清理已知失效的内置源（老用户升级时执行，幂等） */
    suspend fun pruneDeadSources() = withContext(Dispatchers.IO) {
        val key = "dead_sources_pruned_v1"
        if (db.metaDao().get(key) == "1") return@withContext
        val current = loadSources()
        val kept = current.filterNot { it.id in DEAD_SOURCE_IDS }
        if (kept.size != current.size) saveSources(kept)
        db.metaDao().put(MetaEntity(key, "1"))
    }

    companion object {
        /** 实测失效：无结果 / 域名不可达 / 跳首页 / 404 / 验证码墙 */
        val DEAD_SOURCE_IDS = setOf(
            "jpxs123.top", "www.xuanyge.com", "www.shukuge.com",
            "www.jhsssd.com", "www.xsbook.org"
        )
    }

    /** 首次启动导入内置书源，返回合并后的书源列表 */
    suspend fun ensurePreinstalled(): List<BookSource> = withContext(Dispatchers.IO) {
        if (Store.isPreinstalledDone()) return@withContext loadSources()
        val imported = try {
            val text = context.assets.open("book_sources.json").bufferedReader().use { it.readText() }
            val r = LegacySourceImporter.parse(text)
            if (r.ok && r.sources.isNotEmpty()) {
                val current = loadSources()
                val merged = current + r.sources.filter { n -> current.none { it.id == n.id } }
                saveSources(merged)
                Store.markPreinstalledDone()
                merged
            } else loadSources()
        } catch (e: Exception) {
            loadSources()
        }
        imported
    }

    /** 统一导入：先尝试 Legado 格式，失败再回退 Reader.exe 格式 */
    data class SourceImportResult(val ok: Boolean, val message: String, val sources: List<BookSource>)

    suspend fun importAny(input: String): SourceImportResult =
        kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
            val t = input.trim()
            val text = if (t.startsWith("{") || t.startsWith("[")) t
            else com.pure.reader.source.WebFetcher.get(t).html.trim()
            val legado = LegadoSourceImporter.parse(text)
            if (legado.ok) {
                SourceImportResult(true, legado.message, legado.sources)
            } else {
                val legacy = LegacySourceImporter.parse(text)
                SourceImportResult(legacy.ok, legacy.message, legacy.sources)
            }
        }

    /** 导入 Reader.exe 兼容书源（http 链接或粘贴 JSON），走 IO 且可中断 */
    suspend fun importLegacy(input: String): LegacySourceImporter.ImportResult =
        kotlinx.coroutines.runInterruptible(Dispatchers.IO) { LegacySourceImporter.import(input) }

    /** 解析内置预装书源包（还原预装用），走 IO */
    suspend fun parsePreinstalled(): LegacySourceImporter.ImportResult = withContext(Dispatchers.IO) {
        try {
            val text = context.assets.open("book_sources.json").bufferedReader().use { it.readText() }
            LegacySourceImporter.parse(text)
        } catch (e: Exception) {
            LegacySourceImporter.ImportResult(false, "内置书源包读取异常")
        }
    }

    /** 网络分析：runInterruptible 让协程取消能真正中断阻塞式网络调用 */
    suspend fun analyze(url: String, testKeyword: String = "凡人修仙传"): AnalyzeResult =
        kotlinx.coroutines.runInterruptible(Dispatchers.IO) { SourceAnalyzer.analyze(url, testKeyword) }

    suspend fun trySearch(source: BookSource, keyword: String): List<SearchHit> =
        kotlinx.coroutines.runInterruptible(Dispatchers.IO) { SourceAnalyzer.trySearch(source, keyword) }

    suspend fun getChapters(source: BookSource, detailUrl: String): List<Chapter> =
        kotlinx.coroutines.runInterruptible(Dispatchers.IO) { SourceEngine.getChapters(source, detailUrl) }

    suspend fun getChapterContent(
        source: BookSource,
        chapterUrl: String,
        cacheKey: String? = null
    ): String =
        kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
            SourceEngine.getChapterContent(source, chapterUrl, cacheKey)
        }
}
