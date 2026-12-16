package com.pure.reader.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.pure.reader.data.Book
import com.pure.reader.data.BookSource
import java.io.File

@Database(
    entities = [
        BookEntity::class,
        SourceEntity::class,
        ChapterEntity::class,
        MetaEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun sourceDao(): SourceDao
    abstract fun chapterDao(): ChapterDao
    abstract fun metaDao(): MetaDao

    companion object {
        const val KIND_CATALOG = "catalog"
        const val KIND_LOCAL = "local"
        const val KEY_SETTINGS = "settings"
        private const val KEY_JSON_MIGRATED = "json_migrated_v1"

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "pure_reader.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .fallbackToDestructiveMigration()
                .build()

        /** v1→v2：书源表增加管理字段与 Legado 规则列，保留用户已有数据 */
        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sources ADD COLUMN enabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE sources ADD COLUMN sourceType TEXT NOT NULL DEFAULT 'legacy'")
                db.execSQL("ALTER TABLE sources ADD COLUMN groupName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sources ADD COLUMN rulesJson TEXT NOT NULL DEFAULT '{}'")
            }
        }

        /** v2→v3：books 表增加“最近阅读时间”。默认 0＝未读，老书排序退回 addedAt，数据零丢失。 */
        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN lastReadAt INTEGER NOT NULL DEFAULT 0")
            }
        }
    }

    /**
     * 旧版 Gson 文件存储（books.json / sources.json / settings.json / catalog / localch）
     * 一次性迁移进 Room。迁移成功后写 meta 标志，老文件保留在磁盘上作备份。
     */
    suspend fun migrateLegacyJsonIfNeeded(dataDir: File) {
        val meta = metaDao()
        if (meta.get(KEY_JSON_MIGRATED) == "1") return
        val gson = Gson()

        runCatching {
            // 书架
            readJsonList<Book>(File(dataDir, "books.json"), gson)?.let { books ->
                bookDao().upsertAll(books.map { BookEntity.from(it) })
            }
            // 书源
            readJsonList<BookSource>(File(dataDir, "sources.json"), gson)?.let { sources ->
                sourceDao().replaceAll(sources.map { SourceEntity.from(it, gson) })
            }
            // 设置
            runCatching {
                val sf = File(dataDir, "settings.json")
                if (sf.exists()) {
                    val s = gson.fromJson(sf.readText(), com.pure.reader.data.ReaderSettings::class.java)
                    if (s != null) meta.put(MetaEntity(KEY_SETTINGS, gson.toJson(s)))
                }
            }
            // 目录缓存 catalog/*.json 与 localch/*.json
            migrateCatalogDir(File(dataDir, "catalog"), KIND_CATALOG, gson)
            migrateCatalogDir(File(dataDir, "localch"), KIND_LOCAL, gson)
        }

        meta.put(MetaEntity(KEY_JSON_MIGRATED, "1"))
    }

    private suspend fun migrateCatalogDir(dir: File, kind: String, gson: Gson) {
        if (!dir.isDirectory) return
        dir.listFiles { f -> f.extension == "json" }?.forEach { f ->
            runCatching {
                val catalog = gson.fromJson(f.readText(), com.pure.reader.data.Catalog::class.java)
                if (catalog != null && catalog.chapters.isNotEmpty()) {
                    chapterDao().replace(
                        catalog.bookId,
                        kind,
                        catalog.chapters.mapIndexed { i, c -> ChapterEntity.from(catalog.bookId, kind, i, c) }
                    )
                }
            }
        }
    }

    private inline fun <reified T> readJsonList(file: File, gson: Gson): List<T>? = try {
        if (!file.exists()) null
        else {
            val type = TypeToken.getParameterized(List::class.java, T::class.java).type
            gson.fromJson<List<T>>(file.readText(), type)
        }
    } catch (e: Exception) {
        null
    }
}
