package com.pure.reader.di

import android.content.Context
import com.pure.reader.data.local.AppDatabase
import com.pure.reader.data.repository.BookRepository
import com.pure.reader.data.repository.SettingsRepository
import com.pure.reader.data.repository.SourceRepository

/**
 * 轻量依赖容器：集中创建 Room 数据库与 Repository 实例。
 * 后续如需替换为 Hilt 等 DI 框架，只需改这里，UI 层无感知。
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: AppDatabase by lazy { AppDatabase.build(appContext) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(database) }
    val sourceRepository: SourceRepository by lazy { SourceRepository(appContext, database) }
    val bookRepository: BookRepository by lazy { BookRepository(appContext, database) }
}
