package com.pure.reader.data

import android.content.Context
import java.io.File

/**
 * 文件级缓存：正文文本缓存 + 预装标志。
 * 结构化数据（书架/书源/目录/设置）已迁移到 Room，见 data.local 包。
 */
object Store {
    private lateinit var dir: File

    fun init(context: Context) {
        dir = File(context.filesDir, "data").apply { mkdirs() }
    }

    private fun cacheDir(kind: String) = File(dir, kind).apply { mkdirs() }

    @Synchronized
    fun loadContent(key: String): String? {
        val f = File(cacheDir("content"), key.hashCode().toString())
        return if (f.exists()) f.readText() else null
    }

    @Synchronized
    fun saveContent(key: String, text: String) {
        try { File(cacheDir("content"), key.hashCode().toString()).writeText(text) } catch (e: Exception) {}
    }

    @Synchronized
    fun isPreinstalledDone(): Boolean = File(dir, "preinstalled.flag").exists()

    @Synchronized
    fun markPreinstalledDone() {
        try { File(dir, "preinstalled.flag").writeText("ok") } catch (e: Exception) {}
    }
}
