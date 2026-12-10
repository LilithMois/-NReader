package com.pure.reader.source

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.pure.reader.data.BookSource
import com.pure.reader.data.SourceRules
import java.net.URL

/**
 * 开源阅读（Legado）书源 JSON 导入器。
 * 支持单条 / 数组 / {sources:[...]} / {bookSources:[...]} 四种包装。
 * 映射：bookSourceName/Url/Group/enabled、searchUrl、ruleSearch、ruleToc、ruleContent
 *  → 本 App 的 BookSource + SourceRules，由 LegadoRuleEngine 执行。
 */
object LegadoSourceImporter {

    data class ImportResult(val ok: Boolean, val message: String, val sources: List<BookSource> = emptyList())

    fun import(input: String): ImportResult {
        val text = try {
            val t = input.trim()
            if (t.startsWith("{") || t.startsWith("[")) t else WebFetcher.get(t).html.trim()
        } catch (e: Exception) {
            return ImportResult(false, "获取书源文件失败：${e.message}")
        }
        return parse(text)
    }

    fun parse(text: String): ImportResult {
        return try {
            val root = JsonParser.parseString(text)
        val arr: List<JsonElement> = when {
            root.isJsonArray -> root.asJsonArray.toList()
            root.isJsonObject && root.asJsonObject.has("sources") -> root.asJsonObject.getAsJsonArray("sources").toList()
            root.isJsonObject && root.asJsonObject.has("bookSources") -> root.asJsonObject.getAsJsonArray("bookSources").toList()
            root.isJsonObject && (root.asJsonObject.has("bookSourceName") || root.asJsonObject.has("ruleSearch")) -> listOf(root)
            else -> return ImportResult(false, "不是 Legado 书源：未找到书源数组或 bookSourceName 字段")
        }
        val out = mutableListOf<BookSource>()
        for (item in arr) {
            try {
                val o = item.asJsonObject
                val name = str(o, "bookSourceName", "name") ?: continue
                val home = str(o, "bookSourceUrl", "bookSourceHost", "homeUrl") ?: continue
                val host = try { URL(home).host } catch (e: Exception) {
                    home.removePrefix("https://").removePrefix("http://").substringBefore('/')
                }.ifEmpty { name }
                val searchObj = obj(o, "ruleSearch")
                val tocObj = obj(o, "ruleToc")
                val contentObj = obj(o, "ruleContent")
                val bookList = str(searchObj, "bookList")
                // searchUrl 是标准字段；部分源把 URL 写在 ruleSearch.bookList 里
                val templateRaw = str(o, "searchUrl") ?: bookList?.takeIf {
                    it.contains("{{") || it.startsWith("/") || it.startsWith("http") || it.contains("%s")
                }
                val rules = SourceRules(
                    searchUrl = templateRaw,
                    searchList = bookList?.takeUnless {
                        it.contains("{{") || it.startsWith("/") || it.startsWith("http") || it.contains("%s")
                    },
                    searchName = str(searchObj, "name", "bookName"),
                    searchAuthor = str(searchObj, "author", "bookAuthor"),
                    searchBookUrl = str(searchObj, "bookUrl", "link"),
                    searchCover = str(searchObj, "coverUrl", "cover", "imgUrl"),
                    chapterList = str(tocObj, "chapterList"),
                    chapterName = str(tocObj, "chapterName", "name"),
                    chapterUrl = str(tocObj, "chapterUrl", "link"),
                    content = str(contentObj, "content")
                )
                val charsetRaw = str(o, "bookSourceCharset", "charset").orEmpty()
                val enabled = when (val e = o.get("enabled")) {
                    null -> true
                    is com.google.gson.JsonPrimitive -> if (e.isBoolean) e.asBoolean else e.asString != "false" && e.asString != "0"
                    else -> true
                }
                val source = BookSource(
                    id = host,
                    name = name,
                    homeUrl = home,
                    searchUrlTemplate = LegadoRuleEngine.normalizeTemplate(templateRaw, BookSource(id = host, homeUrl = home))
                        ?: "$home/search?keyword={key}",
                    searchMethod = "GET",
                    queryCharset = if (charsetRaw.contains("GBK", true)) "GBK" else "UTF-8",
                    sourceType = "legado",
                    enabled = enabled,
                    group = str(o, "bookSourceGroup", "group").orEmpty(),
                    rules = rules
                )
                out += source
            } catch (e: Exception) { /* 跳过坏条目 */ }
        }
        if (out.isEmpty()) ImportResult(false, "Legado 文件中没有可用书源")
        else ImportResult(true, "成功导入 ${out.size} 个 Legado 书源", out)
    } catch (e: Exception) {
        ImportResult(false, "Legado 书源解析失败：${e.message}")
    }
    }

    private fun str(obj: JsonObject?, vararg names: String): String? {
        obj ?: return null
        for (n in names) {
            val v = obj.get(n)?.takeIf { it.isJsonPrimitive }?.asString?.trim()
            if (!v.isNullOrEmpty() && v != "null") return v
        }
        return null
    }

    private fun obj(o: JsonObject, key: String): JsonObject? =
        o.get(key)?.takeIf { it.isJsonObject }?.asJsonObject
}
