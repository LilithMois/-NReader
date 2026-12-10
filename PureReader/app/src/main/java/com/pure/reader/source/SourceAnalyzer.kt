package com.pure.reader.source

import com.pure.reader.data.AnalyzeResult
import com.pure.reader.data.BookSource
import com.pure.reader.data.Chapter
import com.pure.reader.data.SearchHit
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URL

/**
 * 书源自动推断引擎：
 * 贴入任意小说站链接（主页 / 搜索页 / 书籍详情页），自动分析出
 * 搜索入口、章节列表、正文容器，无需手写任何解析规则。
 */
object SourceAnalyzer {

    private val CHAPTER_HREF = Regex("(\\d+[_/]?\\d*\\.html|/\\d+/|\\d+_\\d+|read_\\d+|\\d+\\.html)", RegexOption.IGNORE_CASE)
    private val SITE_NAME_NOISE = Regex("(?i)(无弹窗|最新章节|小说网|笔趣|全文|免费阅读|txt下载|阅读网|-|_|\\|)")

    // ---------- 入口 ----------

    /** 分析贴入的链接。testKeyword 用于验证搜索是否真的能搜到书。 */
    fun analyze(pastedUrl: String, testKeyword: String = "凡人修仙传"): AnalyzeResult {
        val url = normalizeUrl(pastedUrl) ?: return AnalyzeResult(false, "链接格式不正确，请以 http:// 或 https:// 开头")
        return try {
            val fetched = WebFetcher.get(url)
            val doc = Jsoup.parse(fetched.html, fetched.finalUrl)

            // 0) 单章正文页检测：有正文容器且有 上一章/下一章/目录 导航 →
            //    跟随“目录/章节列表”链接跳到书籍详情页再分析
            val catalogUrl = if (isChapterPage(doc)) findCatalogLink(doc, fetched.finalUrl) else null
            if (catalogUrl != null && !samePage(catalogUrl, fetched.finalUrl)) {
                val cf = WebFetcher.get(catalogUrl)
                val cdoc = Jsoup.parse(cf.html, cf.finalUrl)
                val c2 = findChapterCluster(cdoc)
                if (c2 != null && c2.second.size >= 8) {
                    return analyzeBookPage(cf.finalUrl, cdoc, c2)
                }
            }

            // 1) 判断是否是书籍详情页（含大量章节锚点，且锚点集中在同一目录）
            val cluster = findChapterCluster(doc)
            if (cluster != null && cluster.second.size >= 8 && isLikelyBookPage(fetched.finalUrl, cluster)) {
                return analyzeBookPage(fetched.finalUrl, doc, cluster)
            }
            // 2) 否则当作站点主页/搜索页来推书源
            analyzeSite(doc, fetched.finalUrl, fetched.charset, testKeyword)
        } catch (e: Exception) {
            AnalyzeResult(false, "分析失败：${e.message ?: e.javaClass.simpleName}（请检查网络或链接是否可访问）")
        }
    }

    /**
     * 区分书籍详情页与站点主页的推荐列表：
     * 真章节列表的链接几乎都集中在同一目录（如 /read/506/112488xxx.html），
     * 主页推荐书的"最新章节"链接分散在各书的目录下。
     */
    private fun isLikelyBookPage(url: String, cluster: Pair<Element, List<Chapter>>): Boolean {
        val anchors = cluster.first.select("a[href]")
            .map { it.absUrl("href") }
            .filter { it.isNotBlank() && Regex("\\d").containsMatchIn(it) }
        if (anchors.size < 8) return false
        val domCount = anchors.map { it.substringBeforeLast('/') }
            .groupingBy { it }.eachCount()
            .maxByOrNull { it.value }?.value ?: 0
        val domFrac = domCount.toDouble() / anchors.size
        if (domFrac < 0.7) return false   // 链接分散 = 推荐列表
        // 根路径（站点主页）要求更高的聚合度，避免首页推荐书单误判
        val path = try { java.net.URL(url).path ?: "" } catch (e: Exception) { "" }
        return !(path == "/" || path.isEmpty()) || domFrac >= 0.95
    }

