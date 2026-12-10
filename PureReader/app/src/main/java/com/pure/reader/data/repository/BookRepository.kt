package com.pure.reader.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.pure.reader.data.Book
import com.pure.reader.data.Chapter
import com.pure.reader.data.ReaderBlock
import com.pure.reader.data.Store
import com.pure.reader.data.cache.ChapterCache
import com.pure.reader.data.local.AppDatabase
import com.pure.reader.data.local.BookEntity
import com.pure.reader.data.local.ChapterEntity
import com.pure.reader.local.EpubParser
import com.pure.reader.local.TxtParser
import com.pure.reader.source.WebFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 书架数据仓库：书籍、目录的持久化走 Room；正文缓存为纯文本，仍走文件缓存（Store）。
 * UI / ViewModel 只依赖本类，不感知存储实现。
 */
class BookRepository(private val context: Context, private val db: AppDatabase) {

    /** 已读章节的正文磁盘缓存（按书分目录，支持列举/单章删除/整本清理） */
    private val chapterCache = ChapterCache(context)

    /** 旧 JSON 数据一次性迁移进 Room（幂等） */
    suspend fun migrateLegacyJson() = withContext(Dispatchers.IO) {
        db.migrateLegacyJsonIfNeeded(File(context.filesDir, "data"))
    }

    suspend fun loadBooks(): List<Book> = withContext(Dispatchers.IO) {
        db.bookDao().getAll().map { it.toModel() }
    }

    suspend fun saveBooks(books: List<Book>) = withContext(Dispatchers.IO) {
        db.withTransaction {
            db.bookDao().clear()
            db.bookDao().upsertAll(books.map { BookEntity.from(it) })
        }
    }

    /** 去重添加（同书名+作者+书源视为重复），返回是否真的新增 */
    suspend fun addBook(book: Book): Boolean = withContext(Dispatchers.IO) {
        db.bookDao().insertIfAbsent(BookEntity.from(book))
    }

    /** 单本更新（含进度/章节数），只 upsert 一行，避免全表 clear 覆盖并发写入 */
    suspend fun upsertBook(book: Book) = withContext(Dispatchers.IO) {
        db.bookDao().upsert(BookEntity.from(book))
    }

    suspend fun deleteBook(bookId: String) = withContext(Dispatchers.IO) {
        db.bookDao().delete(bookId)
        db.chapterDao().deleteAllForBook(bookId)
        // 删书即清缓存：正文章节缓存整目录删除，封面文件一并清理，不留孤儿文件
        chapterCache.clear(bookId)
        removeCoverFiles(bookId)
    }

    private fun removeCoverFiles(bookId: String) {
        try {
            val dir = File(context.filesDir, "data/epub_cover")
            File(dir, "${bookId.hashCode()}.jpg").delete()
            File(dir, "$bookId.jpg").delete()
        } catch (e: Exception) {
            // ignore
        }
    }

    // ---- 章节正文缓存（在线阅读过的章节，随时可再翻） ----

    suspend fun cachedChapterText(bookId: String, index: Int): String? = withContext(Dispatchers.IO) {
        chapterCache.read(bookId, index)
    }

    suspend fun saveCachedChapterText(bookId: String, index: Int, text: String) =
        withContext(Dispatchers.IO) {
            chapterCache.write(bookId, index, text)
        }

    suspend fun cachedChapterIndexes(bookId: String): Set<Int> = withContext(Dispatchers.IO) {
        chapterCache.cachedIndexes(bookId)
    }

    suspend fun dropCachedChapter(bookId: String, index: Int) = withContext(Dispatchers.IO) {
        chapterCache.remove(bookId, index)
    }

    suspend fun chapterCacheSize(bookId: String): Long = withContext(Dispatchers.IO) {
        chapterCache.sizeBytes(bookId)
    }

    suspend fun loadCatalog(bookId: String): List<Chapter>? = withContext(Dispatchers.IO) {
        loadChapterList(bookId, AppDatabase.KIND_CATALOG)
    }

    suspend fun saveCatalog(bookId: String, chapters: List<Chapter>) = withContext(Dispatchers.IO) {
        db.chapterDao().replace(
            bookId, AppDatabase.KIND_CATALOG,
            chapters.mapIndexed { i, c -> ChapterEntity.from(bookId, AppDatabase.KIND_CATALOG, i, c) }
        )
    }

    suspend fun loadContent(key: String): String? = withContext(Dispatchers.IO) { Store.loadContent(key) }

    suspend fun saveContent(key: String, text: String) = withContext(Dispatchers.IO) {
        Store.saveContent(key, text)
    }

    suspend fun loadLocalChapters(bookId: String): List<Chapter>? = withContext(Dispatchers.IO) {
        loadChapterList(bookId, AppDatabase.KIND_LOCAL)
    }

    suspend fun saveLocalChapters(bookId: String, chapters: List<Chapter>) = withContext(Dispatchers.IO) {
        db.chapterDao().replace(
            bookId, AppDatabase.KIND_LOCAL,
            chapters.mapIndexed { i, c -> ChapterEntity.from(bookId, AppDatabase.KIND_LOCAL, i, c) }
        )
    }

    /** 解析本地书籍目录（txt/epub），结果落缓存并返回 */
    suspend fun parseLocalCatalog(book: Book): List<Chapter>? = withContext(Dispatchers.IO) {
        try {
            val path = book.localPath ?: return@withContext null
            val file = File(path)
            val chapters = if (path.endsWith(".epub", true)) {
                val p = EpubParser.parse(file)
                p.chapters.mapIndexed { i, c -> c.copy(url = p.entries[i]) }
            } else {
                TxtParser.parseFile(file).chapters
            }
            saveLocalChapters(book.id, chapters)
            loadLocalChapters(book.id)
        } catch (e: Exception) {
            null
        }
    }

