package com.pure.reader.navigation

/** 集中定义导航路由，避免字符串散落在各 Composable */
object Routes {
    const val SHELF = "shelf"
    const val SOURCES = "sources"
    const val SEARCH = "search"
    const val IMPORT = "import"
    const val READER = "reader/{bookId}"

    fun reader(bookId: String) = "reader/$bookId"
    const val BOOK_ID_ARG = "bookId"
}
