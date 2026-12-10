package com.pure.reader.data.cache

import android.content.Context
import java.io.File

/**
 * 已读章节正文的磁盘缓存：按书分目录（data/chapter_cache/{bookId}/{chapterIndex}.txt）。
 *
 * 为什么按书分目录而不是像旧版那样把 key 哈希成一个平铺文件名：
 * 1. 目录里能直接列出“哪些章已缓存”，阅读器的目录才能标记缓存状态；
 * 2. 删除书时整目录删掉，不会留下永远无人引用的孤儿文件；
 * 3. 单章粒度删除，便于“重新载入”失败时保留旧副本。
 *
 * 所有方法都是同步 IO，调用方负责放到 Dispatchers.IO 上执行。
 */
class ChapterCache(private val root: File) {

    /** 生产环境用：落在 app 私有目录，随卸载一起清除 */
    constructor(context: Context) : this(File(context.filesDir, "data/chapter_cache"))

    /** bookId 可能含特殊字符，落成文件名前统一转义，避免路径穿越/非法名 */
    private fun safeId(bookId: String): String =
        bookId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "book" }

    private fun bookDir(bookId: String): File = File(root, safeId(bookId))

    private fun fileOf(bookId: String, index: Int): File = File(bookDir(bookId), "$index.txt")

    /** 读一章；不存在或为空返回 null（空文件视为无效缓存） */
    fun read(bookId: String, index: Int): String? = try {
        val f = fileOf(bookId, index)
        if (f.exists() && f.length() > 0) f.readText() else null
    } catch (e: Exception) {
        null
    }

    /** 写一章（先写 .tmp 再改名，避免写到一半被杀进程留下半截正文） */
    fun write(bookId: String, index: Int, text: String) {
        if (text.length < 50) return
        try {
            val f = fileOf(bookId, index)
            val dir = f.parentFile ?: return
            if (!dir.exists() && !dir.mkdirs()) return
            val tmp = File(dir, "${f.name}.tmp")
            tmp.writeText(text)
            if (f.exists()) f.delete()
            if (!tmp.renameTo(f)) {
                tmp.copyTo(f, overwrite = true)
                tmp.delete()
            }
        } catch (e: Exception) {
            // 缓存失败不影响阅读，静默忽略
        }
    }

    /** 已缓存的章节索引集合 */
    fun cachedIndexes(bookId: String): Set<Int> = try {
        bookDir(bookId).listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.endsWith(".txt") }
            ?.mapNotNull { it.name.removeSuffix(".txt").toIntOrNull() }
            ?.toSet()
            ?: emptySet()
    } catch (e: Exception) {
        emptySet()
    }

    fun remove(bookId: String, index: Int) {
        try {
            fileOf(bookId, index).delete()
        } catch (e: Exception) {
            // ignore
        }
    }

    /** 删除整本书的缓存（删书时调用） */
    fun clear(bookId: String) {
        try {
            bookDir(bookId).deleteRecursively()
        } catch (e: Exception) {
            // ignore
        }
    }

    fun sizeBytes(bookId: String): Long = try {
        bookDir(bookId).listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
    } catch (e: Exception) {
        0L
    }
}
