package com.pure.reader

import com.pure.reader.data.ReaderBlock
import com.pure.reader.local.EpubParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 用最小 epub 验证封面提取与章节内图片解析（不依赖 Android 运行时） */
class EpubImageTest {

    private fun makeEpub(): File {
        val file = File.createTempFile("probe", ".epub")
        ZipOutputStream(file.outputStream()).use { z ->
            fun put(path: String, text: String) {
                z.putNextEntry(ZipEntry(path))
                z.write(text.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            put(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
            )
            put(
                "OEBPS/content.opf",
                """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf"><metadata><meta name="cover" content="cover-img"/></metadata><manifest><item id="cover-img" href="cover.jpg" media-type="image/jpeg"/><item id="c1" href="chapter1.xhtml" media-type="application/xhtml+xml"/><item id="img1" href="illus.png" media-type="image/png"/></manifest><spine><itemref idref="c1"/></spine></package>"""
            )
            put(
                "OEBPS/chapter1.xhtml",
                """<html><body><h1>第一章</h1><p>这是正文文字。</p><div><img src="illus.png"/></div><p>插图之后的文字。</p></body></html>"""
            )
            z.putNextEntry(ZipEntry("OEBPS/cover.jpg"))
            z.write(byteArrayOf(1, 2, 3, 4))
            z.closeEntry()
            z.putNextEntry(ZipEntry("OEBPS/illus.png"))
            z.write(byteArrayOf(5, 6, 7, 8))
            z.closeEntry()
        }
        return file
    }

    @Test
    fun extractsCoverFromOpfMeta() {
        val epub = makeEpub()
        val out = File(epub.parentFile, "cover_out_${epub.name}.jpg")
        assertTrue("应成功提取封面", EpubParser.extractCover(epub, out))
        assertTrue("封面文件应存在", out.exists())
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), out.readBytes())
    }

    @Test
    fun parsesTextAndImageInDocumentOrder() {
        val epub = makeEpub()
        val imgDir = File(epub.parentFile, "imgs_${epub.nameWithoutExtension}")
        val blocks = EpubParser.readChapterBlocks(epub, "OEBPS/chapter1.xhtml", null, imgDir)
        val texts = blocks.filterIsInstance<ReaderBlock.Text>().map { it.text }
        assertTrue("正文应保留", texts.any { it.contains("这是正文文字") })
        assertTrue("插图后正文应保留", texts.any { it.contains("插图之后的文字") })

        val images = blocks.filterIsInstance<ReaderBlock.Image>()
        assertEquals("应解析出 1 张插图", 1, images.size)
        assertTrue("插图应解压到缓存目录", File(images[0].path).exists())
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), File(images[0].path).readBytes())

        assertTrue("首个块应为文字", blocks.first() is ReaderBlock.Text)
        assertTrue("末个块应为文字", blocks.last() is ReaderBlock.Text)
        val imgIndex = blocks.indexOfFirst { it is ReaderBlock.Image }
        assertTrue("图片应位于两段文字之间", imgIndex > 0 && imgIndex < blocks.lastIndex)
    }
}
