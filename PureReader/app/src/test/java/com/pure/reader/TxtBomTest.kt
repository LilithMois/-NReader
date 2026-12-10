package com.pure.reader

import com.pure.reader.local.TxtParser
import org.junit.Test
import java.io.File

class TxtBomTest {
    /**
     * 用户反馈：《羞耻病也要谈恋爱》txt 解析后没有第一章。
     * 该文件首行带 UTF-8 BOM（\uFEFF）。BOM 不是 Kotlin trim() 认定的空白，
     * 残留于首行行首，导致章节正则的 ^ 锚点匹配失败，第一章标题与正文一起丢失。
     */
    @Test
    fun firstChapterWithBomIsRecognized() {
        val sb = StringBuilder()
        sb.append("\uFEFF　　第一章 古怪的学姐\n")
        sb.append("　　原来……是梦啊。\n")
        sb.append("　　苏楠揉着脑袋坐起来。\n")
        for (i in 2..6) {
            sb.append("　　第${i}章 测试章节$i\n")
            sb.append("　　第 $i 章的正文内容。\n")
            sb.append("　　这是第 $i 章的第二行。\n")
        }
        val f = File.createTempFile("pure_reader_bom", ".txt")
        f.writeText(sb.toString(), Charsets.UTF_8)
        val parsed = TxtParser.parseFile(f)
        val titles = parsed.chapters.map { it.title }
        println("章节数=${titles.size} 首章=${titles.firstOrNull()}")
        assert(titles.size == 6) { "应有 6 章，实际 ${titles.size}: $titles" }
        assert(titles.first().contains("第一章") && titles.first().contains("古怪的学姐")) {
            "第一章未被识别（BOM 问题）: ${titles.first()}"
        }
        assert(TxtParser.isCurrentCatalog(parsed.chapters)) { "新目录缺少版本戳，老书无法自动重建" }
        // 旧目录（无版本戳）应被判为过期，触发重新解析
        assert(!TxtParser.isCurrentCatalog(parsed.chapters.map { it.copy(url = "") })) {
            "无版本戳的旧目录未被判定为过期"
        }
        f.delete()
    }
}
