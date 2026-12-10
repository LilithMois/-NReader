package com.pure.reader.source

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pure.reader.data.BookSource
import com.pure.reader.data.Chapter
import com.pure.reader.data.SourceRules
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URL
import java.net.URLEncoder

/**
 * 开源阅读（Legado）书源规则子集解析器。
 * 支持三类规则写法（以明确前缀或特征区分）：
 *   CSS:<selector> / 直接 CSS 选择器（含 a@href、@text 取属性）
 *   JSON:$.path[*].field / 直接以 $ 开头的 JSONPath 子集
 *   REGEX:<pattern>@<group>
 * 不支持 Legado 的 {{js}} 脚本与复杂 @@ 替换，遇到时尽量取可解析部分。
 */
object LegadoRuleEngine {

    private val gson = Gson()

    /** 把 {{bookSourceUrl}} / {{key}} 占位符替换成 App 通用模板 */
    fun normalizeTemplate(raw: String?, source: BookSource): String? {
        if (raw.isNullOrBlank()) return null
        var t = raw.trim()
        t = t.replace("{{bookSourceUrl}}", source.homeUrl)
            .replace("{{bookSourceUrl}}", source.homeUrl.trimEnd('/'))
            .replace("{{key}}", "{key}")
            .replace("%s", "{key}")
        if (!t.startsWith("http", true) && !t.startsWith("/")) return null
        if (!t.contains("{key}")) {
            t += (if (t.contains("?")) "&" else "?") + "keyword={key}"
        }
        return t
    }

