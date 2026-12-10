package com.pure.reader

import com.pure.reader.source.LegadoRuleEngine
import com.pure.reader.source.LegadoSourceImporter
import org.junit.Test

class LegadoImporterTest {

    private val legadoJson = """
    [
      {
        "bookSourceName": "测试书源",
        "bookSourceUrl": "https://example.com",
        "bookSourceGroup": "测试分组",
        "enabled": true,
        "searchUrl": "{{bookSourceUrl}}/api/search?kw={{key}}",
        "ruleSearch": {
          "bookList": "${'$'}.data.books[*]",
          "name": "${'$'}.title",
          "author": "${'$'}.author",
          "bookUrl": "${'$'}.link"
        },
        "ruleToc": {
          "chapterList": "${'$'}.chapters[*]",
          "chapterName": "${'$'}.name",
          "chapterUrl": "${'$'}.url"
        },
        "ruleContent": {
          "content": "JSON:${'$'}.content"
        }
      }
    ]
    """.trimIndent()

    @Test
    fun parseLegadoSource() {
        val r = LegadoSourceImporter.parse(legadoJson)
        assert(r.ok) { r.message }
        val s = r.sources.first()
        assert(s.name == "测试书源")
        assert(s.sourceType == "legado")
        assert(s.group == "测试分组")
        assert(s.searchUrlTemplate == "https://example.com/api/search?kw={key}")
        assert(s.rules.searchList == "$.data.books[*]")
        assert(s.rules.chapterName == "$.name")
    }

    @Test
    fun parseJsonRuleSearch() {
        val r = LegadoSourceImporter.parse(legadoJson)
        val s = r.sources.first()
        val raw = """{"data":{"books":[{"title":"凡人修仙传","author":"忘语","link":"https://example.com/book/1"},{"title":"凡人修仙传仙界篇","author":"忘语","link":"https://example.com/book/2"}]}}"""
        val hits = LegadoRuleEngine.parseSearch(raw, s, "凡人修仙传")
        assert(hits.size == 2) { "hits=${hits.size}" }
        assert(hits[0].title == "凡人修仙传")
        assert(hits[0].detailUrl.endsWith("/book/1"))
        assert(hits[0].sourceName == "测试书源")
    }

    @Test
    fun parseCssRuleChaptersAndContent() {
        val html = """
            <html><body>
            <div class="catalog"><ul>
              <li><a href="/1.html">第一章 山边小村</a></li>
              <li><a href="/2.html">第二章 青牛镇</a></li>
            </ul></div>
            <div id="content"><p>第一章 山边小村</p><p>正文内容足够长用于测试解析是否正常工作，这里是一段模拟的小说正文。</p></div>
            </body></html>
        """.trimIndent()
        val source = com.pure.reader.data.BookSource(
            id = "css", name = "CSS源", sourceType = "legado",
            rules = com.pure.reader.data.SourceRules(
                chapterList = "div.catalog li",
                chapterName = "a@text",
                chapterUrl = "a@href",
                content = "CSS:#content"
            )
        )
        val chs = LegadoRuleEngine.parseChapters(html, "https://example.com/book/1", source)
        assert(chs.size == 2) { "chapters=${chs.size}" }
        assert(chs[0].title == "第一章 山边小村")
        assert(chs[0].url == "https://example.com/1.html")
        val content = LegadoRuleEngine.parseContent(html, source)
        assert(!content.isNullOrBlank() && content.length > 30) { "content=$content" }
    }
}