    /** 读取本地书籍某一章正文（纯文本，含 epub 图片的章节会跳过图片） */
    suspend fun readLocalChapter(book: Book, chapterIndex: Int, entryUrl: String): String =
        withContext(Dispatchers.IO) {
            readLocalChapterBlocks(book, chapterIndex, entryUrl).joinToString("\n") {
                when (it) {
                    is ReaderBlock.Text -> it.text
                    is ReaderBlock.Image -> ""
                }
            }
        }

    /** 读取本地章节结构：文字段落 + epub 内嵌图片（图片已解压到缓存目录） */
    suspend fun readLocalChapterBlocks(
        book: Book,
        chapterIndex: Int,
        entryUrl: String,
        entryAfter: String? = null
    ): List<ReaderBlock> =
        withContext(Dispatchers.IO) {
            val path = book.localPath ?: throw Exception("本地路径不存在")
            if (path.endsWith(".epub", true)) {
                EpubParser.readChapterBlocks(
                    File(path), entryUrl, entryAfter, File(context.filesDir, "data/epub_img")
                )
            } else {
                TxtParser.readChapter(File(path), chapterIndex)
                    .split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                    .map { ReaderBlock.Text(it) }
            }
        }

    /** 提取 epub 封面到约定路径（幂等），返回是否成功 */
    suspend fun extractCover(book: Book): Boolean = withContext(Dispatchers.IO) {
        val path = book.localPath ?: return@withContext false
        if (!path.endsWith(".epub", true)) return@withContext false
        val out = File(context.filesDir, "data/epub_cover/${book.id.hashCode()}.jpg")
        if (out.exists() && out.length() > 0) return@withContext true
        EpubParser.extractCover(File(path), out)
    }

    /**
     * 下载在线书封面到与 epub 封面相同的约定路径（幂等：已有文件直接返回 true）。
     * 校验图片魔数，避免把 HTML 错误页/防盗链提示存成 jpg。referer 用于绕过防盗链。
     */
    suspend fun downloadCover(bookId: String, coverUrl: String?, referer: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            if (coverUrl.isNullOrBlank()) return@withContext false
            val out = File(context.filesDir, "data/epub_cover/${bookId.hashCode()}.jpg")
            if (out.exists() && out.length() > 0) return@withContext true
            val bytes = WebFetcher.getBytes(coverUrl, referer) ?: return@withContext false
            if (bytes.size < 512 || !looksLikeImage(bytes)) return@withContext false
            try {
                out.parentFile?.mkdirs()
                out.writeBytes(bytes)
                true
            } catch (e: Exception) {
                false
            }
        }

    /** 常见图片格式魔数校验：JPEG / PNG / GIF / WEBP / BMP */
    private fun looksLikeImage(b: ByteArray): Boolean {
        if (b.size < 12) return false
        fun at(i: Int) = b[i].toInt() and 0xFF
        // JPEG
        if (at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF) return true
        // PNG
        if (at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47) return true
        // GIF
        if (at(0) == 0x47 && at(1) == 0x49 && at(2) == 0x46) return true
        // WEBP: RIFF....WEBP
        if (at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 &&
            at(8) == 0x57 && at(9) == 0x45 && at(10) == 0x42 && at(11) == 0x50
        ) return true
        // BMP
        if (at(0) == 0x42 && at(1) == 0x4D) return true
        return false
    }

    /** 加载或解析目录的统一入口（本地 / 在线） */
    suspend fun resolveCatalog(book: Book, source: com.pure.reader.data.BookSource?, sourceRepo: SourceRepository): List<Chapter>? {
        return if (book.isLocal) {
            val cached = loadLocalChapters(book.id)
            // 解析器升级后老目录（裸 zip 路径）不可信：自动重新解析
            if (cached != null && isCatalogCurrent(book, cached)) cached else parseLocalCatalog(book)
        } else {
            loadCatalog(book.id) ?: run {
                val detailUrl = book.detailUrl
                if (source == null || detailUrl == null) null
                else try {
                    val chapters = sourceRepo.getChapters(source, detailUrl)
                    saveCatalog(book.id, chapters)
                    chapters
                } catch (e: Exception) { null }
            }
        }
    }

    /**
     * 本地 epub 目录是否由当前解析器生成。
     * 老版本把裸 zip 路径存进 Chapter.url，无法用来切章，必须重新解析。
     */
    private fun isCatalogCurrent(book: Book, chapters: List<Chapter>): Boolean {
        val path = book.localPath ?: return true
        return if (path.endsWith(".epub", true)) {
            EpubParser.isCurrentCatalog(chapters)
        } else {
            // txt 解析器升级（如修复带 BOM 首章丢失）后，老目录无版本戳自动重建
            com.pure.reader.local.TxtParser.isCurrentCatalog(chapters)
        }
    }

    /** 已缓存目录的章节数（在线目录或本地目录），用于回填缺失的 chapterCount */
    suspend fun cachedCatalogSize(bookId: String): Int = withContext(Dispatchers.IO) {
        maxOf(
            db.chapterDao().load(bookId, AppDatabase.KIND_CATALOG).size,
            db.chapterDao().load(bookId, AppDatabase.KIND_LOCAL).size
        )
    }

    private suspend fun loadChapterList(bookId: String, kind: String): List<Chapter>? {
        val list = db.chapterDao().load(bookId, kind).map { it.toModel() }
        return if (list.isEmpty()) null else list
    }
}
