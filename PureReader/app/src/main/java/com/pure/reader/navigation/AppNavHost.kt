package com.pure.reader.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.pure.reader.PureReaderApp
import com.pure.reader.ui.importscreen.ImportScreen
import com.pure.reader.ui.reader.ReaderScreen
import com.pure.reader.ui.search.SearchScreen
import com.pure.reader.ui.shelf.ShelfScreen
import com.pure.reader.ui.source.SourceScreen
import com.pure.reader.viewmodel.AppViewModel
import com.pure.reader.viewmodel.ReaderViewModel
import com.pure.reader.viewmodel.SearchViewModel
import com.pure.reader.viewmodel.SourceViewModel
import com.pure.reader.viewmodel.ViewModelFactory

/**
 * 统一导航宿主：集中组装 ViewModel 与各屏幕，管理返回栈。
 * 替代原先 MainActivity 里手写 when(screen) 的分散导航。
 */
@Composable
fun AppNavHost() {
    val context = LocalContext.current
    val app = context.applicationContext as PureReaderApp
    val factory = remember { ViewModelFactory(app.container) }
    val appVM: AppViewModel = viewModel(factory = factory)

    val books by appVM.books.collectAsStateWithLifecycle()
    val sources by appVM.sources.collectAsStateWithLifecycle()
    val settings by appVM.settings.collectAsStateWithLifecycle()
    val coverRevision by appVM.coverRevision.collectAsStateWithLifecycle()

    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = Routes.SHELF) {
        composable(Routes.SHELF) {
            val shelfImportVM: SourceViewModel = viewModel(factory = factory)
            ShelfScreen(
                books = books,
                importVM = shelfImportVM,
                coverRevision = coverRevision,
                onOpenBook = { navController.navigate(Routes.reader(it.id)) },
                onDeleteBook = { appVM.deleteBook(it) },
                onAddSources = { appVM.addSources(it) },
                onAddBookWithCatalog = { book, chapters ->
                    if (appVM.addBookDistinct(book)) appVM.saveCatalog(book.id, chapters)
                },
                onGoSources = { navController.navigate(Routes.SOURCES) },
                onGoSearch = { navController.navigate(Routes.SEARCH) },
                onImportLocal = { navController.navigate(Routes.IMPORT) }
            )
        }

        composable(Routes.SOURCES) {
            val sourceVM: SourceViewModel = viewModel(factory = factory)
            SourceScreen(
                sources = sources,
                vm = sourceVM,
                onAddSources = { appVM.addSources(it) },
                onDeleteSource = { appVM.deleteSource(it) },
                onDeleteSources = { appVM.deleteSources(it) },
                onSetSourceEnabled = { s, enabled -> appVM.setSourceEnabled(s, enabled) },
                onAddBookWithCatalog = { book, chapters ->
                    if (appVM.addBookDistinct(book)) appVM.saveCatalog(book.id, chapters)
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.SEARCH) {
            val searchVM: SearchViewModel = viewModel(factory = factory)
            SearchScreen(
                sources = sources.filter { it.enabled },
                vm = searchVM,
                onAddBook = { appVM.addBook(it) },
                onOpenBook = { navController.navigate(Routes.reader(it.id)) },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.IMPORT) {
            ImportScreen(
                onImported = { appVM.addBook(it) },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.READER) { entry ->
            val bookId = entry.arguments?.getString(Routes.BOOK_ID_ARG)
            val book = books.firstOrNull { it.id == bookId }
            if (book != null) {
                val readerVM: ReaderViewModel = viewModel(factory = factory)
                LaunchedEffect(book.id) {
                    readerVM.onProgress = { appVM.updateBook(it) }
                    readerVM.initialize(book, settings.showEpubImages)
                }
                ReaderScreen(
                    book = book,
                    settings = settings,
                    onSettingsChange = { appVM.updateSettings(it) },
                    vm = readerVM,
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }
}
