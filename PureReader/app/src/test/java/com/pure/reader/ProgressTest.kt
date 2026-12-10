package com.pure.reader

import com.pure.reader.data.Book
import com.pure.reader.data.progressFraction
import org.junit.Test

/** 书架阅读进度计算：覆盖「不显示」「读到中间」「越界」等场景 */
class ProgressTest {

    @Test
    fun `no chapter count hides progress`() {
        val f = Book(id = "1", title = "t", chapterIndex = 50, chapterCount = 0).progressFraction()
        assert(f == null) { "chapterCount=0 应返回 null 而不是 0f，否则书架会错误显示 0%" }
    }

    @Test
    fun `middle chapter shows about half`() {
        val f = Book(id = "1", title = "t", chapterIndex = 49, chapterCount = 100).progressFraction()!!
        assert(f > 0.49f && f < 0.51f) { "读到一半应约 50%，实际 ${f * 100}%" }
    }

    @Test
    fun `first chapter is not zero`() {
        val f = Book(id = "1", title = "t", chapterIndex = 0, chapterCount = 100).progressFraction()!!
        assert(f > 0f && f <= 0.02f) { "第一章应显示约 1% 而不是 0%，实际 ${f * 100}%" }
    }

    @Test
    fun `last chapter is fully read`() {
        val f = Book(id = "1", title = "t", chapterIndex = 99, chapterCount = 100).progressFraction()!!
        assert(f == 1f) { "最后一章应为 100%，实际 ${f * 100}%" }
    }

    @Test
    fun `out of range index is clamped`() {
        assert(Book(chapterIndex = 999, chapterCount = 100).progressFraction() == 1f)
        assert(Book(chapterIndex = -5, chapterCount = 100).progressFraction()!! <= 0.02f)
    }

    @Test
    fun `catalog sync produces correct fraction`() {
        // 模拟：本地书入库 chapterCount=0，目录加载后回填 200 章，读到第 100 章
        val imported = Book(id = "1", title = "t", chapterIndex = 0, chapterCount = 0)
        assert(imported.progressFraction() == null)
        val synced = imported.copy(chapterCount = 200, chapterIndex = 99)
        val f = synced.progressFraction()!!
        assert(f > 0.49f && f < 0.51f) { "同步章节数后应约 50%，实际 ${f * 100}%" }
    }
}
