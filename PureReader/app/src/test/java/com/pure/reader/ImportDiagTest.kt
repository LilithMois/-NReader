package com.pure.reader

import com.pure.reader.source.SourceAnalyzer
import com.pure.reader.source.SourceEngine
import com.pure.reader.source.WebFetcher
import org.jsoup.Jsoup
import org.junit.Test

/** 用户反馈的三个导入问题诊断 */
class ImportDiagTest {

    /** 问题1：章节列表页被识别成书源而不是书 */
    @Test
    fun zuiaixs_bookPage() {
        val url = "https://www.zuiaixs.net/read/506/"
        val f = WebFetcher.get(url)
        val doc = Jsoup.parse(f.html, f.finalUrl)
        println("finalUrl=${f.finalUrl} charset=${f.charset}")
        println("title=${doc.title()}")
        println("全部 a[href] 数量=${doc.select("a[href]").size}")
        val cluster = SourceAnalyzer.findChapterCluster(doc)
        println("findChapterCluster=${cluster?.second?.size ?: "null"}")
        if (cluster != null) {
            cluster.second.take(3).forEach { println("  · ${it.title} -> ${it.url}") }
        } else {
            // 看看是什么结构拦住了推断
            for (a in doc.select("a[href]").take(400)) {
                val h = a.attr("href")
                if (h.contains("/read/") || h.contains(".html")) {
                    println("  link: [${a.text().take(20)}] -> $h")
                }
            }
        }
        val r = SourceAnalyzer.analyze(url)
        println("analyze结果: ok=${r.ok} msg=${r.message} bookTitle=${r.bookTitle} detailUrl=${r.detailUrl}")
    }

    /** 问题2：单章页被识别成书源 */
    @Test
    fun zuiaixs_chapterPage() {
        val url = "https://www.zuiaixs.net/read/506/112488897.html"
        val f = WebFetcher.get(url)
        val doc = Jsoup.parse(f.html, f.finalUrl)
        println("finalUrl=${f.finalUrl}")
        println("title=${doc.title()}")
        val cluster = SourceAnalyzer.findChapterCluster(doc)
        println("findChapterCluster=${cluster?.second?.size ?: "null"}")
        // 看页面中的“目录/上一章/下一章”链接
        for (a in doc.select("a[href]")) {
            val t = a.text().trim()
            if (t.contains("目录") || t.contains("章节") || t.contains("上一章") || t.contains("下一章") || t.contains("书页")) {
                println("  nav: [$t] -> ${a.absUrl("href")}")
            }
        }
        val el = SourceAnalyzer.findContentElement(doc)
        println("正文容器=${el?.tagName()}#${el?.id()}.${el?.className()} 长度=${el?.text()?.length}")
        val r = SourceAnalyzer.analyze(url)
        println("analyze结果: ok=${r.ok} msg=${r.message} bookTitle=${r.bookTitle} detailUrl=${r.detailUrl}")
    }

    /** 问题3：quanben5 主页识别成书源但搜索不了 */
    @Test
    fun quanben5_search() {
        val r = SourceAnalyzer.analyze("https://www.quanben5.com/")
        println("analyze结果: ok=${r.ok} msg=${r.message}")
        val src = r.source
        println("书源: name=${src?.name} home=${src?.homeUrl}")
        println("  searchTpl=${src?.searchUrlTemplate}")
        println("  method=${src?.searchMethod} param=${src?.searchParamName} postBody=${src?.searchPostBody} charset=${src?.queryCharset}")
        if (src != null) {
            val hits = SourceAnalyzer.trySearch(src, "鬼吹灯")
            println("搜'鬼吹灯'=${hits.size} 个结果")
            hits.take(3).forEach { println("  - ${it.title} | ${it.author} | ${it.detailUrl}") }
        }
        // 直接抓主页看搜索表单细节
        val f = WebFetcher.get("https://www.quanben5.com/")
        val doc = Jsoup.parse(f.html, f.finalUrl)
        println("主页 title=${doc.title()} charset=${f.charset}")
        for (form in doc.select("form")) {
            println("form action=${form.attr("action")} method=${form.attr("method")}")
            for (inp in form.select("input")) {
                println("  input type=${inp.attr("type")} name=${inp.attr("name")} id=${inp.attr("id")}")
            }
            println("  form自身id=${form.id()} class=${form.className()}")
        }
        // JS 驱动的搜索：找带 search/so 的链接或脚本片段
        for (el in doc.select("[name*=search],[id*=search],[action*=search]")) {
            println("search-ish: ${el.tagName()} name=${el.attr("name")} id=${el.id()}")
        }
        for (sc in doc.select("script").take(20)) {
            val t = sc.data()
            if (t.contains("search") || t.contains("so.")) println("script片段: ${t.take(200)}")
        }
    }
}
