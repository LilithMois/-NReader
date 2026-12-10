package com.pure.reader

import com.pure.reader.data.BookSource
import com.pure.reader.source.SourceAnalyzer
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 离线验证搜索结果封面提取：相对地址绝对化、懒加载 data-src、过滤 logo/小图标 */
class CoverParseTest {

    private val src = BookSource(
        id = "example.com",
        name = "示例站",
        homeUrl = "https://example.com",
        searchUrlTemplate = "https://example.com/search?q={key}"
    )

    @Test
    fun extractsCoverFromSearchRow() {
        val html = """
            <html><body>
              <ul>
                <li class="item">
                  <img class="cover" src="/img/books/123.jpg" width="120" height="160">
                  <a href="/book/123.html">斗破苍穹</a> 作者：天蚕土豆 共 1648 章
                </li>
                <li class="item">
                  <img src="/img/books/456.jpg" width="120" height="160">
                  <a href="/book/456.html">武动乾坤</a> 作者：天蚕土豆 共 1320 章
                </li>
              </ul>
            </body></html>
        """.trimIndent()
        val doc = Jsoup.parse(html, "https://example.com/")
        val hits = SourceAnalyzer.parseSearchResults(doc, "土豆", src)
        val byTitle = hits.associateBy { it.title }
        assertEquals(
            "https://example.com/img/books/123.jpg",
            byTitle["斗破苍穹"]?.coverUrl
        )
        assertEquals(
            "https://example.com/img/books/456.jpg",
            byTitle["武动乾坤"]?.coverUrl
        )
    }

    @Test
    fun usesLazyLoadDataSrcAndSkipsLogoAndIcons() {
        val html = """
            <html><body>
              <ul>
                <li class="item">
                  <img src="/static/loading.gif" data-src="//cdn.example.com/cover/789.jpg" width="100" height="140">
                  <a href="/book/789.html">大主宰</a> 作者：天蚕土豆 共 900 章
                </li>
                <li class="item">
                  <img src="/img/logo.png" width="200" height="40">
                  <img src="/img/site-icon.png" width="16" height="16">
                  <a href="/book/999.html">无封面书</a> 作者：某人 共 100 章
                </li>
              </ul>
            </body></html>
        """.trimIndent()
        val doc = Jsoup.parse(html, "https://example.com/")
        val hits = SourceAnalyzer.parseSearchResults(doc, "土豆", src).associateBy { it.title }
        assertEquals(
            "https://cdn.example.com/cover/789.jpg",
            hits["大主宰"]?.coverUrl
        )
        // logo/图标应被过滤，拿不到就为 null（UI 回退显示完整书名）
        assertNull("logo/小图标不能当封面", hits["无封面书"]?.coverUrl)
    }

    @Test
    fun keepsAbsoluteCoverUrl() {
        val html = """
            <html><body>
              <ul>
                <li class="item">
                  <img src="https://img.other.com/book/321.jpg" width="120" height="160">
                  <a href="/book/321.html">绝对地址书</a> 作者：某人 共 200 章
                </li>
              </ul>
            </body></html>
        """.trimIndent()
        val doc = Jsoup.parse(html, "https://example.com/")
        val hits = SourceAnalyzer.parseSearchResults(doc, "书", src)
        assertTrue(hits.any { it.coverUrl == "https://img.other.com/book/321.jpg" })
    }
}
