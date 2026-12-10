package com.pure.reader.ui.reader

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.pure.reader.data.ReaderBlock

/**
 * 分页引擎：把章节内容切成一页页的行，支持文字段落与 epub 内嵌图片。
 * 与 View 完全解耦，可在后台线程调用（配合 Compose HorizontalPager 使用）。
 *
 * 排版规则：
 * - 每段首行缩进两个全角空格；
 * - 段与段之间留出段间距（段末行下方追加 extraAfterPx）；
 * - 图片独占一块高度，前后留白，且不跨页拆分。
 */
object Paginator {

    /** 一行正文；图片行以 imagePath != null 标识，imageHeightPx 为其占用高度 */
    data class Line(
        val text: String,
        val extraAfterPx: Int = 0,
        val imagePath: String? = null,
        val imageHeightPx: Int = 0,
        val extraBeforePx: Int = 0
    )

    data class Page(val lines: List<Line>)

    /**
     * @param blocks           章节内容块（文字/图片）
     * @param textSizePx       正文字号（像素）
     * @param contentWidthPx   内容区宽度（像素，已扣除边距）
     * @param contentHeightPx  内容区高度（像素，已扣除边距）
     * @param lineSpacingMult  行距倍数
     * @param paraSpacingMult  段距倍数（相对一个基本行高，段末追加）
     */
    fun paginate(
        blocks: List<ReaderBlock>,
        textSizePx: Float,
        contentWidthPx: Int,
        contentHeightPx: Int,
        lineSpacingMult: Float,
        paraSpacingMult: Float = 0.6f
    ): List<Page> {
        if (contentWidthPx <= 0 || contentHeightPx <= 0 || blocks.isEmpty()) return emptyList()
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = textSizePx }
        val lineHeight = (paint.fontSpacing * lineSpacingMult).toInt().coerceAtLeast(1)
        val paraSpacing = (paint.fontSpacing * paraSpacingMult).toInt().coerceAtLeast(0)

        val flat = ArrayList<Line>()
        for (block in blocks) {
            when (block) {
                is ReaderBlock.Text -> {
                    val text = if (block.text.isNotBlank()) "\u3000\u3000" + block.text else " "
                    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, contentWidthPx)
                        .setLineSpacing(0f, lineSpacingMult)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setIncludePad(false)
                        .build()
                    val last = layout.lineCount - 1
                    for (i in 0..last) {
                        val seg = text.substring(layout.getLineStart(i), layout.getLineEnd(i)).trimEnd('\n')
                        if (seg.isNotBlank()) {
                            flat.add(Line(seg, if (i == last) paraSpacing else 0))
                        }
                    }
                }
                is ReaderBlock.Image -> {
                    // 图片按 1.45:1 的宽高比预估，最高不超过页面 55%，避免撑满整页
                    val maxH = (contentHeightPx * 0.55f).toInt().coerceAtLeast(1)
                    val h = (contentWidthPx / 1.45f).toInt().coerceIn(1, maxH)
                    flat.add(
                        Line(
                            text = "",
                            extraAfterPx = paraSpacing,
                            imagePath = block.path,
                            imageHeightPx = h,
                            extraBeforePx = paraSpacing
                        )
                    )
                }
            }
        }

        // 按高度精确装箱分页：一行放不下就换页，段末行带出段距
        val pages = ArrayList<Page>()
        var cur = ArrayList<Line>(64)
        var used = 0
        for (line in flat) {
            val h = line.extraBeforePx +
                    (if (line.imagePath != null) line.imageHeightPx else lineHeight) +
                    line.extraAfterPx
            if (used + h > contentHeightPx && cur.isNotEmpty()) {
                pages.add(Page(cur))
                cur = ArrayList(64)
                used = 0
            }
            cur.add(line)
            used += h
        }
        if (cur.isNotEmpty()) pages.add(Page(cur))
        return pages
    }
}
