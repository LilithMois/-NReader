package com.pure.reader.source

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.pure.reader.data.BookSource

/**
 * 兼容 binbyu/Reader（Reader.exe）的书源 JSON 格式（.bs_bak.json / bs.json）
 * 字段：title, host, query_url(%s), query_method, query_charset(1=UTF-8,2=GBK),
 *       chapter_title_xpath, chapter_url_xpath, content_xpath ...
 * XPath 规则尽力转换成 CSS 选择器；转换失败则回退启发式推断。
 */
object LegacySourceImporter {

    private val gson = Gson()

    data class ImportResult(val ok: Boolean, val message: String, val sources: List<BookSource> = emptyList())

    /** 输入可以是 JSON 文本，也可以是返回 JSON 的 http(s) URL */
    fun import(input: String): ImportResult {
        val text = try {
            val t = input.trim()
            if (t.startsWith("{") || t.startsWith("[")) t
            else WebFetcher.get(t).html.trim()
        } catch (e: Exception) {
            return ImportResult(false, "获取书源文件失败：${e.message}")
        }
        return parse(text)
    }

    fun parse(text: String): ImportResult {
        return try {
            val root = JsonParser.parseString(text)
            val arr = when {
                root.isJsonObject && root.asJsonObject.has("book_sources") ->
                    root.asJsonObject.getAsJsonArray("book_sources")
                root.isJsonArray -> root.asJsonArray
                else -> return ImportResult(false, "不是有效的书源文件：未找到 book_sources 数组")
            }
            val out = ArrayList<BookSource>()
            for (item in arr) {
                try {
                    val o = item.asJsonObject
                    // 兼容两种命名：snake_case（.bs_bak.json）与 camelCase（官方 bs.json）
                    fun str(vararg names: String): String? {
                        for (n in names) {
                            val v = o.get(n)?.takeIf { it.isJsonPrimitive }?.asString?.trim()
                            if (!v.isNullOrEmpty() && v != "null") return v
                        }
                        return null
                    }
                    val title = str("title") ?: continue
                    // 跳过官方文件里标注"有问题"的条目
                    if (title.contains("有问题") || title.contains("失效")) continue
                    val host = str("host") ?: ""
                    val queryUrl = str("query_url", "queryUrl")
                    val queryMethod = o.get("query_method")?.takeIf { it.isJsonPrimitive }?.asInt
                        ?: o.get("queryMethod")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
                    val queryCharset = o.get("query_charset")?.takeIf { it.isJsonPrimitive }?.asInt
                        ?: o.get("queryCharset")?.takeIf { it.isJsonPrimitive }?.asInt ?: 1
                    // POST 表单参数：queryParams 形如 "action=search&q=%s"；找出含 %s 的那个作为关键词参数名
                    val paramsRaw = str("query_params", "queryParams").orEmpty()
                    val pairs = paramsRaw.split("&").mapNotNull { kv ->
                        val i = kv.indexOf('=')
                        if (i > 0) kv.substring(0, i).trim() to kv.substring(i + 1).trim() else null
                    }
                    val keyParam = pairs.firstOrNull { it.second.contains("%s") }?.first
                    val postBody = pairs.filter { it.first != keyParam }
                        .joinToString("&") { "${it.first}=${it.second}" }.ifEmpty { null }
                    val chapterXpath = str("chapter_title_xpath", "chapterTitleXpath")
                        ?: str("chapter_url_xpath", "chapterUrlXpath")
                    val contentXpath = str("content_xpath", "contentXpath")

                    val id = try { java.net.URL(host).host } catch (e: Exception) {
                        host.removePrefix("https://").removePrefix("http://").substringBefore('/')
                    }.ifEmpty { title }

                    out.add(BookSource(
                        id = id,
                        name = title,
                        homeUrl = host,
                        searchUrlTemplate = if (queryMethod == 1) queryUrl
                            else queryUrl?.replace("%s", "{key}"),
                        searchMethod = if (queryMethod == 1) "POST" else "GET",
                        searchParamName = if (queryMethod == 1) keyParam else null,
                        searchPostBody = if (queryMethod == 1) postBody else null,
                        queryCharset = if (queryCharset == 2) "GBK" else "UTF-8",
                        chapterSelector = xpathToCss(chapterXpath),
                        contentSelector = xpathToCss(contentXpath)
                    ))
                } catch (e: Exception) { /* 跳过坏条目 */ }
            }
            if (out.isEmpty()) ImportResult(false, "书源文件中没有可用条目")
            else ImportResult(true, "成功导入 ${out.size} 个书源", out)
        } catch (e: Exception) {
            ImportResult(false, "书源文件解析失败：${e.message}")
        }
    }

    /**
     * 常见 XPath 转 CSS（尽力而为），示例（均省略开头的双斜杠路径前缀）：
     *  (任意位置)[@id="content"]            → "#content"
     *  div[@class='listmain']/dl/dd/a      → ".listmain dl dd"
     *  (任意位置)[@class="bookname"]/a/@href → ".bookname"
     *  /html/body/div[3]/...               → null（回退启发式）
     */
    fun xpathToCss(xpath: String?): String? {
        if (xpath.isNullOrBlank()) return null
        // 多候选规则（" | " 分隔）取第一个可转换的
        if (xpath.contains("|")) {
            for (alt in xpath.split("|")) {
                val css = xpathToCss(alt.trim())
                if (css != null) return css
            }
            return null
        }
        if (xpath.isNullOrBlank()) return null
        var x = xpath.trim()
        if (x.endsWith("/text()")) x = x.removeSuffix("/text()")
        val hrefIdx = x.lastIndexOf("/@href")
        if (hrefIdx >= 0) x = x.substring(0, hrefIdx)
        if (Regex("/[aA]$").containsMatchIn(x)) x = x.replace(Regex("/[aA]$"), "")
        if (!x.startsWith("//")) return null
        val parts = x.substring(2).split('/').filter { it.isNotBlank() }
        val css = StringBuilder()
        for (seg in parts) {
            val id = Regex("@id=[\"']([^\"']+)[\"']").find(seg)?.groupValues?.get(1)
            val cls = Regex("@class=[\"']([^\"']+)[\"']").find(seg)?.groupValues?.get(1)
            when {
                id != null -> css.append('#').append(id).append(' ')
                cls != null -> {
                    val tag = seg.substringBefore('[')
                    if (tag.isNotEmpty() && tag != "*") css.append(tag)
                    css.append('.').append(cls.trim().split(' ').first()).append(' ')
                }
                seg == "*" || seg.isEmpty() -> {}
                seg.matches(Regex("[a-zA-Z][a-zA-Z0-9]*")) -> css.append(seg).append(' ')
                else -> return null   // 含位置索引或复杂谓词，无法可靠转换
            }
        }
        return css.toString().trim().ifEmpty { null }
    }
}
