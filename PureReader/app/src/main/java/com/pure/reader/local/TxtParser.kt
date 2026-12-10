package com.pure.reader.local

import com.pure.reader.data.Chapter
import com.pure.reader.source.WebFetcher
import java.io.File
import java.io.RandomAccessFile

/** 本地 txt 解析：编码探测 + 章节切分（记录字节偏移，按需读取） */
object TxtParser {

    /**
     * 目录版本戳。写入每章 Chapter.url（txt 阅读仅按 index 定位，url 不作他用），
     * 供 BookRepository 判断老目录是否需要重新解析。修复“带 BOM 首章丢失”后升级此戳，
     * 已导入的旧书打开时会自动重建目录，补回第一章。
     */
    const val URL_PREFIX = "v2:"

    private val CHAPTER_PATTERNS = listOf(
        Regex("^[ \\t]*(第[0-9零一二三四五六七八九十百千万两]+[章节卷回部集幕])[ \\t]*.{0,40}$"),
        Regex("^[ \\t]*(Chapter\\s+\\d+).{0,40}$", RegexOption.IGNORE_CASE),
        Regex("^[ \\t]*(\\d{1,4}[、.].{0,30})$")
    )

    data class Parsed(val chapters: List<Chapter>, val offsets: List<Pair<Long, Long>>) // (start, end) 字节区间

    fun parseFile(file: File): Parsed {
        val bytes = file.readBytes()
        val (rawText, _) = WebFetcher.decode(bytes, null)
        // UTF-8 BOM（\uFEFF）不是 Kotlin trim() 认定的空白字符，会残留在首行行首，
        // 使首行章节标题（常见即“第一章”）的正则 ^ 锚点匹配失败，导致首章标题与正文一并丢失。
        // 解码后统一剥离，避免带 BOM 的 txt 缺第一章。
        val text = rawText.removePrefix("\uFEFF")
        // utf-8/中文文本：按字符扫描行首匹配章节
        val lines = text.split('\n')
        val chapterIdx = ArrayList<Int>()
        var pat: Regex? = null
        for (p in CHAPTER_PATTERNS) {
            val cnt = lines.count { it.trim().trimStart('\uFEFF').matches(p) }
            if (cnt >= 5) { pat = p; break }
        }
        if (pat != null) {
            lines.forEachIndexed { i, l -> if (l.trim().trimStart('\uFEFF').matches(pat)) chapterIdx.add(i) }
            // 过滤过密的误判（例如每行都匹配数字模式）：保留间距>=3行的
            val filtered = ArrayList<Int>()
            var last = -10
            for (i in chapterIdx) { if (i - last >= 3 || last < 0) { filtered.add(i); last = i } }
            chapterIdx.clear(); chapterIdx.addAll(filtered)
        }
        val chapters = ArrayList<Chapter>()
        val offsets = ArrayList<Pair<Long, Long>>()
        if (chapterIdx.isEmpty()) {
            // 无章节：按 ~600 行分块
            val chunk = 600
            var i = 0
            // key 必须从 0 开始，与 readChapter(file, chapterIndex) 的索引一致；
            // 否则无章节 txt 的第 0 章永远读不到（内容以 :1 开头保存，却按 :0 读取）。
            var part = 0
            while (i < lines.size) {
                val end = minOf(i + chunk, lines.size)
                val content = lines.subList(i, end).joinToString("\n")
                chapters.add(Chapter("第${part + 1}部分", URL_PREFIX))
                offsets.add(Pair(-1L, -1L))
                com.pure.reader.data.Store.saveContent("local:${file.absolutePath}:$part", content)
                i = end; part++
            }
        } else {
            for ((n, idx) in chapterIdx.withIndex()) {
                val endIdx = if (n + 1 < chapterIdx.size) chapterIdx[n + 1] else lines.size
                val title = lines[idx].trim().trimStart('\uFEFF').take(40)
                chapters.add(Chapter(title.ifEmpty { "第${n + 1}章" }, URL_PREFIX))
                // 字节偏移：需要转字符索引；简化：缓存每章内容
                val content = lines.subList(idx, endIdx).joinToString("\n")
                com.pure.reader.data.Store.saveContent("local:${file.absolutePath}:$n", content)
                offsets.add(Pair(-1L, -1L))
            }
        }
        return Parsed(chapters, offsets)
    }

    fun readChapter(file: File, chapterIndex: Int): String {
        return com.pure.reader.data.Store.loadContent("local:${file.absolutePath}:$chapterIndex")
            ?: throw Exception("章节内容缺失")
    }

    /** 判断目录是否由当前解析器生成（老目录无版本戳，自动重新解析） */
    fun isCurrentCatalog(chapters: List<Chapter>): Boolean =
        chapters.isNotEmpty() && chapters.all { it.url.startsWith(URL_PREFIX) }
}
