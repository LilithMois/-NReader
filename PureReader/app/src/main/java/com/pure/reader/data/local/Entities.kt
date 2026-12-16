package com.pure.reader.data.local

import com.pure.reader.data.Book
import com.pure.reader.data.BookSource
import com.pure.reader.data.Chapter
import androidx.room.Entity
import androidx.room.PrimaryKey

/** 书架书 */
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: String,
    val title: String,
    val author: String,
    val sourceId: String?,
    val detailUrl: String?,
    val isLocal: Boolean,
    val localPath: String?,
    val chapterIndex: Int,
    val pageInChapter: Int,
    val chapterCount: Int,
    val addedAt: Long,
    val lastReadAt: Long = 0L
) {
    fun toModel() = Book(
        id = id, title = title, author = author, sourceId = sourceId,
        detailUrl = detailUrl, isLocal = isLocal, localPath = localPath,
        chapterIndex = chapterIndex, pageInChapter = pageInChapter,
        chapterCount = chapterCount, addedAt = addedAt,
        lastReadAt = lastReadAt
    )

    companion object {
        fun from(b: Book) = BookEntity(
            id = b.id, title = b.title, author = b.author, sourceId = b.sourceId,
            detailUrl = b.detailUrl, isLocal = b.isLocal, localPath = b.localPath,
            chapterIndex = b.chapterIndex, pageInChapter = b.pageInChapter,
            chapterCount = b.chapterCount, addedAt = b.addedAt,
            lastReadAt = b.lastReadAt
        )
    }
}

/** 书源（extraParams 以 JSON 存 TEXT 列） */
@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val homeUrl: String,
    val searchUrlTemplate: String?,
    val searchMethod: String,
    val searchParamName: String?,
    val searchPostBody: String?,
    val extraParamsJson: String,
    val queryCharset: String,
    val chapterSelector: String?,
    val contentSelector: String?,
    val createdAt: Long,
    val enabled: Boolean = true,
    val sourceType: String = "legacy",
    val groupName: String = "",
    val rulesJson: String = "{}"
) {
    fun toModel(gson: com.google.gson.Gson): BookSource = try {
        val params: Map<String, String> = gson.fromJson(
            extraParamsJson,
            com.google.gson.reflect.TypeToken.getParameterized(Map::class.java, String::class.java, String::class.java).type
        ) ?: emptyMap()
        val rules = try {
            gson.fromJson(rulesJson, com.pure.reader.data.SourceRules::class.java)
                ?: com.pure.reader.data.SourceRules()
        } catch (e: Exception) { com.pure.reader.data.SourceRules() }
        BookSource(
            id = id, name = name, homeUrl = homeUrl,
            searchUrlTemplate = searchUrlTemplate, searchMethod = searchMethod,
            searchParamName = searchParamName, searchPostBody = searchPostBody,
            extraParams = params, queryCharset = queryCharset,
            chapterSelector = chapterSelector, contentSelector = contentSelector,
            createdAt = createdAt, enabled = enabled, sourceType = sourceType,
            group = groupName, rules = rules
        )
    } catch (e: Exception) {
        BookSource(id = id, name = name, homeUrl = homeUrl, createdAt = createdAt)
    }

    companion object {
        fun from(s: BookSource, gson: com.google.gson.Gson) = SourceEntity(
            id = s.id, name = s.name, homeUrl = s.homeUrl,
            searchUrlTemplate = s.searchUrlTemplate, searchMethod = s.searchMethod,
            searchParamName = s.searchParamName, searchPostBody = s.searchPostBody,
            extraParamsJson = gson.toJson(s.extraParams),
            queryCharset = s.queryCharset, chapterSelector = s.chapterSelector,
            contentSelector = s.contentSelector, createdAt = s.createdAt,
            enabled = s.enabled, sourceType = s.sourceType,
            groupName = s.group, rulesJson = gson.toJson(s.rules)
        )
    }
}

/** 目录 / 本地书章节缓存。kind: "catalog"=在线书目录, "local"=本地书章节 */
@Entity(tableName = "chapters", primaryKeys = ["bookId", "idx"])
data class ChapterEntity(
    val bookId: String,
    val idx: Int,
    val kind: String,
    val title: String,
    val url: String
) {
    fun toModel() = Chapter(title = title, url = url)

    companion object {
        fun from(bookId: String, kind: String, idx: Int, c: Chapter) =
            ChapterEntity(bookId = bookId, idx = idx, kind = kind, title = c.title, url = c.url)
    }
}

/** 简单键值表：设置（JSON）、迁移标志等 */
@Entity(tableName = "meta")
data class MetaEntity(
    @PrimaryKey val key: String,
    val value: String
)
