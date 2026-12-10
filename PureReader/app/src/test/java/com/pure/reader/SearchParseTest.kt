package com.pure.reader

import com.pure.reader.data.BookSource
import com.pure.reader.source.SourceAnalyzer
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 离线验证搜索结果解析：每源多条、章节数提取、不误判"第N章"为总数 */
class SearchParseTest {

    private val src = BookSource(
        id = "example.com",
        name = "示例站",
        homeUrl = "https://example.com",
        searchUrlTemplate = "https://example.com/search?q={key}"
    )

    @Test
    fun parsesMultipleBooksPerSourceWithChapterCount() {
        val html = """
            <html><body>
              <ul>
                <li class="item"><a href="/book/123.html">斗破苍穹</a> 作者：天蚕土豆 共 1648 章</li>
                <li class="item"><a href="/book/456.html">武动乾坤</a> 作者：天蚕土豆 共 1320 章</li>
                <li class="item"><a href="/book/789.html">大主宰</a> 作者：天蚕土豆 最新章节：第1567章</li>
              </ul>
            </body></html>
        """.trimIndent()
        val doc = Jsoup.parse(html, "https://example.com/")
        val hits = SourceAnalyzer.parseSearchResults(doc, "土豆", src)

        // 三本书都应解析出来（不再合并成一条）
        assertEquals("每源应解析出多条结果", 3, hits.size)
        val byTitle = hits.associateBy { it.title }
        assertEquals(1648, byTitle["斗破苍穹"]?.chapterCount)
        assertEquals(1320, byTitle["武动乾坤"]?.chapterCount)
        // “第1567章”不能当作总章数
        assertEquals(-1, byTitle["大主宰"]?.chapterCount)
    }

    @Test
    fun doesNotEmitNavigationOrDuplicateUrls() {
        val html = """
            <html><body>
              <ul>
                <li class="item"><a href="/book/1.html">书名甲</a> 作者：某人 共 100 章</li>
                <li class="item"><a href="/book/1.html">书名甲</a> 作者：某人 共 100 章</li>
                <li class="item"><a href="/book/2.html">最新章节</a> 作者：某人</li>
              </ul>
            </body></html>
        """.trimIndent()
        val doc = Jsoup.parse(html, "https://example.com/")
        val hits = SourceAnalyzer.parseSearchResults(doc, "书名甲", src)
        assertTrue("同 URL 只保留一条", hits.count { it.detailUrl.endsWith("/book/1.html") } == 1)
        assertTrue("导航词应被过滤", hits.none { it.title == "最新章节" })
    }
}
