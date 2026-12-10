package com.pure.reader

import android.app.Application
import com.pure.reader.data.Store
import com.pure.reader.di.AppContainer

/**
 * 应用入口：负责初始化全局依赖容器与持久化层。
 * 原先这些初始化散落在 MainActivity.onCreate，现统一收敛到这里。
 */
class PureReaderApp : Application() {

    /** 全局依赖容器（手动 DI，避免引入 Hilt/Koin 等重依赖） */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        container = AppContainer(this)
    }
}
