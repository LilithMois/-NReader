package com.pure.reader.local

import com.pure.reader.data.Chapter
import com.pure.reader.data.ReaderBlock
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile

/**
 * epub 解析：目录以「书自带的超链接目录（nav.xhtml / toc.ncx）」为准，
 * 目录不可用（只有册级、或与正文对不上）时退回扫描正文里的章节标题。
 *
 * 关键点：很多 epub 是「单文件 + 锚点」结构（一章不是一个文件，而是同一文件里的一段），
 * 所以章节用「zip 内路径 + 块序号」描述，读正文时按块区间切片，必要时跨文件续读。
 */
object EpubParser {

    data class Parsed(val chapters: List<Chapter>, val entries: List<String>)

    /**
     * 章节描述符版本前缀。老版本把裸 zip 路径存进 Chapter.url，
     * 解析器升级后靠这个前缀判断目录是否过期并自动重新解析。
     */
    const val URL_PREFIX = "v2:"

    /** 章节描述符里的块序号分隔符：`OEBPS/a.html#b12` */
    private const val BLOCK_SEP = "#b"

    private val BLOCK_TAGS = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6",
        "li", "blockquote", "section", "article", "td", "pre"
    )

    /** 章节标题：第X章/节/回/卷/部/篇、楔子、序、引子、前言、后记、尾声、终章、番外 */
    private val HEADING = Regex(
        "^(第[0-9０-９一二三四五六七八九十百千零〇两]{1,6}[章节回卷部篇]|楔子|序(?:[\\s　章言]|$)|引子|前言|后记|尾声|终章|番外)"
    )

    /** 章节副标题（这类书常把「第六章」和「1940年，阿伯罗温」分成两段） */
    private val DATE_SUB = Regex("^[0-9０-９]{4}\\s*年")

    /** 目录里指向封面/目录页本身的条目，不是正文章节 */
    private val JUNK_TITLE = Regex("^(封面|目录|版权|书名页|扉页|cover|contents?|table of contents)$", RegexOption.IGNORE_CASE)

    private val JUNK_BASENAMES = setOf(
        "cover.xhtml", "cover.html", "nav.xhtml", "nav.html",
        "toc.xhtml", "toc.html", "titlepage.xhtml", "titlepage.html",
        "copyright.xhtml", "copyright.html"
    )

    private data class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String
    )

    private data class TocEntry(val title: String, val file: String, val anchor: String?)

    private data class OutlineBlock(val idx: Int, val text: String, val isLink: Boolean)

    private class FileOutline(
        val anchorBlocks: Map<String, Int>,
        val blocks: List<OutlineBlock>
    ) {
        /** 锚点找不到时，用标题（如「第六章」）在块里兜底定位 */
        fun locateByTitle(title: String): Int? {
            val key = headingKey(title)
            if (key.isEmpty()) return null
            return blocks.firstOrNull { normalize(it.text).startsWith(key) }?.idx
        }
    }

    // ---------------------------------------------------------------- 目录解析

    fun parse(file: File): Parsed {
        ZipFile(file).use { z ->
            val opfPath = findOpfPath(z) ?: throw Exception("不是有效的 epub 文件")
            val opfDir = opfPath.substringBeforeLast('/', "")
            val opfDoc = readXml(z, opfPath) ?: throw Exception("epub 结构异常：OPF 缺失")

            val items = ArrayList<ManifestItem>()
            for (el in opfDoc.select("item")) {
                val href = el.attr("href")
                if (href.isBlank()) continue
                items.add(
                    ManifestItem(
                        id = el.attr("id"),
                        href = href,
                        mediaType = el.attr("media-type"),
                        properties = el.attr("properties")
                    )
                )
            }
            val byId = items.associateBy { it.id }

            // spine = 正文阅读顺序
            val spineFiles = ArrayList<String>()
            for (ref in opfDoc.select("itemref")) {
                val href = byId[ref.attr("idref")]?.href ?: continue
                val path = entryOf(z, resolvePath(opfDir, href)) ?: continue
                if (!isHtml(path)) continue
                if (path !in spineFiles) spineFiles.add(path)
            }
            if (spineFiles.isEmpty()) throw Exception("epub 中没有可读章节")

            // 1) 书自带超链接目录
            val toc = readToc(z, items, opfDir)

            // 2) 目录条目落到不同文件（每章一个文件）时可信度最高
            val distinctRatio =
                if (toc.isEmpty()) 0.0 else toc.map { it.file }.distinct().size.toDouble() / toc.size
            if (toc.size >= 8 && distinctRatio >= 0.6) {
                fromToc(z, toc, spineFiles)?.let { if (it.chapters.size >= 2) return it }
            }

            // 3) 目录只到「册/Part」级别，或锚点与正文对不上：扫正文标题
            val byHeading = scanHeadings(z, spineFiles)
            if (byHeading != null && byHeading.chapters.size >= 3) return byHeading

            // 4) 正文没有可识别标题（如每章一个空白页 + 目录给标题）：回到目录
            if (toc.size >= 3) fromToc(z, toc, spineFiles)?.let { if (it.chapters.size >= 2) return it }

            // 5) 最后兜底：一个文件一章，标题取正文首行
            return perFile(z, spineFiles)
        }
    }

    /** EPUB3 nav 文档优先，其次 EPUB2 的 toc.ncx */
    private fun readToc(z: ZipFile, items: List<ManifestItem>, opfDir: String): List<TocEntry> {
        items.firstOrNull { it.properties.split(' ').any { p -> p.equals("nav", true) } }
            ?.let { nav ->
                val path = entryOf(z, resolvePath(opfDir, nav.href))
                if (path != null) {
                    val entries = readNavToc(z, path)
                    if (entries.isNotEmpty()) return entries
                }
            }
        items.firstOrNull { it.mediaType.contains("dtbncx", true) || it.href.endsWith(".ncx", true) }
            ?.let { ncx ->
                val path = entryOf(z, resolvePath(opfDir, ncx.href))
                if (path != null) return readNcxToc(z, path)
            }
        return emptyList()
    }

    private fun readNavToc(z: ZipFile, navPath: String): List<TocEntry> {
        val doc = readXml(z, navPath) ?: return emptyList()
        val dir = navPath.substringBeforeLast('/', "")
        val scope = doc.selectFirst("nav[epub\\:type=toc]") ?: doc.selectFirst("nav") ?: doc.body() ?: return emptyList()
        val out = ArrayList<TocEntry>()
        val seen = HashSet<String>()
        for (a in scope.select("a[href]")) {
            val href = a.attr("href").trim()
            if (href.isEmpty() || href.startsWith("http", true) || href.startsWith("javascript", true)) continue
            val path = entryOf(z, resolvePath(dir, href)) ?: continue
            val title = cleanText(a.text())
            if (title.isEmpty() || isJunkEntry(title, path)) continue
            val anchor = href.substringAfter('#', "").takeIf { it.isNotEmpty() && !href.endsWith("#") }
            if (seen.add("$title|$path|${anchor ?: ""}")) out.add(TocEntry(title, path, anchor))
        }
        return out
    }

    private fun readNcxToc(z: ZipFile, ncxPath: String): List<TocEntry> {
        val doc = readXml(z, ncxPath) ?: return emptyList()
        val dir = ncxPath.substringBeforeLast('/', "")
        val out = ArrayList<TocEntry>()
        val seen = HashSet<String>()
        for (point in doc.select("navPoint")) {
            // 只看本 navPoint 自己的 navLabel/content，避免把子节点的标题当成父节点。
            // 注意：Jsoup 解析后 tagName() 是小写，不能直接和 "navLabel" 比较
            val label = point.children().firstOrNull { it.tagName().equals("navLabel", true) }
                ?.selectFirst("text")?.text() ?: continue
            val src = point.children().firstOrNull { it.tagName().equals("content", true) }
                ?.attr("src") ?: continue
            if (src.isBlank() || src.startsWith("http", true)) continue
            val path = entryOf(z, resolvePath(dir, src)) ?: continue
            val title = cleanText(label)
            if (title.isEmpty() || isJunkEntry(title, path)) continue
            val anchor = src.substringAfter('#', "").takeIf { it.isNotEmpty() }
            if (seen.add("$title|$path|${anchor ?: ""}")) out.add(TocEntry(title, path, anchor))
        }
        return out
    }

    private fun isJunkEntry(title: String, path: String): Boolean {
        if (JUNK_TITLE.matches(title.trim())) return true
        return path.substringAfterLast('/').lowercase() in JUNK_BASENAMES
    }

    /** 用目录条目建章节：锚点换算成块序号，并按阅读位置排序（有些书的 NCX 条目顺序是乱的） */
    private fun fromToc(z: ZipFile, toc: List<TocEntry>, spineFiles: List<String>): Parsed? {
        val order = ArrayList(spineFiles)
        for (e in toc) if (e.file !in order) order.add(e.file)
        val position = order.withIndex().associate { it.value to it.index }
        val outlines = HashMap<String, FileOutline>()

        fun outline(path: String): FileOutline =
            outlines.getOrPut(path) { outlineOf(z, path) }

        val resolved = ArrayList<Triple<Int, Int, String>>() // (书内顺序, 块序号, 标题)
        for (e in toc) {
            val pos = position[e.file] ?: continue
            var block = 0
            if (e.anchor != null) {
                val o = outline(e.file)
                block = o.anchorBlocks[e.anchor] ?: o.locateByTitle(e.title) ?: 0
            }
            resolved.add(Triple(pos, block, e.title))
        }
        if (resolved.isEmpty()) return null
        resolved.sortWith(compareBy({ it.first }, { it.second }))

        val chapters = ArrayList<Chapter>()
        val entries = ArrayList<String>()
        var lastPos = -1
        var lastBlock = -1
        for ((pos, block, title) in resolved) {
            if (pos == lastPos && block == lastBlock) continue
            lastPos = pos
            lastBlock = block
            val path = order[pos]
            val desc = descriptor(path, block)
            chapters.add(Chapter(title, desc))
            entries.add(desc)
        }
        return if (chapters.isEmpty()) null else Parsed(chapters, entries)
    }

    /**
     * 扫正文里的章节标题段落。这类 epub（多为 PDF/网页转制）把「第六章」写成普通 <p>，
     * 目录只到册级，靠它才能切出真正的章。
     */
    private fun scanHeadings(z: ZipFile, spineFiles: List<String>): Parsed? {
        val chapters = ArrayList<Chapter>()
        val entries = ArrayList<String>()
        val seen = HashSet<String>()
        for (path in spineFiles) {
            val o = outlineOf(z, path)
            val blocks = o.blocks
            for (i in blocks.indices) {
                val b = blocks[i]
                val text = b.text.trim()
                if (text.isEmpty() || text.length > 26) continue
                if (b.isLink) continue // 书前的「目录」页里条目都是超链接
                if (HEADING.find(text)?.range?.first != 0) continue
                val title = buildString {
                    append(text)
                    val next = blocks.getOrNull(i + 1)
                    if (next != null && !next.isLink) {
                        val sub = next.text.trim()
                        if (sub.length <= 20 && DATE_SUB.find(sub)?.range?.first == 0) {
                            append(' ').append(sub)
                        }
                    }
                }
                if (!seen.add(normalize(title))) continue
                val desc = descriptor(path, b.idx)
                chapters.add(Chapter(title, desc))
                entries.add(desc)
            }
        }
        return if (chapters.isEmpty()) null else Parsed(chapters, entries)
    }

    /** 兜底：spine 一个文件一章，标题取文件内首个标题/首行 */
    private fun perFile(z: ZipFile, spineFiles: List<String>): Parsed {
        val chapters = ArrayList<Chapter>()
        val entries = ArrayList<String>()
        for (path in spineFiles) {
            val title = titleOf(z, path)
            val desc = descriptor(path, 0)
            chapters.add(Chapter(title, desc))
            entries.add(desc)
        }
        if (chapters.isEmpty()) throw Exception("epub 中没有可读章节")
        return Parsed(chapters, entries)
    }

    /** 目录扫描用：块文本 + 锚点→块序号（不解压图片） */
    private fun outlineOf(z: ZipFile, path: String): FileOutline {
        val doc = readXml(z, path) ?: return FileOutline(emptyMap(), emptyList())
        doc.select("script,style").remove()
        val anchors = HashMap<String, Int>()
        val blocks = ArrayList<OutlineBlock>()
        walkDoc(
            doc = doc,
            startBlock = 0,
            endBlock = Int.MAX_VALUE,
            imageDir = null,
            entryPath = path,
            zip = null,
            emit = null,
            onBlock = { idx, text, isLink -> blocks.add(OutlineBlock(idx, text, isLink)) },
            anchors = anchors
        )
        return FileOutline(anchors, blocks)
    }

    // ---------------------------------------------------------------- 正文读取

    fun readChapterBlocks(file: File, entryDesc: String, endDesc: String?, imageDir: File): List<ReaderBlock> {
        val (startPath, startBlock) = parseDescriptor(entryDesc)
        if (startPath.isEmpty()) return emptyList()
        val end = endDesc?.let { parseDescriptor(it) }
        val out = ArrayList<ReaderBlock>()
        try {
            ZipFile(file).use { z ->
                val emit: (ReaderBlock) -> Unit = { out.add(it) }
                if (end == null || end.first == startPath) {
                    val to = if (end != null) end.second else Int.MAX_VALUE
                    walkFile(z, startPath, startBlock, to, imageDir, emit)
                } else {
                    // 章节跨文件：从起始文件切到结尾文件，中间文件整篇并入
                    val order = spineOrder(z)
                    val si = order.indexOf(startPath)
                    val ei = order.indexOf(end.first)
                    if (si < 0 || ei < 0 || ei < si) {
                        walkFile(z, startPath, startBlock, Int.MAX_VALUE, imageDir, emit)
                    } else {
                        for (i in si..ei) {
                            val from = if (i == si) startBlock else 0
                            val to = if (i == ei) end.second else Int.MAX_VALUE
                            walkFile(z, order[i], from, to, imageDir, emit)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // 返回已解析部分
        }
        return out
    }

    private fun walkFile(
        z: ZipFile,
        path: String,
        startBlock: Int,
        endBlock: Int,
        imageDir: File?,
        emit: (ReaderBlock) -> Unit
    ) {
        if (startBlock >= endBlock) return
        val entry = z.getEntry(path) ?: return
        val doc = try {
            Jsoup.parse(ByteArrayInputStream(z.getInputStream(entry).readBytes()), null, "")
        } catch (e: Exception) {
            return
        }
        doc.select("script,style").remove()
        walkDoc(doc, startBlock, endBlock, imageDir, path, z, emit, null, null)
    }

    /**
     * 遍历文档产出段落/图片。块序号（block index）按块级元素出现顺序递增，
     * 目录扫描与正文读取都走这一个函数，保证两边编号一致。
     */
    private fun walkDoc(
        doc: Document,
        startBlock: Int,
        endBlock: Int,
        imageDir: File?,
        entryPath: String,
        zip: ZipFile?,
        emit: ((ReaderBlock) -> Unit)?,
        onBlock: ((Int, String, Boolean) -> Unit)?,
        anchors: MutableMap<String, Int>?
    ) {
        val body = doc.body() ?: return
        var counter = 0

        fun inRange(idx: Int) = idx >= startBlock && idx < endBlock

        fun emitText(idx: Int, text: String) {
            if (!inRange(idx)) return
            val t = text.trim().replace(Regex("\\s+"), "")
            if (t.isNotEmpty()) emit?.invoke(ReaderBlock.Text(t))
        }

        fun addImage(img: Element, idx: Int) {
            if (!inRange(idx) || imageDir == null || zip == null) return
            val raw = img.attr("src").substringBefore('?').trim()
            if (raw.isEmpty() || raw.startsWith("data:", true)) return
            val base = entryPath.substringBeforeLast('/', "")
            val combined = when {
                raw.startsWith("/") -> raw.trimStart('/')
                base.isEmpty() -> raw
                else -> "$base/$raw"
            }
            val norm = normalizePath(combined)
            val imgEntry = zEntry(zip, norm) ?: zEntry(zip, raw)
                ?: runCatching { zEntry(zip, java.net.URLDecoder.decode(norm, "UTF-8")) }.getOrNull()
                ?: return
            val ext = norm.substringAfterLast('.', "png").take(5).ifEmpty { "png" }
            val out = File(imageDir, "${raw.hashCode()}.$ext")
            try {
                if (!out.exists()) {
                    imageDir.mkdirs()
                    zip.getInputStream(zip.getEntry(imgEntry)!!).use { it.copyTo(out.outputStream()) }
                }
                if (out.length() > 0) emit?.invoke(ReaderBlock.Image(out.absolutePath))
            } catch (e: Exception) {
                // 单张图片失败不影响章节
            }
        }

        fun processBlock(el: Element) {
            val idx = counter++
            if (anchors != null) {
                el.attr("id").takeIf { it.isNotEmpty() }?.let { anchors.putIfAbsent(it, idx) }
                for (e in el.select("[id]")) {
                    val id = e.id()
                    if (id.isNotEmpty()) anchors.putIfAbsent(id, idx)
                }
            }
            onBlock?.invoke(idx, el.text(), el.selectFirst("a[href]") != null)
            if (!inRange(idx)) return
            val sb = StringBuilder()
            for (child in el.childNodes()) {
                when (child) {
                    is TextNode -> sb.append(child.text())
                    is Element -> when (child.tagName()) {
                        "img" -> {
                            emitText(idx, sb.toString()); sb.setLength(0); addImage(child, idx)
                        }
                        "br" -> {
                            emitText(idx, sb.toString()); sb.setLength(0)
                        }
                        else -> sb.append(child.wholeText())
                    }
                }
            }
            emitText(idx, sb.toString())
        }

        fun walk(node: Node, inherited: Int) {
            when (node) {
                is TextNode -> {
                    if (!inRange(inherited)) return
                    val t = node.text().trim().replace(Regex("\\s+"), "")
                    if (t.isNotEmpty()) emit?.invoke(ReaderBlock.Text(t))
                }
                is Element -> {
                    val tag = node.tagName()
                    when {
                        tag == "script" || tag == "style" -> return
                        tag == "img" -> addImage(node, inherited)
                        tag == "br" -> return
                        tag in BLOCK_TAGS -> processBlock(node)
                        else -> {
                            // 非块级元素也可能挂锚点（如裸 <a id="p16"></a>）
                            if (anchors != null) {
                                node.attr("id").takeIf { it.isNotEmpty() }
                                    ?.let { anchors.putIfAbsent(it, inherited) }
                            }
                            node.childNodes().forEach { walk(it, inherited) }
                        }
                    }
                }
            }
        }

        body.childNodes().forEach { walk(it, 0) }
    }

    // ---------------------------------------------------------------- 描述符

    private fun descriptor(path: String, block: Int): String =
        buildString {
            append(URL_PREFIX).append(path)
            if (block > 0) append(BLOCK_SEP).append(block)
        }

    private fun parseDescriptor(desc: String): Pair<String, Int> {
        var s = desc
        if (s.startsWith(URL_PREFIX)) s = s.removePrefix(URL_PREFIX)
        val i = s.lastIndexOf(BLOCK_SEP)
        if (i <= 0) return s to 0
        val block = s.substring(i + BLOCK_SEP.length).toIntOrNull() ?: return s to 0
        return s.substring(0, i) to block
    }

    /** 判断目录描述符是否由当前版本解析器生成（用于老书自动重新解析） */
    fun isCurrentCatalog(chapters: List<Chapter>): Boolean =
        chapters.isNotEmpty() && chapters.all { it.url.startsWith(URL_PREFIX) }

    // ---------------------------------------------------------------- 封面

    /**
     * 提取封面图片到 outFile（约定路径，不入库、不改数据模型）。
     * 依次尝试：OPF meta[name=cover] → manifest properties=cover-image → id 含 cover → href 含 cover 的图片。
     */
    fun extractCover(file: File, outFile: File): Boolean = try {
        ZipFile(file).use { z ->
            val containerEntry = z.getEntry("META-INF/container.xml") ?: return false
            val containerXml = z.getInputStream(containerEntry).readBytes().decodeToString()
            val opfPath = Regex("full-path=[\"']([^\"']+)[\"']").find(containerXml)?.groupValues?.get(1)
                ?: return false
            val opfEntry = z.getEntry(opfPath) ?: return false
            val opfDir = opfPath.substringBeforeLast('/', "")
            val doc = Jsoup.parse(z.getInputStream(opfEntry).readBytes().decodeToString(), "http://opf/")
            val items = doc.select("item")

            var coverId: String? = doc.selectFirst("meta[name=cover]")?.attr("content")?.takeIf { it.isNotBlank() }
            if (coverId.isNullOrBlank()) {
                coverId = items.firstOrNull {
                    it.attr("properties").contains("cover-image", true)
                }?.attr("id")
            }
            if (coverId.isNullOrBlank()) {
                coverId = items.firstOrNull { it.attr("id").contains("cover", true) }?.attr("id")
            }
            var href = coverId?.let { id -> items.firstOrNull { it.attr("id") == id }?.attr("href") }
            if (href.isNullOrBlank()) {
                href = items.firstOrNull {
                    it.attr("media-type").startsWith("image/", true) &&
                            it.attr("href").contains("cover", true)
                }?.attr("href")
            }
            if (href.isNullOrBlank()) return false

            val candidates = listOfNotNull(
                href,
                if (opfDir.isEmpty()) null else "$opfDir/$href",
                runCatching { java.net.URLDecoder.decode(href, "UTF-8") }.getOrNull()
            )
            val entry = candidates.firstOrNull { z.getEntry(it) != null } ?: return false
            outFile.parentFile?.mkdirs()
            z.getInputStream(z.getEntry(entry)).use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
            outFile.length() > 0
        }
    } catch (e: Exception) {
        false
    }

    // ---------------------------------------------------------------- 工具

    private fun findOpfPath(z: ZipFile): String? {
        val container = z.getEntry("META-INF/container.xml") ?: return null
        val xml = z.getInputStream(container).readBytes().decodeToString()
        return Regex("full-path=[\"']([^\"']+)[\"']").find(xml)?.groupValues?.get(1)
    }

    /** 正文阅读顺序（跨文件续读时用来确定中间文件） */
    private fun spineOrder(z: ZipFile): List<String> {
        return try {
            val opfPath = findOpfPath(z) ?: return emptyList()
            val dir = opfPath.substringBeforeLast('/', "")
            val doc = readXml(z, opfPath) ?: return emptyList()
            val items = HashMap<String, String>()
            for (el in doc.select("item")) items[el.attr("id")] = el.attr("href")
            doc.select("itemref").mapNotNull { ref ->
                val href = items[ref.attr("idref")] ?: return@mapNotNull null
                entryOf(z, resolvePath(dir, href))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun readXml(z: ZipFile, path: String): Document? {
        return try {
            val entry = z.getEntry(path) ?: return null
            // 注意 Jsoup.parse(InputStream, charsetName, baseUri) 的参数顺序
            Jsoup.parse(ByteArrayInputStream(z.getInputStream(entry).readBytes()), null, "")
        } catch (e: Exception) {
            null
        }
    }

    private fun isHtml(path: String): Boolean {
        val p = path.lowercase()
        return p.endsWith(".html") || p.endsWith(".xhtml") || p.endsWith(".htm")
    }

    private fun zEntry(z: ZipFile, path: String): String? {
        if (path.isEmpty()) return null
        if (z.getEntry(path) != null) return path
        val decoded = runCatching { java.net.URLDecoder.decode(path, "UTF-8") }.getOrNull()
        return if (decoded != null && z.getEntry(decoded) != null) decoded else null
    }

    private fun entryOf(z: ZipFile, path: String): String? = zEntry(z, path)

    private fun resolvePath(dir: String, href: String): String {
        val clean = href.substringBefore('#').substringBefore('?')
        val joined = when {
            clean.startsWith("/") -> clean.trimStart('/')
            dir.isEmpty() -> clean
            else -> "$dir/$clean"
        }
        return normalizePath(joined)
    }

    private fun normalizePath(path: String): String {
        val parts = ArrayDeque<String>()
        for (seg in path.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(seg)
            }
        }
        return parts.joinToString("/")
    }

    private fun cleanText(t: String): String =
        t.replace('\u00A0', ' ').replace('\u3000', ' ').trim().replace(Regex("\\s+"), " ")

    private fun normalize(t: String): String = t.replace(Regex("[\\s\u3000]"), "")

    /** 标题定位键：优先取「第X章」这类前缀，否则取前 4 字 */
    private fun headingKey(title: String): String {
        val t = title.trim()
        val m = HEADING.find(t)
        if (m != null && m.range.first == 0) return normalize(m.value)
        return normalize(t.take(4))
    }

    private fun titleOf(z: ZipFile, path: String): String {
        return try {
            val entry = z.getEntry(path) ?: return "章节"
            val doc = Jsoup.parse(ByteArrayInputStream(z.getInputStream(entry).readBytes()), null, "")
            doc.selectFirst("h1,h2,h3,title")?.text()?.trim()?.takeIf { it.isNotEmpty() }
                ?: doc.body().text().take(20).trim().takeIf { it.isNotEmpty() }
                ?: "章节"
        } catch (e: Exception) {
            "章节"
        }
    }
}