    /** 规则拆成 (前缀, 表达式)；默认按 CSS 处理 */
    private fun split(rule: String?): Pair<String, String>? {
        val r = rule?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            r.startsWith("JSON:", true) -> "JSON" to r.substring(5).trim()
            r.startsWith("REGEX:", true) -> "REGEX" to r.substring(6).trim()
            r.startsWith("CSS:", true) -> "CSS" to r.substring(4).trim()
            r.startsWith("$") -> "JSON" to r
            else -> "CSS" to r
        }
    }

    /** JSONPath 子集：$ / .field / ['field'] / [n] / [*] / ..field */
    private fun jsonPath(root: JsonElement, path: String): List<JsonElement> {
        if (path == "$" || path.isEmpty()) return listOf(root)
        var p = path.removePrefix("$")
        var current = listOf(root)
        while (p.isNotEmpty()) {
            when {
                p.startsWith("..") -> {
                    val field = p.substring(2).substringBefore('.').substringBefore('[')
                    current = current.flatMap { recursiveField(it, field) }
                    p = p.substring(2 + field.length)
                }
                p.startsWith(".") -> {
                    val field = p.substring(1).substringBefore('.').substringBefore('[')
                    current = current.mapNotNull { objField(it, field) }
                    p = p.substring(1 + field.length)
                }
                p.startsWith("[") -> {
                    val end = p.indexOf(']')
                    if (end < 0) break
                    val token = p.substring(1, end).trim().trim('\'', '"')
                    current = if (token == "*") current.flatMap { asElements(it) }
                    else token.toIntOrNull()?.let { idx -> current.mapNotNull { asElements(it).getOrNull(idx) } }
                        ?: current.mapNotNull { objField(it, token) }
                    p = p.substring(end + 1)
                }
                else -> break
            }
        }
        return current
    }

    private fun asElements(e: JsonElement): List<JsonElement> =
        if (e.isJsonArray) e.asJsonArray.toList() else listOf(e)

    private fun objField(e: JsonElement, field: String): JsonElement? =
        if (e.isJsonObject) e.asJsonObject.get(field) else null

    private fun recursiveField(e: JsonElement, field: String): List<JsonElement> {
        val out = mutableListOf<JsonElement>()
        fun walk(x: JsonElement) {
            if (x.isJsonObject) {
                x.asJsonObject.get(field)?.let { out += it }
                x.asJsonObject.entrySet().forEach { walk(it.value) }
            } else if (x.isJsonArray) x.asJsonArray.forEach { walk(it) }
        }
        walk(e)
        return out
    }

    private fun jsonStrings(root: JsonElement, rule: String): List<String> =
        jsonPath(root, rule).mapNotNull { e ->
            if (e.isJsonPrimitive) e.asString else if (e.isJsonNull) null else e.toString()
        }.filter { it.isNotEmpty() }

    private fun regexStrings(input: String, expr: String): List<String> {
        val pattern = expr.substringBeforeLast('@')
        val group = expr.substringAfterLast('@').toIntOrNull() ?: 0
        return try {
            Regex(pattern).findAll(input).map { it.groupValues.getOrNull(group).orEmpty() }
                .filter { it.isNotEmpty() }.toList()
        } catch (e: Exception) { emptyList() }
    }

    /** 从 Element 按 CSS 规则取值：支持 "a@href" / "h3@text" / "@text" / "div.title" */
    fun cssText(el: Element, rule: String): String {
        if (rule == "@text" || rule == "text") return el.text().trim()
        if (rule == "@ownText" || rule == "ownText") return el.ownText().trim()
        if (rule == "@href" || rule == "href") return el.attr("href")
        val i = rule.lastIndexOf('@')
        if (i > 0) {
            val sel = rule.substring(0, i).trim()
            val attr = rule.substring(i + 1).trim()
            val target = if (sel.isEmpty()) el else el.selectFirst(sel) ?: return ""
            return when (attr) {
                "text", "ownText" -> target.text().trim()
                "href", "src" -> target.absUrl(attr).ifEmpty { target.attr(attr) }
                else -> target.attr(attr)
            }
        }
        return el.selectFirst(rule)?.text()?.trim() ?: ""
    }

    /** 从页面（HTML 或 JSON）按规则提取字符串列表 */
    fun stringsFromPage(raw: String, rule: String?): List<String> {
        val (kind, expr) = split(rule) ?: return emptyList()
        return when (kind) {
            "JSON" -> try {
                jsonStrings(JsonParser.parseString(raw), expr)
            } catch (e: Exception) { emptyList() }
            "REGEX" -> regexStrings(raw, expr)
            else -> try {
                val doc = Jsoup.parse(raw)
                doc.select(expr).map { it.text().trim() }.filter { it.isNotEmpty() }
            } catch (e: Exception) { emptyList() }
        }
    }

    /** 搜索结果：返回 (标题, 作者, 详情页 URL) */
    fun parseSearch(raw: String, source: BookSource, keyword: String): List<com.pure.reader.data.SearchHit> {
        val rules = source.rules
        val listRule = rules.searchList ?: return emptyList()
        val (kind, expr) = split(listRule) ?: return emptyList()
        val candidates = when (kind) {
            "JSON" -> try {
                jsonPath(JsonParser.parseString(raw), expr).mapNotNull { it.asJsonObjectOrNull() }
                    .map { Candidate(json = it) }
            } catch (e: Exception) { emptyList() }
            "REGEX" -> regexStrings(raw, expr).map { Candidate(text = it) }
            else -> try {
                Jsoup.parse(raw).select(expr).map { Candidate(el = it) }
            } catch (e: Exception) { emptyList() }
        }
        val out = mutableListOf<com.pure.reader.data.SearchHit>()
        for (c in candidates) {
            val title = c.value(rules.searchName)
            val url = c.url(rules.searchBookUrl)
            if (title.isBlank() || url.isBlank()) continue
            val author = c.value(rules.searchAuthor)
            if (keyword.isNotBlank() && !title.contains(keyword) && author.isBlank()) continue
            val cover = c.image(rules.searchCover).let { coverRaw ->
                when {
                    coverRaw.isBlank() -> null
                    coverRaw.startsWith("http", true) -> coverRaw
                    coverRaw.startsWith("//") -> "https:$coverRaw"
                    else -> runCatching {
                        java.net.URL(java.net.URL(source.homeUrl), coverRaw).toString()
                    }.getOrNull()
                }
            }
            out += com.pure.reader.data.SearchHit(
                title = SourceAnalyzer.cleanTitle(title.take(40)),
                author = author.take(24),
                detailUrl = url,
                sourceId = source.id,
                sourceName = source.name,
                coverUrl = cover
            )
            if (out.size >= 20) break
        }
        return out
    }

    private fun JsonElement.asJsonObjectOrNull(): JsonObject? = if (isJsonObject) asJsonObject else null

    private data class Candidate(val el: Element? = null, val json: JsonObject? = null, val text: String = "") {
        fun value(rule: String?): String {
            val r = rule ?: return ""
            val (kind, expr) = split(r) ?: return ""
            return when {
                kind == "JSON" && json != null -> jsonStrings(json, expr).firstOrNull().orEmpty()
                el != null -> cssText(el, r)
                else -> text
            }
        }

        fun url(rule: String?): String {
            val r = rule ?: return ""
            val (kind, expr) = split(r) ?: return ""
            return when {
                kind == "JSON" && json != null -> jsonStrings(json, expr).firstOrNull().orEmpty()
                el != null -> {
                    val i = r.lastIndexOf('@')
                    val target = if (i > 0) el.selectFirst(r.substring(0, i).trim()) ?: el else el.selectFirst(r) ?: el
                    target.absUrl("href").ifEmpty { target.attr("href") }
                }
                else -> text
            }
        }

        /** 取图片地址：支持 CSS `img@src` / `img@data-src` 这类规则，也兼容纯 img 选择器 */
        fun image(rule: String?): String {
            val r = rule ?: return ""
            val (kind, expr) = split(r) ?: return ""
            if (kind == "JSON" && json != null) {
                return jsonStrings(json, expr).firstOrNull().orEmpty()
            }
            val el0 = el ?: return ""
            val i = r.lastIndexOf('@')
            val sel = if (i > 0) r.substring(0, i).trim() else ""
            val attr = if (i > 0) r.substring(i + 1).trim() else "src"
            val target = if (sel.isEmpty()) el0 else (el0.selectFirst(sel) ?: return "")
            val raw = sequenceOf(attr, "data-src", "data-original", "src")
                .map { target.attr(it) }
                .firstOrNull { it.isNotBlank() && !it.startsWith("data:", true) } ?: return ""
            return target.absUrl(attr).ifEmpty { raw }
        }
    }

    /** 目录：返回 (章节名, 章节 URL) */
    fun parseChapters(raw: String, finalUrl: String, source: BookSource): List<Chapter> {
        val rules = source.rules
        val listRule = rules.chapterList ?: return emptyList()
        val (kind, expr) = split(listRule) ?: return emptyList()
        val candidates = when (kind) {
            "JSON" -> try {
                jsonPath(JsonParser.parseString(raw), expr).mapNotNull { it.asJsonObjectOrNull() }
                    .map { Candidate(json = it) }
            } catch (e: Exception) { emptyList() }
            else -> try {
                Jsoup.parse(raw).select(expr).map { Candidate(el = it) }
            } catch (e: Exception) { emptyList() }
        }
        val out = mutableListOf<Chapter>()
        for (c in candidates) {
            val title = c.value(rules.chapterName).ifBlank { "" }
            val url = c.url(rules.chapterUrl)
            if (title.isBlank() || url.isBlank()) continue
            val abs = try { URL(URL(finalUrl), url).toString() } catch (e: Exception) { url }
            out += Chapter(title.take(60), abs)
        }
        return out
    }

    /** 正文：CSS 选择器优先，JSON 字段/正则提取兜底 */
    fun parseContent(raw: String, source: BookSource): String? {
        val rule = source.rules.content ?: return null
        val (kind, expr) = split(rule) ?: return null
        return when (kind) {
            "JSON" -> stringsFromPage(raw, rule).joinToString("\n")
            "REGEX" -> regexStrings(raw, expr).joinToString("\n")
            else -> try {
                val el = Jsoup.parse(raw).selectFirst(expr) ?: return null
                SourceEngine.cleanContent(el)
            } catch (e: Exception) { null }
        }
    }

    fun encodeKey(keyword: String, charset: String = "UTF-8"): String =
        URLEncoder.encode(keyword, charset)
}
