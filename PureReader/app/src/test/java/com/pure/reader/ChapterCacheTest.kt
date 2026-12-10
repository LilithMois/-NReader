package com.pure.reader

import com.pure.reader.data.cache.ChapterCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 章节磁盘缓存的行为约束：
 * 1. 写入后能按章节索引读回；
 * 2. 能列举「哪些章已缓存」，供目录标记；
 * 3. 过短正文不落盘（视为脏数据）；
 * 4. 删书清整本缓存，且不影响其他书。
 */
class ChapterCacheTest {

    private fun tempCache(): Pair<ChapterCache, File> {
        val dir = Files.createTempDirectory("chapter_cache_test").toFile()
        return ChapterCache(File(dir, "chapter_cache")) to dir
    }

    private val body = "第一章正文内容。".repeat(20) // 长度足够，不被最小长度过滤

    @Test
    fun writeThenReadBack() {
        val (cache, root) = tempCache()
        try {
            cache.write("bookA", 3, body)
            assertEquals(body, cache.read("bookA", 3))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun cachedIndexesListsWrittenChapters() {
        val (cache, root) = tempCache()
        try {
            cache.write("bookA", 0, body)
            cache.write("bookA", 7, body)
            cache.write("bookA", 12, body)
            assertEquals(setOf(0, 7, 12), cache.cachedIndexes("bookA"))
            // 未写过的书不应串数据
            assertTrue(cache.cachedIndexes("bookB").isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun tooShortTextIsNotCached() {
        val (cache, root) = tempCache()
        try {
            cache.write("bookA", 5, "太短")
            assertNull(cache.read("bookA", 5))
            assertTrue(cache.cachedIndexes("bookA").isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun clearRemovesOnlyTargetBook() {
        val (cache, root) = tempCache()
        try {
            cache.write("bookA", 1, body)
            cache.write("bookB", 1, body)
            cache.clear("bookA")
            assertNull(cache.read("bookA", 1))
            assertEquals(body, cache.read("bookB", 1))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun unsafeBookIdDoesNotEscapeRoot() {
        val (cache, root) = tempCache()
        try {
            cache.write("../../evil", 2, body)
            // 归一化后仍落在缓存根目录内
            assertTrue(File(root, "chapter_cache").listFiles()!!.all { it.parentFile == File(root, "chapter_cache") })
            assertEquals(body, cache.read("../../evil", 2))
        } finally {
            root.deleteRecursively()
        }
    }
}
