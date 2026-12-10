package com.pure.reader

import com.pure.reader.source.SourceEngine
import org.jsoup.Jsoup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 守住产品底线：在线书源（搜出来的书）绝不输出图片与广告引用。
 * 图片解析只允许发生在用户自己导入的本地 epub 上。
 */
class OnlineNoImageTest {

    @Test
    fun onlineChapterDropsImagesIframesAndAds() {
        val html = """
            <div id="content">
                <p>第一段的正文内容，这里是一段足够长的中文文字用于测试正文清洗逻辑是否正常工作。</p>
                <img src="https://ad.example.com/banner.gif" onerror="trackPixel()">
                <p>第二段的正文内容，继续描述故事情节，这是一段正常的中文小说文字内容。</p>
                <iframe src="https://track.example.com/pixel"></iframe>
                <p>请记住本站最新网址 www.ad-site.com 方便阅读 下载APP</p>
                <p>第三段的正文内容，用于确认广告行被过滤之后正文仍然完整保留下来。</p>
            </div>
        """.trimIndent()

        val element = Jsoup.parse(html).selectFirst("#content")!!
        val cleaned = SourceEngine.cleanContent(element)

        assertFalse("img 标签不应出现在正文", cleaned.contains("img"))
        assertFalse("图片域名不应出现在正文", cleaned.contains("ad.example.com"))
        assertFalse("iframe 不应出现在正文", cleaned.contains("iframe"))
        assertFalse("追踪域名不应出现在正文", cleaned.contains("track.example.com"))
        assertFalse("广告话术应被过滤", cleaned.contains("请记住本站"))
        assertFalse("广告域名应被过滤", cleaned.contains("ad-site.com"))
        assertTrue("正常正文应保留", cleaned.contains("第一段的正文内容"))
        assertTrue("后续正文应保留", cleaned.contains("第三段的正文内容"))
    }
}
