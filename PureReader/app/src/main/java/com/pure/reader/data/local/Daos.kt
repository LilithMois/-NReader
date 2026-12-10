package com.pure.reader.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY addedAt DESC")
    suspend fun getAll(): List<BookEntity>

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun getById(id: String): BookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(book: BookEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(books: List<BookEntity>)

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun delete(id: String)

    /** 去重添加：同书名+作者+书源视为同一本书 */
    @Query(
        "SELECT * FROM books WHERE title = :title AND author = :author " +
            "AND ((:sourceId IS NULL AND sourceId IS NULL) OR sourceId = :sourceId) LIMIT 1"
    )
    suspend fun findSame(title: String, author: String, sourceId: String?): BookEntity?

    @Transaction
    suspend fun insertIfAbsent(book: BookEntity): Boolean {
        if (findSame(book.title, book.author, book.sourceId) != null) return false
        upsert(book)
        return true
    }

    @Query("DELETE FROM books")
    suspend fun clear()
}

@Dao
interface SourceDao {
    @Query("SELECT * FROM sources ORDER BY createdAt ASC")
    suspend fun getAll(): List<SourceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(sources: List<SourceEntity>)

    @Query("DELETE FROM sources")
    suspend fun clear()

    @Transaction
    suspend fun replaceAll(sources: List<SourceEntity>) {
        clear()
        upsertAll(sources)
    }
}

@Dao
interface ChapterDao {
    @Query("SELECT * FROM chapters WHERE bookId = :bookId AND kind = :kind ORDER BY idx ASC")
    suspend fun load(bookId: String, kind: String): List<ChapterEntity>

    @Query("DELETE FROM chapters WHERE bookId = :bookId AND kind = :kind")
    suspend fun clear(bookId: String, kind: String)

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    suspend fun deleteAllForBook(bookId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chapters: List<ChapterEntity>)

    @Transaction
    suspend fun replace(bookId: String, kind: String, chapters: List<ChapterEntity>) {
        clear(bookId, kind)
        insertAll(chapters)
    }
}

@Dao
interface MetaDao {
    @Query("SELECT value FROM meta WHERE `key` = :key")
    suspend fun get(key: String): String?

    @Query("SELECT value FROM meta WHERE `key` = :key")
    fun observe(key: String): kotlinx.coroutines.flow.Flow<String?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: MetaEntity)
}
