package com.pure.reader.source

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.FormBody
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

/** 抓取网页 + 自动编码识别（UTF-8 / GBK / GB18030） */
object WebFetcher {
    const val UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    data class Fetched(val finalUrl: String, val html: String, val charset: String)

    fun get(url: String, referer: String? = null): Fetched {
        val reqB = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
        if (referer != null) reqB.header("Referer", referer)
        client.newCall(reqB.build()).execute().use { resp ->
            val bytes = resp.body?.bytes() ?: byteArrayOf()
            val finalUrl = resp.request.url.toString()
            val html = decode(bytes, resp.header("Content-Type"))
            return Fetched(finalUrl, html.first, html.second)
        }
    }

    /** 抓取二进制（图片等）。referer 用于绕过部分站点的防盗链；失败返回 null */
    fun getBytes(url: String, referer: String? = null, maxBytes: Int = 4 * 1024 * 1024): ByteArray? = try {
        val reqB = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "image/avif,image/webp,image/*,*/*;q=0.8")
        if (referer != null) reqB.header("Referer", referer)
        client.newCall(reqB.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body ?: return null
            if (body.contentLength() > maxBytes) return null
            val bytes = body.bytes()
            if (bytes.size > maxBytes) null else bytes
        }
    } catch (e: Exception) {
        null
    }

    fun postForm(url: String, params: Map<String, String>): Fetched {        val body = FormBody.Builder()
        params.forEach { (k, v) -> body.add(k, v) }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .post(body.build())
            .build()
        client.newCall(req).execute().use { resp ->
            val bytes = resp.body?.bytes() ?: byteArrayOf()
            val finalUrl = resp.request.url.toString()
            val html = decode(bytes, resp.header("Content-Type"))
            return Fetched(finalUrl, html.first, html.second)
        }
    }

    /** 编码探测：header -> meta charset -> UTF-8 严格性 -> GBK 兜底 */
    fun decode(bytes: ByteArray, contentType: String?): Pair<String, String> {
        var charset = contentType?.let {
            Regex("charset=([\\w\\-]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
        }
        if (charset != null) {
            val s = tryDecode(bytes, charset)
            if (s != null) return s
        }
        // 从 HTML 头部找 meta charset
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
        val m = Regex("charset=[\"'\\s]*([\\w\\-]+)", RegexOption.IGNORE_CASE).find(head)
        charset = m?.groupValues?.get(1)
        if (charset != null && !charset.equals("UTF-8", true)) {
            val s = tryDecode(bytes, charset)
            if (s != null) return s
        }
        // UTF-8 严格解码，出现乱码替换符则回退 GBK
        val utf8 = String(bytes, Charsets.UTF_8)
        val bad = utf8.count { it == '\uFFFD' }
        if (bad == 0 || bad < bytes.size / 2000) return Pair(utf8, "UTF-8")
        val gbk = String(bytes, Charset.forName("GBK"))
        val gbkBad = gbk.count { it == '\uFFFD' }
        return if (gbkBad < bad) Pair(gbk, "GBK") else Pair(utf8, "UTF-8")
    }

    private fun tryDecode(bytes: ByteArray, charsetName: String): Pair<String, String>? {
        return try {
            val cs = Charset.forName(charsetName)
            val s = String(bytes, cs)
            // 若声明非 UTF-8 但解码出现大量替换符，视为声明错误
            val bad = s.count { it == '\uFFFD' }
            if (bad > bytes.size / 500 && !cs.equals(Charsets.UTF_8)) null
            else Pair(s, charsetName.uppercase())
        } catch (e: Exception) {
            null
        }
    }

    fun encodeQuery(key: String, charset: String): String = try {
        URLEncoder.encode(key, charset)
    } catch (e: Exception) {
        URLEncoder.encode(key, "UTF-8")
    }
}
