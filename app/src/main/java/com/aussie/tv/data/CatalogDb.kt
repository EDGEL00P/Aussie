package com.aussie.tv.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Structured offline-first cache/TTL store (Room-ready schema, manual SQLite impl so no KSP is required).
 * Tables: shelf_items, title_details, episodes, watch_progress, resolved_links.
 */
class CatalogDb(context: Context) : SQLiteOpenHelper(context.applicationContext, "catalog.db", null, 1) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.execSQL("PRAGMA synchronous = NORMAL")
        db.execSQL("PRAGMA busy_timeout = 5000")
    }

    companion object {
        @Volatile private var instance: CatalogDb? = null
        fun get(context: Context): CatalogDb = instance ?: synchronized(this) {
            instance ?: CatalogDb(context.applicationContext).also { instance = it }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS shelf_items(
              shelfKey TEXT NOT NULL,
              page INTEGER NOT NULL,
              idx INTEGER NOT NULL,
              cardId INTEGER NOT NULL,
              type TEXT NOT NULL,
              title TEXT NOT NULL,
              poster TEXT,
              backdrop TEXT,
              overview TEXT,
              year TEXT,
              rating REAL NOT NULL,
              imdbId TEXT,
              fetchedAt INTEGER NOT NULL,
              PRIMARY KEY(shelfKey,page,idx)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS title_details(
              cardKey TEXT PRIMARY KEY,
              payload TEXT NOT NULL,
              fetchedAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS episodes(
              cardKey TEXT NOT NULL,
              season INTEGER NOT NULL,
              payload TEXT NOT NULL,
              fetchedAt INTEGER NOT NULL,
              PRIMARY KEY(cardKey,season)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS watch_progress(
              mediaKey TEXT PRIMARY KEY,
              mediaType TEXT,
              positionMs INTEGER NOT NULL,
              durationMs INTEGER NOT NULL,
              watched INTEGER NOT NULL,
              updatedAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS resolved_links(
              linkKey TEXT PRIMARY KEY,
              url TEXT NOT NULL,
              headersJson TEXT,
              updatedAt INTEGER NOT NULL,
              expiresAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_shelf_key ON shelf_items(shelfKey,page,idx)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_progress_updated ON watch_progress(updatedAt)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun clearShelf(shelfKey: String) {
        writableDatabase.delete("shelf_items", "shelfKey=?", arrayOf(shelfKey))
    }

    fun putShelfPage(shelfKey: String, page: Int, cards: List<TmdbCard>) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransactionNonExclusive()
        try {
            db.delete("shelf_items", "shelfKey=? AND page=?", arrayOf(shelfKey, page.toString()))
            cards.forEachIndexed { idx, c ->
                db.insertWithOnConflict(
                    "shelf_items", null,
                    ContentValues().apply {
                        put("shelfKey", shelfKey)
                        put("page", page)
                        put("idx", idx)
                        put("cardId", c.id)
                        put("type", c.type)
                        put("title", c.title)
                        put("poster", c.poster)
                        put("backdrop", c.backdrop)
                        put("overview", c.overview)
                        put("year", c.year)
                        put("rating", c.rating)
                        put("imdbId", c.imdbId)
                        put("fetchedAt", now)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getShelfPage(shelfKey: String, page: Int, maxAgeMs: Long): List<TmdbCard>? {
        val db = readableDatabase
        val minTs = if (maxAgeMs > 0) System.currentTimeMillis() - maxAgeMs else 0L
        db.rawQuery(
            "SELECT cardId,type,title,poster,backdrop,overview,year,rating,imdbId,fetchedAt FROM shelf_items WHERE shelfKey=? AND page=? ORDER BY idx ASC",
            arrayOf(shelfKey, page.toString()),
        ).use { c ->
            if (!c.moveToFirst()) return null
            val fetchedAt = c.getLong(9)
            if (maxAgeMs > 0 && fetchedAt < minTs) return null
            val out = ArrayList<TmdbCard>()
            do {
                out += TmdbCard(
                    id = c.getLong(0),
                    type = c.getString(1),
                    title = c.getString(2),
                    poster = c.getStringOrNull(3),
                    backdrop = c.getStringOrNull(4),
                    overview = c.getString(5) ?: "",
                    year = c.getString(6) ?: "",
                    rating = c.getDouble(7),
                    imdbId = c.getStringOrNull(8),
                )
            } while (c.moveToNext())
            return out.takeIf { it.isNotEmpty() }
        }
    }

    fun getShelfPageStale(shelfKey: String, page: Int): List<TmdbCard>? = getShelfPage(shelfKey, page, 0L)

    fun putDetail(cardKey: String, payload: String) {
        writableDatabase.insertWithOnConflict(
            "title_details", null,
            ContentValues().apply {
                put("cardKey", cardKey)
                put("payload", payload)
                put("fetchedAt", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun getDetail(cardKey: String, maxAgeMs: Long): String? = getPayload("title_details", "cardKey", cardKey, maxAgeMs)

    fun putEpisodes(cardKey: String, season: Int, payload: String) {
        writableDatabase.insertWithOnConflict(
            "episodes", null,
            ContentValues().apply {
                put("cardKey", cardKey)
                put("season", season)
                put("payload", payload)
                put("fetchedAt", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun getEpisodes(cardKey: String, season: Int, maxAgeMs: Long): String? {
        val db = readableDatabase
        val minTs = if (maxAgeMs > 0) System.currentTimeMillis() - maxAgeMs else 0L
        db.rawQuery(
            "SELECT payload,fetchedAt FROM episodes WHERE cardKey=? AND season=? LIMIT 1",
            arrayOf(cardKey, season.toString()),
        ).use { c ->
            if (!c.moveToFirst()) return null
            val fetchedAt = c.getLong(1)
            if (maxAgeMs > 0 && fetchedAt < minTs) return null
            return c.getString(0)
        }
    }

    fun putProgress(mediaKey: String, mediaType: String?, positionMs: Long, durationMs: Long, watched: Boolean) {
        writableDatabase.insertWithOnConflict(
            "watch_progress", null,
            ContentValues().apply {
                put("mediaKey", mediaKey)
                put("mediaType", mediaType)
                put("positionMs", positionMs)
                put("durationMs", durationMs)
                put("watched", if (watched) 1 else 0)
                put("updatedAt", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun getProgress(mediaKey: String): ProgressRow? {
        readableDatabase.rawQuery(
            "SELECT positionMs,durationMs,watched,updatedAt FROM watch_progress WHERE mediaKey=? LIMIT 1",
            arrayOf(mediaKey),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return ProgressRow(c.getLong(0), c.getLong(1), c.getInt(2) == 1, c.getLong(3))
        }
    }

    data class ProgressRow(val positionMs: Long, val durationMs: Long, val watched: Boolean, val updatedAt: Long)

    fun putResolvedLink(linkKey: String, url: String, headersJson: String?, expiresAt: Long) {
        writableDatabase.insertWithOnConflict(
            "resolved_links", null,
            ContentValues().apply {
                put("linkKey", linkKey)
                put("url", url)
                put("headersJson", headersJson)
                put("updatedAt", System.currentTimeMillis())
                put("expiresAt", expiresAt)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun getResolvedLink(linkKey: String, nowMs: Long = System.currentTimeMillis()): ResolvedLinkRow? {
        readableDatabase.rawQuery(
            "SELECT url,headersJson,updatedAt,expiresAt FROM resolved_links WHERE linkKey=? AND expiresAt>? LIMIT 1",
            arrayOf(linkKey, nowMs.toString()),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return ResolvedLinkRow(c.getString(0), c.getStringOrNull(1), c.getLong(2), c.getLong(3))
        }
    }

    fun pruneExpiredLinks(nowMs: Long = System.currentTimeMillis()) {
        writableDatabase.delete("resolved_links", "expiresAt<=?", arrayOf(nowMs.toString()))
    }

    fun deleteResolvedLink(linkKey: String) {
        writableDatabase.delete("resolved_links", "linkKey=?", arrayOf(linkKey))
    }

    data class ResolvedLinkRow(val url: String, val headersJson: String?, val updatedAt: Long, val expiresAt: Long)

    private fun getPayload(table: String, keyCol: String, key: String, maxAgeMs: Long): String? {
        val db = readableDatabase
        val minTs = if (maxAgeMs > 0) System.currentTimeMillis() - maxAgeMs else 0L
        db.rawQuery("SELECT payload,fetchedAt FROM $table WHERE $keyCol=? LIMIT 1", arrayOf(key)).use { c ->
            if (!c.moveToFirst()) return null
            val fetchedAt = c.getLong(1)
            if (maxAgeMs > 0 && fetchedAt < minTs) return null
            return c.getString(0)
        }
    }

    private fun android.database.Cursor.getStringOrNull(index: Int): String? =
        if (isNull(index)) null else getString(index)
}
