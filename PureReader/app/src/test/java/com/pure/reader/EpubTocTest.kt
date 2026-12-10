package com.pure.reader

import com.pure.reader.data.ReaderBlock
import com.pure.reader.local.EpubParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * epub 目录解析的回归约束（用合成 epub，不依赖外部文件）：
 * 1. 目录只到「册/Part」级（或条目对不上正文）时，退回扫描正文标题，能切出真正的章；
 * 2. 章节跨文件时按块区间续读：前一章不吞下一章内容，也不丢文件尾的内容；
 * 3. 每章一个文件 + 完整 NCX 时，直接用书自带的目录标题。
 */
class EpubTocTest {

    private fun tempDir(): File = Files.createTempDirectory("epub_toc_test").toFile()

    private fun buildEpub(
        dir: File,
        files: Map<String, String>,
        spine: List<String>,
        ncx: String?,
        opfExtra: String = ""
    ): File {
        val out = File(dir, "book.epub")
        val manifest = StringBuilder()
        var i = 0
        for (path in files.keys) {
            val id = "id${i++}"
            val rel = path.removePrefix("OEBPS/")
            val type = if (rel.endsWith(".ncx")) "application/x-dtbncx+xml" else "application/xhtml+xml"
            manifest.append("""<item id="$id" href="$rel" media-type="$type"/>""")
        }
        val spineXml = spine.joinToString("") { path ->
            val idx = files.keys.indexOf(path)
            """<itemref idref="id$idx"/>"""
        }
        val ncxItem = if (ncx != null) {
            """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>"""
        } else ""
        val opf = """<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="uid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>测试书</dc:title></metadata>
<manifest>$manifest$ncxItem$opfExtra</manifest>
<spine toc="ncx">$spineXml</spine>
</package>"""
        ZipOutputStream(out.outputStream()).use { z ->
            fun put(name: String, body: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">
<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
            )
            put("OEBPS/content.opf", opf)
            for ((path, body) in files) put(path, body)
            if (ncx != null) put("OEBPS/toc.ncx", ncx)
        }
        return out
    }

    private fun html(body: String) =
        """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>x</title></head><body>$body</body></html>"""

    @Test
    fun singleFileWithAnchorsFallsBackToBodyHeadings() {
        val dir = tempDir()
        try {
            // 目录只到「册」级：3 条 navPoint，正文却在同一文件里被锚点切成多章
            val c1 = html(
                """<p><a id="p1"></a>第一章</p><p>正文一。</p>""" +
                        """<p><a id="p5"></a>第二章</p><p>正文二。</p>""" +
                        """<p>仍在第二章。</p>"""
            )
            val c2 = html("""<p><a id="p9"></a>第三章</p><p>正文三。</p>""")
            val ncx = """<?xml version="1.0"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
<navMap>
<navPoint id="a"><navLabel><text>上册</text></navLabel><content src="c1.html#p1"/></navPoint>
<navPoint id="b"><navLabel><text>中册</text></navLabel><content src="c1.html#p5"/></navPoint>
<navPoint id="c"><navLabel><text>下册</text></navLabel><content src="c2.html#p9"/></navPoint>
</navMap></ncx>"""
            val epub = buildEpub(
                dir,
                mapOf("OEBPS/c1.html" to c1, "OEBPS/c2.html" to c2),
                listOf("OEBPS/c1.html", "OEBPS/c2.html"),
                ncx
            )

            val parsed = EpubParser.parse(epub)
            assertEquals(listOf("第一章", "第二章", "第三章"), parsed.chapters.map { it.title })
            assertTrue(parsed.chapters.all { it.url.startsWith(EpubParser.URL_PREFIX) })

            val imgDir = File(dir, "img")
            // 第一章只应包含自己的正文，不能把第二章内容带出来
            val ch1 = EpubParser.readChapterBlocks(epub, parsed.chapters[0].url, parsed.chapters[1].url, imgDir)
            assertEquals(listOf("第一章", "正文一。"), ch1.texts())

            // 第二章跨文件：c1 的尾部 + c2 中第三章之前的内容都要在
            val ch2 = EpubParser.readChapterBlocks(epub, parsed.chapters[1].url, parsed.chapters[2].url, imgDir)
            assertEquals(listOf("第二章", "正文二。", "仍在第二章。"), ch2.texts())

            val ch3 = EpubParser.readChapterBlocks(epub, parsed.chapters[2].url, null, imgDir)
            assertEquals(listOf("第三章", "正文三。"), ch3.texts())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun perFileTocUsesBookTitles() {
        val dir = tempDir()
        try {
            val n = 10
            val files = HashMap<String, String>()
            val navs = StringBuilder()
            val spine = ArrayList<String>()
            for (i in 1..n) {
                val path = "OEBPS/ch$i.html"
                files[path] = html("<p>第${i}章的正文内容，没有标题段落。</p>")
                spine.add(path)
                navs.append("""<navPoint id="n$i"><navLabel><text>第${i}章 标题$i</text></navLabel><content src="ch$i.html"/></navPoint>""")
            }
            val ncx = """<?xml version="1.0"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>$navs</navMap></ncx>"""
            val epub = buildEpub(dir, files, spine, ncx)

            val parsed = EpubParser.parse(epub)
            assertEquals(n, parsed.chapters.size)
            assertEquals("第1章 标题1", parsed.chapters.first().title)
            assertEquals("第10章 标题10", parsed.chapters.last().title)

            val text = EpubParser.readChapterBlocks(epub, parsed.chapters[0].url, parsed.chapters[1].url, File(dir, "img"))
            assertTrue(text.texts().any { it.contains("第1章的正文") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun coverAndTocEntriesAreIgnored() {
        val dir = tempDir()
        try {
            val files = HashMap<String, String>()
            val spine = ArrayList<String>()
            val navs = StringBuilder()
            for (i in 1..9) {
                val path = "OEBPS/ch$i.html"
                files[path] = html("<p>正文$i</p>")
                spine.add(path)
                navs.append("""<navPoint id="n$i"><navLabel><text>第${i}章</text></navLabel><content src="ch$i.html"/></navPoint>""")
            }
            files["OEBPS/cover.html"] = html("<p>封面</p>")
            files["OEBPS/toc.html"] = html("<p>目录页</p>")
            navs.insert(0, """<navPoint id="cv"><navLabel><text>封面</text></navLabel><content src="cover.html"/></navPoint>""")
            navs.insert(0, """<navPoint id="tc"><navLabel><text>目录</text></navLabel><content src="toc.html"/></navPoint>""")
            val ncx = """<?xml version="1.0"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>$navs</navMap></ncx>"""
            val epub = buildEpub(dir, files, spine, ncx)

            val parsed = EpubParser.parse(epub)
            assertEquals(9, parsed.chapters.size)
            assertEquals("第1章", parsed.chapters.first().title)
            assertTrue(parsed.chapters.none { it.title == "封面" || it.title == "目录" })
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun List<ReaderBlock>.texts(): List<String> =
        mapNotNull { (it as? ReaderBlock.Text)?.text }
}
