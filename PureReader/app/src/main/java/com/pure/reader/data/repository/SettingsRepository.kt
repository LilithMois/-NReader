package com.pure.reader.data.repository

import com.google.gson.Gson
import com.pure.reader.data.ReaderSettings
import com.pure.reader.data.local.AppDatabase
import com.pure.reader.data.local.MetaEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 设置数据仓库：设置存 Room meta 表（JSON），读写与旧版本字段迁移封装在 IO 线程 */
class SettingsRepository(private val db: AppDatabase) {

    /** 读取设置，并在此统一处理老版本字段迁移 */
    suspend fun load(): ReaderSettings = withContext(Dispatchers.IO) {
        val raw = db.metaDao().get(AppDatabase.KEY_SETTINGS)
        val s = if (raw.isNullOrEmpty()) ReaderSettings()
        else try {
            Gson().fromJson(raw, ReaderSettings::class.java) ?: ReaderSettings()
        } catch (e: Exception) {
            ReaderSettings()
        }
        var x = s
        // 旧版本行距固定 1.0（偏挤），升级后一次性迁移
        if (x.lineSpacing < 1.15f) x = x.copy(lineSpacing = 1.4f)
        // 旧版本无段距字段（反序列化缺省 0），迁移
        if (x.paraSpacing <= 0.01f) x = x.copy(paraSpacing = 0.6f)
        x
    }

    suspend fun save(settings: ReaderSettings) = withContext(Dispatchers.IO) {
        db.metaDao().put(MetaEntity(AppDatabase.KEY_SETTINGS, Gson().toJson(settings)))
    }
}
