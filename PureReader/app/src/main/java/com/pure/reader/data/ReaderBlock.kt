package com.pure.reader.data

/**
 * 正文块：一段文字，或 epub 内嵌的一张图片。
 *
 * 在线书源只会产出 Text（SourceEngine.cleanContent 主动丢弃所有 img），
 * 因此这里携带的图片路径只可能来自本地 epub —— 本地资源不联网、无追踪广告风险。
 */
sealed interface ReaderBlock {
    data class Text(val text: String) : ReaderBlock
    data class Image(val path: String) : ReaderBlock
}
