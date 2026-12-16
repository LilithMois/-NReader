package com.pure.reader.data

/** 自动推断出来的书源 */
data class BookSource(
    val id: String = "",            // 一般用 host
    val name: String = "",          // 站点名（自动提取）
    val homeUrl: String = "",       // 主页
    val searchUrlTemplate: String? = null, // 形如 https://x.com/search.php?keyword={key}
    val searchMethod: String = "GET",
    val searchParamName: String? = null,
    val searchPostBody: String? = null,    // POST 时 name={key}
    val extraParams: Map<String, String> = emptyMap(),
    val queryCharset: String = "UTF-8",    // 搜索词编码
    val chapterSelector: String? = null,   // 章节列表锚点 CSS 提示（可能为空则纯启发式）
    val contentSelector: String? = null,   // 正文容器 CSS 提示
    val createdAt: Long = System.currentTimeMillis(),
    // ---- v2 新增：管理属性 + Legado 规则 ----
    val enabled: Boolean = true,           // 停用后不参与搜索
    val sourceType: String = "legacy",     // legacy / legado
    val group: String = "",                // 书源分组（Legado bookSourceGroup）
    val rules: SourceRules = SourceRules() // Legado 规则子集
)

/** Legado 书源规则子集（CSS / JSONPath / 正则前缀），以 JSON 存入 Room 单列 */
data class SourceRules(
    val searchUrl: String? = null,
    val searchList: String? = null,
    val searchName: String? = null,
    val searchAuthor: String? = null,
    val searchBookUrl: String? = null,
    val searchCover: String? = null,   // Legado ruleSearch.coverUrl
    val chapterList: String? = null,
    val chapterName: String? = null,
    val chapterUrl: String? = null,
    val content: String? = null
)

data class Chapter(
    val title: String,
    val url: String          // 本地章节为空串，用 index 定位
)

/** 书架中的一本书 */
data class Book(
    val id: String = "",
    val title: String = "",
    val author: String = "",
    val sourceId: String? = null,   // null = 本地书
    val detailUrl: String? = null,  // 在线书详情页
    val isLocal: Boolean = false,
    val localPath: String? = null,
    val chapterIndex: Int = 0,
    val pageInChapter: Int = 0,
    val chapterCount: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
    /** 最近一次阅读时间（毫秒）。0 表示从未打开阅读；书架“最近阅读”排序据此，未读书按 addedAt 兜底。 */
    val lastReadAt: Long = 0L,
    /**
     * 在线书封面图地址：仅内存态用于“加入书架时下载封面”，不持久化（Room 无此列）。
     * 保存后封面已落到 data/epub_cover/{id.hashCode()}.jpg，UI 直接读文件。
     */
    val coverUrl: String? = null
) {
    companion object {
        /**
         * 阅读进度（0f~1f）：以「已读章数 / 总章数」计算，第一章为 1/chapterCount。
         * 无有效章节数时返回 null——UI 据此隐藏进度条，而不是错误地显示 0%。
         */
        fun progressOf(chapterIndex: Int, chapterCount: Int): Float? =
            if (chapterCount > 0)
                ((chapterIndex.coerceAtLeast(0) + 1).toFloat() / chapterCount).coerceIn(0f, 1f)
            else null
    }
}

/** 阅读进度 0f~1f；无章节数据返回 null */
fun Book.progressFraction(): Float? = Book.progressOf(chapterIndex, chapterCount)

/** 多源搜索结果 */
data class SearchHit(
    val title: String,
    val author: String,
    val detailUrl: String,
    val sourceId: String,
    val sourceName: String,
    /** 章节总数；-1 表示搜索阶段未知（点击或后台补全后再填） */
    val chapterCount: Int = -1,
    /** 封面图地址（搜索结果行内的图片）；为空表示没拿到，UI 回退显示完整书名 */
    val coverUrl: String? = null
)

/** 章节目录缓存（按书存文件） */
data class Catalog(val bookId: String, val chapters: List<Chapter>)

/** 阅读器全局设置 */
data class ReaderSettings(
    val fontSizeSp: Int = 19,
    val lineSpacing: Float = 1.4f,
    val paraSpacing: Float = 0.6f,  // 段距倍数（相对一个基本行高），旧版本无此字段
    val theme: Int = 0,  // 0 白天 1 护眼 2 夜间
    val scrollMode: Boolean = false,  // 阅读模式：false 左右翻页 / true 上下滚动
    val firstLineIndent: Boolean = true,
    val brightness: Float = -1f,  // 阅读亮度 0.05~1，-1 跟随系统
    // 是否显示 epub 正文内嵌图片。默认关闭：实测内嵌图多为营销腰封/二维码引流，
    // 与"过滤广告"定位冲突；用户可在阅读设置中按需开启。老版本 JSON 无此字段，Gson 反序列化为 false。
    val showEpubImages: Boolean = false,
    /** 新手操作提示是否已展示过。老版本 JSON 无此字段，Gson 反序列化为 false，升级后首次进入提示一次。 */
    val tipShown: Boolean = false,
    /**
     * 阅读模式之三：瀑布流无限滚动。true 时上下方向连续拼接正文（向下接下一章、向上接上一章），
     * 覆盖 scrollMode 的取值。老版本 JSON 无此字段，Gson 反序列化为 false，保持原有两种模式行为不变。
     */
    val streamMode: Boolean = false
)

data class AnalyzeResult(
    val ok: Boolean,
    val message: String,
    val source: BookSource? = null,
    val sampleHits: List<SearchHit> = emptyList(),
    // 如果贴的是书籍详情页链接，会同时推出书源和这本书
    val bookTitle: String? = null,
    val bookAuthor: String? = null,
    val detailUrl: String? = null,
    // 识别成书时附带章节目录（UI 直接入书架，无需二次抓取）
    val chapters: List<Chapter> = emptyList(),
    // 详情页封面图地址（拿不到为 null，书架回退显示完整书名）
    val coverUrl: String? = null
)
