package com.pure.reader.source

import com.pure.reader.data.BookSource
import com.pure.reader.data.Chapter
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * 使用推断出的书源规则（或纯启发式）抓取目录与正文
 */
object SourceEngine {

    private val AD_PHRASE = Regex(
        "(?i)(一秒记住|天才一秒|请记住本站|本站最新网址|最新章节！|章节错误|点此举报|方便阅读|无弹窗|推送指令|书友群|首发于|转载请注明|求收藏|求推荐票|求月票|本章未完|点击下一页继续|看看主站|记住网址|最快更新|下载APP|app阅读|lottery|sogou|baidu)"
    )
    private val AD_DOMAIN = Regex(
        "(?i)(www\\.|https?://|\\.com|\\.net|\\.cc|\\.org|\\.info|\\.xyz|\\.top|\\.vip)"
    )
    private val BLOCK_TAGS = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "li", "tr", "section", "article",
        "blockquote", "dd", "dt", "table", "ul", "ol", "pre"
    )

    /** 页脚导航行：“上一页目录下一章”、“热门推荐：加载中...”这类 */
    private val NAV_TOKENS = listOf(
        "上一页", "下一页", "上一章", "下一章", "目录", "首页", "书页", "返回", "加入书签",
        "推荐票", "热门推荐", "加载中", "上页", "下页", "返回书页", "章节目录", "正文卷", "章节列表"
    )
    private fun isNavLine(line: String): Boolean {
        if (line.length > 40) return false
        var s = line
        while (true) {
            val before = s
            for (t in NAV_TOKENS) s = s.replace(t, "")
            if (s == before) break
        }
        return s.all { it.code !in 0x4E00..0x9FFF && !Character.isLetterOrDigit(it) }
    }

    /** 正文清洗：按块级元素与 <br> 切行（节点遍历，可靠），过滤广告行 */
    fun cleanContent(el: Element): String {
        el.select("script,style,ins,iframe,noscript,embed,object").remove()
        // 移除明显的广告节点
        for (e in el.select("div,p,span,td")) {
            val t = e.ownText()
            if (t.isNotEmpty() && t.length < 80 && (AD_PHRASE.containsMatchIn(t) || AD_DOMAIN.containsMatchIn(t))) {
                e.remove()
            }
        }

        val sb = StringBuilder()
        fun walk(node: org.jsoup.nodes.Node) {
            when (node) {
                is org.jsoup.nodes.TextNode -> sb.append(node.text())
                is Element -> {
                    if (node.tagName() == "br") { sb.append('\n'); return }
                    if (node.tagName() == "img") { return }
                    val block = node.tagName() in BLOCK_TAGS
                    if (block) {
                        // 块级元素内部的行内文本先于子块输出
                        node.childNodes().forEach { walk(it) }
                        sb.append('\n')
                    } else {
                        node.childNodes().forEach { walk(it) }
                    }
                }
                else -> {}
            }
        }
        el.childNodes().forEach { walk(it) }

        val out = StringBuilder()
        var lastEmpty = true
        for (raw in sb.toString().split('\n')) {
            var line = raw.trim()
            if (line.isEmpty()) {
                if (!lastEmpty) { out.append('\n'); lastEmpty = true }
                continue
            }
            line = line.replace(Regex("\\s+"), "")
            if (line.isEmpty()) continue
            if (isNavLine(line)) continue
            // 广告行过滤：域名类放宽到 <100 字，话术类只删 <60 字的短行（避免误删正文对话）
            if (AD_DOMAIN.containsMatchIn(line) && line.length < 100) continue
            if (AD_PHRASE.containsMatchIn(line) && line.length < 60) continue
            // 纯符号/数字行丢弃
            if (line.none { it.code in 0x4E00..0x9FFF || it.code in 0x3400..0x4DBF }) {
                if (line.length < 20) continue
            }
            out.append(line).append('\n')
            lastEmpty = false
        }
        return out.toString().trim()
    }

    /** 获取章节目录（优先缓存，失败回退缓存） */
    fun getChapters(source: BookSource, detailUrl: String): List<Chapter> {
        val fetched = WebFetcher.get(detailUrl, referer = source.homeUrl)
        val doc = Jsoup.parse(fetched.html, fetched.finalUrl)
        // Legado 书源：按声明的目录规则解析
        if (source.sourceType == "legado" && source.rules.chapterList != null) {
            val chapters = LegadoRuleEngine.parseChapters(fetched.html, fetched.finalUrl, source)
            if (chapters.isNotEmpty()) return chapters
        }
        // 优先用分析阶段保存的 CSS 提示
        val hintSel = source.chapterSelector
        if (hintSel != null) {
            try {
                val el = doc.selectFirst(hintSel)
                if (el != null) {
                    val chapters = SourceAnalyzer.extractChapters(el)
                    if (chapters.size >= 8) return chapters
                }
            } catch (e: Exception) { /* fallback */ }
        }
        val cluster = SourceAnalyzer.findChapterCluster(doc)
            ?: throw Exception("未能解析章节列表（站点结构可能已变化）")
        return cluster.second
    }

    /**
     * 获取一章正文（自动处理“下一页”分页 + 广告清洗）。
     * cacheKey 为空表示由调用方自行管理缓存（阅读器现在按书分目录持久化已读章节）。
     */
    fun getChapterContent(source: BookSource, chapterUrl: String, cacheKey: String? = null): String {
        if (cacheKey != null) {
            try {
                com.pure.reader.data.Store.loadContent(cacheKey)?.let {
                    if (it.length >= 50) return it   // 过短的历史缓存视为脏数据，重新抓取
                }
            } catch (e: Exception) {}
        }
        val sb = StringBuilder()
        var url: String? = chapterUrl
        var page = 0
        while (url != null && page < 30) {
            val fetched = WebFetcher.get(url, referer = source.homeUrl)
            val doc = Jsoup.parse(fetched.html, fetched.finalUrl)
            try {
                sb.append(parseContentText(doc, source))
            } catch (e: Exception) {
                // 第一章页就失败 → 整章失败；后续分页失败 → 保留已抓到的内容
                if (sb.isEmpty()) throw e
                break
            }
            url = findNextPage(doc, fetched.finalUrl)
            page++
        }
        val text = sb.toString().ifEmpty { throw Exception("正文获取失败") }
        // 整章内容过短说明选错了容器（而不是分页小），报错让上层重试而不是展示垃圾页
        if (text.length < 150) throw Exception("正文解析失败（内容过短，站点可能已改版或需重新适配书源）")
        if (cacheKey != null && text.length >= 50) {
            try { com.pure.reader.data.Store.saveContent(cacheKey, text) } catch (e: Exception) {}
        }
        return text
    }

    private fun parseContentText(doc: org.jsoup.nodes.Document, source: BookSource): String {
        // Legado 书源：按声明的正文规则解析
        if (source.sourceType == "legado" && source.rules.content != null) {
            LegadoRuleEngine.parseContent(doc.toString(), source)?.let { text ->
                if (text.length >= 100) return text
            }
        }
        val hintSel = source.contentSelector
        var el: Element? = null
        if (hintSel != null) {
            try { el = doc.selectFirst(hintSel) } catch (e: Exception) {}
            if (el != null && el.text().length < 100) el = null
        }
        if (el == null) el = SourceAnalyzer.findContentElement(doc)
            ?: throw Exception("未能解析正文内容")
        return cleanContent(el)
    }

    /**
     * 下一页识别（仅限“同一章内部”的分页）：
     * 链接文字必须是 下一页/下页/next，且目标 URL 与当前页同属一个章节文件
     * （文件名去掉尾部 -N / _N / .html 后前缀相同）。这样绝不会把“下一章”
     * 或目录页误当成正文分页追进去。
     */
    private fun findNextPage(doc: org.jsoup.nodes.Document, currentUrl: String): String? {
        val curStem = urlStem(currentUrl)
        if (curStem.isEmpty()) return null
        for (a in doc.select("a[href]")) {
            val t = a.text().trim()
            if (t != "下一页" && t != "下一頁" && t != "下页" && t.lowercase() != "next") continue
            val href = a.absUrl("href")
            if (href.isEmpty() || href == currentUrl) continue
            // 必须同域名
            if (!href.contains(currentUrl.substringAfter("//").substringBefore("/"))) continue
            if (urlStem(href) == curStem) return href
        }
        return null
    }

    /** 取 URL 文件名主干：.../257540-2.html → 257540；.../123_3 → 123；带查询串也算同章 */
    private fun urlStem(url: String): String {
        var s = url.substringBefore('#').substringBefore('?')
        s = s.substringAfterLast('/')
        if (s.contains('.')) s = s.substringBeforeLast('.')
        return s.replace(Regex("[-_]\\d+$"), "")
    }

    private fun Char.codeIn0x4e00_0x9fff(): Boolean = this.code in 0x4e00..0x9fff
}