    /** 单章页特征：有正文容器（>200字、少链接）且带 上一章/下一章/目录 导航 */
    private fun isChapterPage(doc: Document): Boolean {
        val hasContent = findContentElement(doc) != null
        val navWords = listOf("上一章", "下一章", "上一页章节", "返回目录", "章节目录", "章节列表", "目录")
        val hasNav = doc.select("a[href]").any { a ->
            val t = a.text().trim()
            navWords.any { w -> t == w || (w.length > 2 && t.contains(w)) }
        }
        return hasContent && hasNav
    }

    /** 找“目录/章节列表”链接（跳到书籍详情页） */
    private fun findCatalogLink(doc: Document, pageUrl: String): String? {
        val words = listOf("目录", "章节列表", "章节目录", "书页", "全部章节", "查看目录")
        var fallback: String? = null
        for (a in doc.select("a[href]")) {
            val t = a.text().trim()
            if (words.none { w -> t.contains(w) && t.length <= 15 }) continue
            val href = a.absUrl("href")
            if (href.isEmpty() || href.contains("javascript")) continue
            if (samePage(href, pageUrl)) continue
            if (t.length <= 8) return href          // 明确的短“目录”链接优先
            if (fallback == null) fallback = href   // 长文字兜底
        }
        return fallback
    }

    /** 忽略尾部斜杠与协议差异的 URL 相等判断 */
    private fun samePage(a: String, b: String): Boolean {
        val n = { s: String -> s.substringAfter("//").trimEnd('/') }
        return n(a) == n(b)
    }

    private fun normalizeUrl(input: String): String? {
        val s = input.trim()
        if (s.isEmpty()) return null
        return if (s.startsWith("http://") || s.startsWith("https://")) s
        else if (s.contains(".") && !s.contains(" ")) "https://$s" else null
    }

    // ---------- 站点级分析 ----------

    private fun analyzeSite(doc: Document, url: String, charset: String, testKeyword: String): AnalyzeResult {
        val base = URL(url)
        val homeUrl = "${base.protocol}://${base.host}"

        // 尝试从页面搜索表单推断搜索入口
        val form = detectSearchForm(doc, url)
        var candidate: Pair<String, BookSource>? = null
        if (form != null) {
            val (searchUrl, src) = buildSearchFromForm(form, homeUrl, charset, doc.title())
            // 验证搜索（排除 JS 渲染表单 / 404 假命中）
            if (validateSearch(src, testKeyword)) {
                return AnalyzeResult(
                    ok = true,
                    message = "识别成功：${src.name}",
                    source = src,
                    sampleHits = trySearch(src, testKeyword)
                )
            }
            candidate = Pair(searchUrl, src)
        }
        // 表单不可用，尝试常见搜索端点
        for (path in COMMON_SEARCH_PATHS) {
            val tpl = homeUrl + path
            val src = BookSource(
                id = base.host,
                name = guessSiteName(doc.title(), base.host),
                homeUrl = homeUrl,
                searchUrlTemplate = tpl,
                queryCharset = charset
            )
            if (validateSearch(src, testKeyword)) {
                return AnalyzeResult(
                    ok = true,
                    message = "识别成功：${src.name}",
                    source = src,
                    sampleHits = trySearch(src, testKeyword)
                )
            }
        }
        return if (candidate != null) AnalyzeResult(
            false,
            "找到站内搜索表单，但站内搜索不可用（该站点的搜索功能可能已失效）。\n" +
                    "如果知道书籍页链接（如 …/read/506/ 或 …/book/123/），可以直接贴入加入书架。"
        ) else AnalyzeResult(
            false,
            "未能识别可用的搜索入口（该站点的搜索功能可能已失效）。\n" +
                    "如果知道书籍页链接（如 …/read/506/ 或 …/book/123/），可以直接贴入加入书架。"
        )
    }

    private val COMMON_SEARCH_PATHS = listOf(
        "/search.php?keyword={key}",
        "/search.html?searchkey={key}",
        "/search.php?q={key}",
        "/search.php?searchkey={key}",
        "/search.php?searchtype=articlename&searchkey={key}",
        "/modules/article/search.php?searchkey={key}",
        "/ar.php?keyWord={key}",
        "/s.php?q={key}",
        "/so.php?q={key}",
        "/so.html?searchkey={key}",
        "/search?key={key}",
        "/search?q={key}",
        "/search.html?searchtype=articlename&searchkey={key}",
        "/api/search?q={key}",
        "/ss.php?key={key}",
        "/hkds.php?q={key}",
        "/sou/{key}",
        "/searchbook.php?key={key}"
    )

