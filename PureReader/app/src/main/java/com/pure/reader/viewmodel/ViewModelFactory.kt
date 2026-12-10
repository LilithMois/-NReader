package com.pure.reader.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.pure.reader.di.AppContainer

/**
 * 统一 ViewModel 工厂：把 AppContainer 中的 Repository 注入到各 ViewModel。
 * 在 NavHost 中通过此工厂创建，UI 层无需知道 Repository 的存在。
 */
class ViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(AppViewModel::class.java) -> AppViewModel(
                container.bookRepository,
                container.sourceRepository,
                container.settingsRepository
            ) as T

            modelClass.isAssignableFrom(ReaderViewModel::class.java) -> ReaderViewModel(
                container.bookRepository,
                container.sourceRepository,
                container.settingsRepository
            ) as T

            modelClass.isAssignableFrom(SearchViewModel::class.java) -> SearchViewModel(
                container.sourceRepository,
                container.bookRepository
            ) as T

            modelClass.isAssignableFrom(SourceViewModel::class.java) -> SourceViewModel(
                container.sourceRepository
            ) as T

            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
