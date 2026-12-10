package com.pure.reader

import com.pure.reader.source.SourceAnalyzer
import com.pure.reader.source.SourceEngine
import org.jsoup.Jsoup
import org.junit.Test

class LocalReproTest {

    private val longPara = "这是一段足够长的正文内容用来通过启发式过滤的长度校验".repeat(4)

    /** 修复验证：<br> 分段（旧实现用插入控制字符做标记，会被 HTML 解析器丢弃导致整章挤成一段） */
    @Test
    fun brSplitting() {
        val html = """
        <html><body>
        <div id="content">
            第一章 测试
            <br>"嘶——这究竟是怎么回事？！"$longPara
            <br>他睁开眼，看到的是陌生的天花板。$longPara
            <br>记忆如潮水般涌来。$longPara
            <br>最后一行内容。$longPara
        </div>
        </body></html>
        """.trimIndent()
        val doc = Jsoup.parse(html)
        val el = doc.selectFirst("#content")!!
        val clean = SourceEngine.cleanContent(el)
        val lines = clean.split('\n').filter { it.isNotBlank() }
        println("br分支: 字数=${clean.length} 段落数=${lines.size}")
        lines.forEachIndexed { i, l -> println("  段$i: [${l.take(24)}...]") }
        assert(lines.size >= 4) { "br 分段失效！只有 ${lines.size} 段" }
    }

    /** <p> 分段 */
    @Test
    fun pSplitting() {
        val html = """
        <html><body>
        <div class="showtxt">
            <p>第一段：$longPara</p>
            <p>第二段：$longPara</p>
            <p>第三段：$longPara</p>
        </div>
        </body></html>
        """.trimIndent()
        val doc = Jsoup.parse(html)
        val el = doc.selectFirst(".showtxt")!!
        val clean = SourceEngine.cleanContent(el)
        val n = clean.split('\n').filter { it.isNotBlank() }.size
        println("p分支: 段落数=$n")
        assert(n >= 3) { "p 分段失效！只有 $n 段" }
    }

    /** 目录：倒序完整目录 + 最新章节预览 + 底部推荐书，验证过滤与排序 */
    @Test
    fun chapterOrder() {
        val sb = StringBuilder("<html><body><div class='box'>")
        sb.append("<li><a href='/357/257540'>第1042章 红中传：2</a></li>")
        sb.append("<li><a href='/357/257539'>第1041章 红中传1</a></li>")
        for (i in 1040 downTo 1) {
            sb.append("<dd><a href='/357/25${5000 + i}'>第${i}章 测试章节$i</a></dd>")
        }
        sb.append("<a href='/946'>苟在武道世界成圣</a><a href='/1'>夜无疆</a>")
        sb.append("<a href='javascript:history.go(-1)'>返回</a><a href='https://t.me/xxx'>@mousse</a>")
        sb.append("</div></body></html>")
        val doc = Jsoup.parse(sb.toString(), "https://www.bqquge.org/")
        val cluster = SourceAnalyzer.findChapterCluster(doc)!!
        val list = cluster.second
        println("总章数=${list.size}")
        println("前3: ${list.take(3).map { it.title }}")
        println("后3: ${list.takeLast(3).map { it.title }}")
        assert(list.none { it.title in listOf("苟在武道世界成圣", "夜无疆", "返回", "@mousse") }) { "垃圾链接未过滤" }
        assert(list.first().title.contains("第1章")) { "目录未按阅读顺序排列，首章=${list.first().title}" }
        assert(list.last().title.contains("第1042章")) { "目录末尾应为最新章" }
    }

    /** 无“第x章”标题的站点：靠 URL 序号检测倒序 */
    @Test
    fun chapterOrderByUrlNum() {
        val sb = StringBuilder("<html><body><div class='list'>")
        for (i in 50 downTo 1) {
            sb.append("<a href='/book/88/${300 + i}.html'>剧情推进之${i}</a>")
        }
        sb.append("</div></body></html>")
        val doc = Jsoup.parse(sb.toString(), "https://www.example.com/")
        val list = SourceAnalyzer.findChapterCluster(doc)!!.second
        println("URL序号排序: 前2=${list.take(2).map { it.url }}")
        assert(list.first().url.endsWith("/301.html")) { "URL 序号倒序检测失败" }
    }
}