    /**
     * 验证一个搜索端点是否真实可用：
     * 1) 用测试词能搜到 ≥2 个含关键词的结果；
     * 2) 换另一个关键词后页面内容不同——404 页/静态页对任何关键词返回相同内容，
     *    真实搜索页的结果集会随关键词变化，借此排除假命中。
     */
    private fun validateSearch(src: BookSource, testKeyword: String): Boolean {
        val page1 = fetchSearchPage(src, testKeyword) ?: return false
        val doc1 = Jsoup.parse(page1.html, page1.finalUrl)
        val hits = parseSearchResults(doc1, testKeyword, src)
        if (hits.count { it.title.contains(testKeyword) } < 2) return false
        val page2 = fetchSearchPage(src, "斗破苍穹") ?: return false
        return normalizeForCompare(page1.html) != normalizeForCompare(page2.html)
    }

    /** 页面内容归一化：去空白，用于比较两个关键词的结果页是否相同 */
    private fun normalizeForCompare(html: String): String =
        html.replace(Regex("\\s+"), "").lowercase().let { s ->
            // 剔除关键词本身，避免仅替换了关键词文本造成的“假差异”
            s.replace("斗破苍穹", "").replace("凡人修仙传", "")
        }

    // ---------- 书籍详情页分析 ----------

    private fun analyzeBookPage(url: String, doc: Document, cluster: Pair<Element, List<Chapter>>): AnalyzeResult {
        val base = URL(url)
        val host = base.host
        val homeUrl = "${base.protocol}://${base.host}"

        // 从同一 host 的主页推断搜索入口（详情页通常没有搜索表单）
        val source = inferSourceFromHome(homeUrl, host)

        val title = guessBookTitle(doc)
        val author = guessAuthor(doc)
        val chapters = cluster.second

        return AnalyzeResult(
            ok = true,
            message = "识别到书籍《$title》（${author}），共 ${chapters.size} 章，所属站点：${source.name}",
            source = source,
            bookTitle = title,
            bookAuthor = author,
            detailUrl = url,
            chapters = chapters,
            coverUrl = guessDetailCover(doc)
        )
    }

    private fun inferSourceFromHome(homeUrl: String, host: String): BookSource {
        return try {
            val fetched = WebFetcher.get(homeUrl)
            val doc = Jsoup.parse(fetched.html, fetched.finalUrl)
            // 站点名优先取主页标题（书籍页标题会混入书名）
            val name = guessSiteName(doc.title(), host)
            val form = detectSearchForm(doc, fetched.finalUrl)
            if (form != null) {
                buildSearchFromForm(form, homeUrl, fetched.charset, name).second.copy(name = name)
            } else BookSource(
                id = host, name = name, homeUrl = homeUrl,
                searchUrlTemplate = homeUrl + COMMON_SEARCH_PATHS.first(), queryCharset = fetched.charset
            )
        } catch (e: Exception) {
            BookSource(id = host, name = guessSiteName("", host), homeUrl = homeUrl, queryCharset = "UTF-8")
        }
    }

    // ---------- 搜索表单发现 ----------

    data class SearchForm(
        val action: String,
        val method: String,
        val inputName: String,
        val hidden: Map<String, String>
    )

    fun detectSearchForm(doc: Document, pageUrl: String): SearchForm? {
        for (form in doc.select("form")) {
            val inputs = form.select("input")
            var textField: Element? = null
            for (inp in inputs) {
                val type = inp.attr("type").lowercase()
                val name = inp.attr("name").trim()
                if (name.isEmpty()) continue
                if (type.isEmpty() || type == "text" || type == "search") {
                    if (textField == null) textField = inp
                }
            }
            val tf = textField ?: continue
            val actionRaw = form.attr("action").trim()
            val action = when {
                actionRaw.isEmpty() -> pageUrl
                actionRaw.startsWith("http") -> actionRaw
                actionRaw.startsWith("//") -> "https:${actionRaw}"
                else -> {
                    try {
                        val abs = form.absUrl("action")
                        if (abs.isNotEmpty()) abs
                        else URL(URL(pageUrl), actionRaw).toString()
                    } catch (e: Exception) { continue }
                }
            }
            val method = form.attr("method").trim().uppercase().ifEmpty { "GET" }
            val hidden = mutableMapOf<String, String>()
            for (inp in inputs) {
                if (inp.attr("type").lowercase() == "hidden" && inp.attr("name").isNotEmpty()) {
                    hidden[inp.attr("name")] = inp.attr("value")
                }
            }
            return SearchForm(action, method, tf.attr("name"), hidden)
        }
        return null
    }

