package com.pure.reader

import com.pure.reader.data.BookSource
import com.pure.reader.source.SourceAnalyzer
import com.pure.reader.source.SourceEngine
import com.pure.reader.source.WebFetcher
import org.jsoup.Jsoup
import org.junit.Test

/**
 * 真实站点全链路诊断：搜索《道诡异仙》→ 详情 → 目录 → 第1章正文
 * 复刻 SourceEngine.getChapterContent 的追页逻辑（不含缓存），统计清洗后的字数。
 */
class RealSiteTest {

    private fun s(id: String, name: String, home: String, tpl: String) = BookSource(
        id = id, name = name, homeUrl = home, searchUrlTemplate = tpl, queryCharset = "UTF-8"
    )

    private val sources = listOf(
        s("www.xbqg777.com", "新笔趣阁", "https://www.xbqg777.com", "https://www.xbqg777.com/search?keyword=%s"),
        s("www.bqquge.org", "笔趣阁bqq", "https://www.bqquge.org", "https://www.bqquge.org/so/%s"),
        s("www.byqg.cc", "笔趣阁CC", "https://www.byqg.cc", "https://www.byqg.cc/search/%s.html"),
        s("www.douyinxs.com", "抖音小说", "https://www.douyinxs.com", "https://www.douyinxs.com/search/"),
        s("min-yuan.com", "小原文学网", "https://min-yuan.com", "https://min-yuan.com/search/")
    )

    /** 复刻 App 的下一页识别逻辑（当前实现） */
    private fun findNextPageCurrent(doc: org.jsoup.nodes.Document, currentUrl: String): String? {
        val texts = listOf("下一页", "下一頁", "下页", "下一章", "next")
        for (a in doc.select("a[href]")) {
            val t = a.text().trim()
            if (t in texts) {
                val href = a.absUrl("href")
                if (href.isEmpty() || href == currentUrl) continue
                if (!href.contains(currentUrl.substringAfter("//").substringBefore("/"))) continue
                return href
            }
        }
        return null
    }

    /** 改进版：只有同一章的分页（URL 文件名同前缀）才追 */
    private fun findNextPageFixed(doc: org.jsoup.nodes.Document, currentUrl: String): String? {
        val curStem = currentUrl.substringAfterLast('/').substringBeforeLast('.').substringBefore('_')
        for (a in doc.select("a[href]")) {
            val t = a.text().trim()
            if (t != "下一页" && t != "下一頁" && t != "下页" && t != "next") continue
            val href = a.absUrl("href")
            if (href.isEmpty() || href == currentUrl) continue
            if (!href.contains(currentUrl.substringAfter("//").substringBefore("/"))) continue
            val nextStem = href.substringAfterLast('/').substringBeforeLast('.').substringBefore('_')
            if (nextStem == curStem) return href
        }
        return null
    }

    private fun dumpSource(src: BookSource) {
        println("\n================ ${src.name} (${src.id}) ================")
        try {
            val hits = SourceAnalyzer.trySearch(src, "道诡异仙")
            println("[搜索] ${hits.size} 个结果")
            hits.take(3).forEach { println("   - ${it.title} | ${it.author} | ${it.detailUrl}") }
            val hit = hits.firstOrNull { it.title.contains("道诡异仙") } ?: run {
                println("   !! 未命中目标书名，跳过"); return
            }
            val fetched = WebFetcher.get(hit.detailUrl, referer = src.homeUrl)
            val doc = Jsoup.parse(fetched.html, fetched.finalUrl)
            val cluster = SourceAnalyzer.findChapterCluster(doc)
            println("[目录] ${cluster?.second?.size ?: 0} 章")
            if (cluster == null) { println("   !! 目录推断失败"); return }
            val chapters = cluster.second
            chapters.take(3).forEach { println("   · ${it.title} -> ${it.url}") }
            println("   …… 末3章：")
            chapters.takeLast(3).forEach { println("   · ${it.title} -> ${it.url}") }

            // 第 1 章正文（追页 ≤8，同 App 逻辑，但不用缓存）
            val sb = StringBuilder()
            var url: String? = chapters[0].url
            var page = 0
            val visited = mutableListOf<String>()
            while (url != null && page < 8) {
                val f = WebFetcher.get(url, referer = hit.detailUrl)
                val d = Jsoup.parse(f.html, f.finalUrl)
                val el = SourceAnalyzer.findContentElement(d)
                if (el == null) { println("   [正文页$page] 未找到正文容器!"); break }
                val tag = "${el.tagName()}#${el.id()}.${el.className()}"
                sb.append(SourceEngine.cleanContent(el))
                val nxt = findNextPageCurrent(d, f.finalUrl)
                println("   [正文页$page] url=$url 容器=$tag 清洗后累计=${sb.length}字 next=$nxt")
                visited.add(f.finalUrl)
                url = nxt
                page++
            }
            val lines = sb.split('\n').filter { it.isNotBlank() }
            println("[结果] 总字数=${sb.length} 段落数=${lines.size}")
            println("   开头: ${lines.firstOrNull()?.take(60)}")
            println("   结尾: ${lines.lastOrNull()?.take(60)}")
            // 估算 App 分页：约 22 字/行 × 每页约 18 行（手机）≈ 400 字/页
            println("[估算] 手机一屏约400字 => 约需 ${(sb.length + 399) / 400} 页")
        } catch (e: Exception) {
            println("   !! 异常: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    @Test
    fun daoGuiYiXian_fullPipeline() {
        sources.forEach { dumpSource(it) }
    }
}