    private fun buildSearchFromForm(form: SearchForm, homeUrl: String, charset: String, title: String): Pair<String, BookSource> {
        val host = try { URL(form.action).host } catch (e: Exception) { homeUrl.substringAfter("//") }
        val qs = "?${form.inputName}={key}" + form.hidden.entries.joinToString("") { "&${it.key}=${it.value}" }
        val tpl = if (form.action.contains("?")) form.action + "&${form.inputName}={key}" else form.action + qs
        val src = BookSource(
            id = host,
            name = guessSiteName(title, host),
            homeUrl = homeUrl,
            searchUrlTemplate = tpl,
            searchMethod = form.method,
            searchParamName = form.inputName,
            searchPostBody = if (form.method == "POST") form.hidden.entries.joinToString("&") { "${it.key}=${it.value}" } else null,
            extraParams = form.hidden,
            queryCharset = charset
        )
        return Pair(tpl, src)
    }

    // ---------- 搜索执行与结果解析 ----------

    fun trySearch(source: BookSource, keyword: String): List<SearchHit> {
        val fetched = fetchSearchPage(source, keyword) ?: return emptyList()
        if (source.sourceType == "legado" && source.rules.searchList != null) {
            return LegadoRuleEngine.parseSearch(fetched.html, source, keyword)
        }
        return parseSearchResults(Jsoup.parse(fetched.html, fetched.finalUrl), keyword, source)
    }

    /** 抓搜索结果页（GET 模板 / POST 表单统一入口），失败返回 null */
    private fun fetchSearchPage(source: BookSource, keyword: String): WebFetcher.Fetched? {
        val tpl = source.searchUrlTemplate ?: return null
        val url = tpl.replace("{key}", WebFetcher.encodeQuery(keyword, source.queryCharset))
            .replace("%s", WebFetcher.encodeQuery(keyword, source.queryCharset))
        return try {
            if (source.searchMethod == "POST") {
                val params = mutableMapOf<String, String>()
                source.searchParamName?.let { params[it] = keyword }
                source.searchPostBody?.let {
                    it.split("&").forEach { kv ->
                        val i = kv.indexOf('=')
                        if (i > 0) params[kv.substring(0, i)] = kv.substring(i + 1)
                    }
                }
                WebFetcher.postForm(tpl.substringBefore("{key}").ifEmpty { url }.trimEnd('?'), params)
            } else WebFetcher.get(url)
        } catch (e: Exception) {
            null
        }
    }

    /** 从搜索结果行文本里猜测章节数，如“共 1234 章”“1234章”“连载至第1200章”“已完结 678 章” */
    private val CH_COUNT = Regex("(?:共|总计|全书|已连载|连载至|更新至|已更)[\\s:：]*([0-9]{1,6})\\s*章")
    private val CH_COUNT_ALT = Regex("(?<![第0-9])([0-9]{2,6})\\s*章")

    private fun guessChapterCount(context: String): Int {
        CH_COUNT.find(context)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        CH_COUNT_ALT.find(context)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return -1
    }

    // ---------- 封面提取 ----------

    /** 明显不是封面的图：站点 logo、图标、二维码、广告位、占位图等 */
    private val IMG_BAD = Regex(
        "logo|icon|avatar|header|qrcode|erweima|banner|advert|ad[_-]|loading|blank|spacer|placeholder|noimg|no_img|default",
        RegexOption.IGNORE_CASE
    )

    /** 把图片相对地址解析成绝对 URL（懒加载的 data-src 也要处理） */
    private fun resolveImg(base: Element, raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty() || s.startsWith("data:", true)) return null
        if (s.startsWith("http://", true) || s.startsWith("https://", true)) return s
        if (s.startsWith("//")) return "https:$s"
        val baseUri = base.baseUri().ifBlank { return null }
        return runCatching { java.net.URL(java.net.URL(baseUri), s).toString() }.getOrNull()
    }

    /** 在容器里挑最像封面的一张图（支持懒加载属性，过滤图标与广告小图） */
    private fun guessCoverUrl(container: Element?): String? {
        if (container == null) return null
        var firstOk: String? = null
        for (img in container.select("img")) {
            // 懒加载站点把真地址放在 data-* 里，src 常是占位图
            val raw = sequenceOf(
                img.attr("data-src"), img.attr("data-original"), img.attr("data-lazy-src"), img.attr("src")
            ).firstOrNull { it.isNotBlank() && !it.startsWith("data:", true) } ?: continue
            val w = img.attr("width").toIntOrNull() ?: 0
            val h = img.attr("height").toIntOrNull() ?: 0
            if (w in 1..39 || h in 1..39) continue          // 明确的小图标
            val abs = resolveImg(container, raw) ?: continue
            if (IMG_BAD.containsMatchIn(abs)) continue
            if (abs.substringBefore('?').endsWith(".svg", true)) continue
            // 命中 cover/book 关键词的更像封面，直接采用
            if (Regex("cover|book|novel", RegexOption.IGNORE_CASE).containsMatchIn(abs)) return abs
            if (firstOk == null) firstOk = abs
        }
        return firstOk
    }

    /** 列表类容器：到了这一层说明已越过单本书的行边界，不能再往上找封面 */
    private val LIST_TAGS = setOf("ul", "ol", "table", "tbody", "body", "html", "#root")

    /** 搜索结果每一行里找封面：向上最多 3 层，遇到列表容器立即停止，避免抓到邻行的图 */
    private fun coverOfRow(anchor: Element): String? {
        var p: Element? = anchor.parent()
        var hop = 0
        while (p != null && hop < 3) {
            if (p.tagName().lowercase() in LIST_TAGS) break
            val imgCount = p.select("img").size
            // 单行的图片通常就一两张；太多说明已经是整块列表，停
            if (imgCount in 1..5) guessCoverUrl(p)?.let { return it }
            p = p.parent()
            hop++
        }
        return null
    }

    /** 详情页封面：og:image 优先，其次常见封面容器 */
    private fun guessDetailCover(doc: Document): String? {
        doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }?.let { c ->
            resolveImg(doc, c)?.takeIf { it.startsWith("http") }?.let { return it }
        }
        val selectors = listOf(
            ".cover img", "#cover img", ".book-cover img", ".bookCover img",
            ".bookimg img", ".book-img img", ".pic img", ".book_pic img",
            "img[class*=cover]", "img[id*=cover]", "img[src*=cover]"
        )
        for (sel in selectors) {
            val img = doc.selectFirst(sel) ?: continue
            val raw = sequenceOf(img.attr("data-src"), img.attr("data-original"), img.attr("src"))
                .firstOrNull { it.isNotBlank() && !it.startsWith("data:", true) } ?: continue
            resolveImg(img, raw)?.takeIf { it.startsWith("http") }?.let { return it }
        }
        return null
    }

    /** 从搜索结果页找出书籍链接 */
    fun parseSearchResults(doc: Document, keyword: String, source: BookSource): List<SearchHit> {
        val hits = mutableListOf<SearchHit>()
        val seenTitles = mutableSetOf<String>()
        val seenUrls = mutableSetOf<String>()
        for (a in doc.select("a[href]")) {
            val text = a.text().trim()
            val href = a.absUrl("href")
            if (text.length < 2 || href.isEmpty()) continue
            if (href.contains("javascript")) continue
            val bookish = CHAPTER_HREF.containsMatchIn(href) ||
                    Regex("/(book|novel|xiaoshuo|shu|read|txt|bqg)/", RegexOption.IGNORE_CASE).containsMatchIn(href) ||
                    Regex("/\\d+\\.html?$", RegexOption.IGNORE_CASE).containsMatchIn(href) ||
                    Regex("/\\d+$").containsMatchIn(href)
            // 取锚点直接父容器的文本（搜索结果每行通常是一个 li/div/tr，含作者、章节数）；
            // 太短时再向上找一层，避免直接把整页文本当作上下文导致章节数误判。
            val p1 = a.parent()
            val context = when {
                p1 == null -> ""
                p1.text().length >= 6 -> p1.text()
                else -> p1.parent()?.text() ?: p1.text()
            }
            val author = Regex("作\\s*者[:：\\s]*([\\u4e00-\\u9fa5\\w]{1,20})").find(context)?.groupValues?.get(1) ?: ""
            val hasKeyword = text.contains(keyword)
            // 通过条件：命中关键词 OR（书籍链接 + 有作者）；放宽后每源可多出几本
            if (!hasKeyword && !(bookish && author.isNotEmpty())) continue
            if (!bookish && !hasKeyword) continue
            // 部分站点把书名+作者+简介全塞进 <a> 里：取首个短词作书名、次个短词作作者
            var t = text
            var au = author
            if (text.length > 18) {
                val parts = text.split(Regex("[\\s　]+")).filter { it.isNotBlank() }
                val candTitle = parts.firstOrNull { it.length in 2..20 } ?: text.take(20)
                if (candTitle.length <= 20 && (candTitle != text)) {
                    t = candTitle
                    if (au.isEmpty()) {
                        au = parts.getOrNull(1)?.takeIf { it.length in 2..12 } ?: ""
                    }
                }
            }
            t = cleanTitle(t)
            // 提取后再校验：过滤简介片段与导航词
            if (t.length < 2 || t.length > 26) continue
            if (t.contains('。') || t.contains('，') || t.contains('；')) continue
            if (t.contains("最新章节") || t.contains("全文阅读") || t.contains("点击进入")) continue
            // 同一 URL 只保留一条（晋江等站点同一书重复出现）
            if (!seenUrls.add(href)) continue
            // 同一书名跨详情 URL 去重由 ViewModel 统一处理，这里只过滤本站重复
            val key = t + href
            if (seenTitles.add(key)) {
                hits.add(
                    SearchHit(
                        t, au, href, source.id, source.name,
                        guessChapterCount(context), coverOfRow(a)
                    )
                )
            }
            if (hits.size >= 15) break
        }
        return hits
    }

    // ---------- 章节列表推断 ----------

    /**
     * 找包含最多章节锚点的容器。
     * 返回 (容器元素, 章节列表)，找不到返回 null。
     */
    fun findChapterCluster(doc: Document): Pair<Element, List<Chapter>>? {
        var best: Element? = null
        var bestCount = 0
        val seenContainers = HashSet<Element>()
        for (a in doc.select("a[href]")) {
            val href = a.attr("href")
            if (!CHAPTER_HREF.containsMatchIn(href) && !Regex("\\d+").containsMatchIn(href)) continue
            var p: Element? = a.parent()
            var hop = 0
            while (p != null && hop < 6) {
                if (seenContainers.add(p)) {
                    val count = p.select("a[href]").size
                    if (count > bestCount) {
                        best = p
                        bestCount = count
                    }
                }
                p = p.parent()
                hop++
            }
        }
        val container = best ?: return null
        if (bestCount < 8) return null
        val chapters = extractChapters(container)
        return if (chapters.size >= 8) Pair(container, chapters) else null
    }

    /** 提取并清洗章节列表 */
    fun extractChapters(container: Element): List<Chapter> {
        // 第一遍：收集所有候选链接
        data class Cand(val title: String, val href: String, val dir: String)
        val cands = mutableListOf<Cand>()
        for (a in container.select("a[href]")) {
            val title = a.text().trim()
            val href = a.absUrl("href")
            if (title.isEmpty() || href.isEmpty()) continue
            if (href.startsWith("javascript") || href.startsWith("mailto")) continue
            if (!Regex("\\d").containsMatchIn(href)) continue
            if (title.length > 60) continue
            if (SKIP_TITLES.any { title.contains(it) }) continue
            val dir = href.substringBeforeLast('/')
            cands.add(Cand(title, href, dir))
        }
        if (cands.isEmpty()) return emptyList()
        // 第二遍：同一本书的章节链接集中在同一目录（或按卷分几个子目录），
        // 保留覆盖面最大的目录前缀组，剔除“推荐其他书 / 返回 / 首页 / 外站”等垃圾链接。
        // 若最大目录组覆盖不足（如按卷分目录），逐级上溯父目录重新分组。
        fun parentDir(d: String): String {
            val schemeEnd = d.indexOf("://")
            if (schemeEnd < 0) return d
            val hostAndPath = d.substring(schemeEnd + 3)
            if (!hostAndPath.contains('/')) return d   // 已到主机根
            return d.substring(0, schemeEnd + 3) + hostAndPath.substringBeforeLast('/')
        }
        var keys = cands.map { it.dir }
        var prefix: String? = null
        for (level in 0 until 4) {
            val groups = keys.groupingBy { it }.eachCount()
            val (best, count) = groups.maxByOrNull { it.value }?.let { it.key to it.value } ?: break
            if (count >= 5 && count * 10 >= cands.size * 6) { prefix = best; break }
            val next = keys.map { parentDir(it) }
            if (next.toSet() == keys.toSet()) break
            keys = next
        }
        var list: List<Cand> = cands
        if (prefix != null) list = cands.filter { it.dir.startsWith(prefix) }
        // 同名章保留最后一次出现（很多站前面会先放“最新章节”预览），
        // 且按最后一次出现的位置排序——否则预览区的最新章会占住目录头部
        val lastPos = HashMap<String, Int>()
        val ordered = LinkedHashMap<String, Chapter>()
        list.forEachIndexed { i, c ->
            lastPos[c.title] = i
            ordered[c.title] = Chapter(c.title, c.href)
        }
        val final = ordered.entries.sortedBy { lastPos[it.key]!! }.map { it.value }
        // 倒序目录检测：优先用 URL 里的章节序号（比标题更可靠）
        return detectAndFixOrder(final)
    }

    private val SKIP_TITLES = listOf(
        "加入书签", "返回顶部", "下一页", "上一页", "书页", "推荐", "报错", "书架",
        "返回", "首页", "目录页", "开始阅读", "点击进入", "查看全部", "查看完整"
    )

    private fun detectAndFixOrder(list: List<Chapter>): List<Chapter> {
        if (list.size < 12) return list
        // 方案0：URL 末段序号覆盖率很高且整体递增/递减占绝对优势时，直接按序号稳定排序
        // ——既能修正倒序目录，也能把“关于番外”这类 URL 序号离群的公告项归位
        val urlNums = list.map { ch -> urlNum(ch.url) }
        if (urlNums.none { it == null } && urlNums.size >= 12) {
            val nums = urlNums.map { it!! }
            val pairs = nums.size - 1
            val asc = nums.zipWithNext().count { (a, b) -> b > a }
            val desc = nums.zipWithNext().count { (a, b) -> b < a }
            if (asc * 10 >= pairs * 9) return list.sortedBy { urlNum(it.url) }
            // DOM 里整体倒序（新章在前）同样反转为升序的阅读顺序
            if (desc * 10 >= pairs * 9) return list.sortedBy { urlNum(it.url) }
        }
        // 方案1：标题“第x章”序号判断倒序
        val numPat = Regex("第\\s*([0-9零一二三四五六七八九十百千万两]+)\\s*[章回节]")
        val titleNums = list.mapNotNull { ch ->
            numPat.find(ch.title)?.let { m -> tryCNNumber(m.groupValues[1]) ?: m.groupValues[1].toLongOrNull() }
        }
        if (titleNums.size >= list.size / 2) {
            val asc = titleNums.zipWithNext().count { (a, b) -> b > a }
            val desc = titleNums.zipWithNext().count { (a, b) -> b < a }
            if (desc > asc) return list.reversed()
        }
        return list
    }

    private fun urlNum(url: String): Long? =
        Regex("(\\d+)\\D*$").find(url.substringBeforeLast('.'))?.groupValues?.get(1)?.toLongOrNull()

    private fun tryCNNumber(s: String): Long? {
        // 中文数字转阿拉伯（支持到万级，够用于章节号）
        val digits = mapOf('零' to 0L, '一' to 1L, '二' to 2L, '两' to 2L, '三' to 3L, '四' to 4L,
            '五' to 5L, '六' to 6L, '七' to 7L, '八' to 8L, '九' to 9L)
        if (s.all { it.isDigit() }) return s.toLongOrNull()
        var result = 0L
        var section = 0L
        var current = 0L
        for (c in s) {
            when (c) {
                '千' -> { section += (if (current == 0L) 1 else current) * 1000; current = 0 }
                '百' -> { section += (if (current == 0L) 1 else current) * 100; current = 0 }
                '十' -> { section += (if (current == 0L) 1 else current) * 10; current = 0 }
                '万' -> { result += (section + current) * 10000; section = 0; current = 0 }
                in digits -> current = current * 10 + digits[c]!!
                else -> return null
            }
        }
        return result + section + current
    }

    // ---------- 正文推断 ----------

    private val CONTENT_SELECTORS = listOf(
        "#content", "#chaptercontent", "#booktxt", "#BookText", "#txt", "#nr1", "#nr",
        "#contenttxt", "#htmlContent", ".showtxt", ".readcontent", ".content", ".read-content",
        ".panel-body", "#articleContent", "#nr_txt", ".txtnav", "#cont", ".txt"
    )

    /** 推断正文容器 */
    fun findContentElement(doc: Document): Element? {
        // 1) 常见 id/class 命中
        for (sel in CONTENT_SELECTORS) {
            val el = doc.selectFirst(sel)
            if (el != null && el.text().length > 200 && el.select("a").size < 15) return el
        }
        // 2) 最大文本深度优先
        var best: Element? = null
        var bestScore = 0L
        for (el in doc.select("div,article,section,td,p")) {
            val len = el.text().length.toLong()
            if (len < 200) continue
            val linkNoise = el.select("a[href]").size
            if (linkNoise > 15) continue
            // 越深层越可信（顶层容器会把导航文字都算进去）
            val depth = depthOf(el)
            val score = len * (1 + depth / 10)
            if (score > bestScore) { bestScore = score; best = el }
        }
        return best
    }

    private fun depthOf(el: Element): Int {
        var d = 0
        var p = el.parent()
        while (p != null) { d++; p = p.parent() }
        return d
    }

    // ---------- 命名 ----------

    fun guessSiteName(title: String, host: String): String {
        var t = title.trim().ifEmpty { host }
        // 站点 <title> 常是 “xxx小说网 - 无弹窗 - 最新章节”，取首个有意义词
        for (sep in listOf(" - ", "_", "｜", "|", "，", ",")) {
            if (t.contains(sep)) {
                val parts = t.split(sep).map { it.trim() }.filter { it.length >= 2 }
                if (parts.isNotEmpty()) { t = parts.first(); break }
            }
        }
        t = t.replace(SITE_NAME_NOISE, "")
        return t.trim().ifEmpty { host }
    }

    fun guessBookTitle(doc: Document): String {
        // 优先 og:title / h1 / title，并剔除混入的“作者：xxx”与站点后缀
        val og = doc.selectFirst("meta[property=og:title]")?.attr("content")
        var raw = og?.trim().takeIf { !it.isNullOrEmpty() }
            ?: doc.selectFirst("h1")?.text()?.trim().takeIf { !it.isNullOrEmpty() && it.length < 50 }
            ?: doc.title().trim()
        raw = raw.replace(Regex("作\\s*者[:：].*$"), "").trim()
        return cleanTitle(raw)
    }

    private val AUTHOR_BLACKLIST = setOf(
        "搜索", "新书入库", "注册", "登录", "书架", "排行", "推荐", "收藏", "更新",
        "阅读", "下载", "全本", "小说网", "在线", "最新章节"
    )

    fun guessAuthor(doc: Document): String {
        doc.selectFirst("meta[property=og:novel:author]")?.attr("content")?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 20 }?.let { return it }
        val whole = doc.body().text()
        val ms = Regex("作\\s*者[:：\\s]{0,3}([\\u4e00-\\u9fa5A-Za-z0-9]{1,20})").findAll(whole)
        for (m in ms) {
            val a = m.groupValues[1].trim()
            if (a.isNotEmpty() && a !in AUTHOR_BLACKLIST) return a
        }
        return "未知"
    }

    fun cleanTitle(t: String): String {
        // “第12章 xxx - 笔趣阁” 这种去掉站点尾巴
        val cut = t.replace(SITE_NAME_NOISE, " ").trim()
        return cut.ifEmpty { t }
    }
}
