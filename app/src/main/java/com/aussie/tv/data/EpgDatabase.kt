package com.aussie.tv.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import java.io.File

/**
 * Guide rows live on disk, not in memory. XMLTV is streamed into these tables
 * as it arrives, and the screen asks for one window at a time. A guide with
 * 150,000 programmes therefore costs the same RAM as a small one.
 *
 * Each source is replaced in its own transaction: its old rows are deleted and
 * the new ones written inside one commit. A failed or cut-short download rolls
 * back, so the previous copy stays on screen. WAL lets the guide read while a
 * refresh writes.
 */
class EpgDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "epg.db", null, 3) {

    /** Bookkeeping for one XMLTV source, keyed by URL. */
    data class Source(
        val url: String,
        val label: String,
        val fetchedAt: Long,
        val signature: String,
        val programmes: Int,
        val failures: Int,
        val lastAttempt: Long,
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE sources (" +
                "url TEXT PRIMARY KEY, label TEXT NOT NULL, fetched_at INTEGER NOT NULL, " +
                "signature TEXT NOT NULL, programmes INTEGER NOT NULL, " +
                "failures INTEGER NOT NULL, last_attempt INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE channels (" +
                "source TEXT NOT NULL, id TEXT NOT NULL, names TEXT NOT NULL, icon TEXT, " +
                "PRIMARY KEY(source, id))"
        )
        db.execSQL(
            "CREATE TABLE programmes (" +
                "source TEXT NOT NULL, channel_id TEXT NOT NULL, " +
                "start INTEGER NOT NULL, stop INTEGER NOT NULL, " +
                "title TEXT NOT NULL, description TEXT NOT NULL, sub_title TEXT NOT NULL, " +
                "categories TEXT NOT NULL, episode TEXT NOT NULL DEFAULT '', " +
                "icon TEXT, date TEXT NOT NULL DEFAULT '', rating TEXT NOT NULL DEFAULT '', " +
                "flags INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL("CREATE INDEX programmes_channel ON programmes(channel_id, start)")
        db.execSQL("CREATE INDEX programmes_source ON programmes(source)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS programmes")
        db.execSQL("DROP TABLE IF EXISTS channels")
        db.execSQL("DROP TABLE IF EXISTS sources")
        onCreate(db)
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        onUpgrade(db, oldVersion, newVersion)

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.execSQL("PRAGMA synchronous = NORMAL")
        db.execSQL("PRAGMA busy_timeout = 10000")
    }

    // ------------------------------------------------------------ sources

    fun sources(): Map<String, Source> {
        val out = HashMap<String, Source>()
        readableDatabase.rawQuery(
            "SELECT url, label, fetched_at, signature, programmes, failures, last_attempt FROM sources",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out[c.getString(0)] = Source(
                    url = c.getString(0),
                    label = c.getString(1),
                    fetchedAt = c.getLong(2),
                    signature = c.getString(3),
                    programmes = c.getInt(4),
                    failures = c.getInt(5),
                    lastAttempt = c.getLong(6),
                )
            }
        }
        return out
    }

    /** Record a failed refresh. Earlier rows for the source are kept. */
    fun markFailed(url: String, label: String, now: Long) {
        writableDatabase.execSQL(
            "INSERT INTO sources(url, label, fetched_at, signature, programmes, failures, last_attempt) " +
                "VALUES(?, ?, 0, '', 0, 1, ?) " +
                "ON CONFLICT(url) DO UPDATE SET failures = failures + 1, last_attempt = excluded.last_attempt",
            arrayOf<Any>(url, label, now),
        )
    }

    /** Remove every source that is no longer configured. */
    fun keepOnly(urls: Collection<String>) {
        val stale = sources().keys - urls.toSet()
        if (stale.isEmpty()) return
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            for (url in stale) {
                db.delete("programmes", "source = ?", arrayOf(url))
                db.delete("channels", "source = ?", arrayOf(url))
                db.delete("sources", "url = ?", arrayOf(url))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ------------------------------------------------------------ write

    /** Writes one source. Only usable inside [replaceSource]. */
    class Writer internal constructor(
        private val url: String,
        private val channelInsert: SQLiteStatement,
        private val programmeInsert: SQLiteStatement,
    ) {
        var programmes = 0
            private set

        fun channel(id: String, names: List<String>, icon: String?) {
            channelInsert.clearBindings()
            channelInsert.bindString(1, url)
            channelInsert.bindString(2, id)
            channelInsert.bindString(3, names.joinToString("\u001F"))
            if (icon == null) channelInsert.bindNull(4) else channelInsert.bindString(4, icon)
            channelInsert.executeInsert()
        }

        fun programme(
            channelId: String,
            start: Long,
            stop: Long,
            title: String,
            description: String,
            subTitle: String,
            categories: List<String>,
            episode: String = "",
            icon: String? = null,
            date: String = "",
            rating: String = "",
            isNew: Boolean = false,
            previouslyShown: Boolean = false,
        ) {
            programmeInsert.clearBindings()
            programmeInsert.bindString(1, url)
            programmeInsert.bindString(2, channelId)
            programmeInsert.bindLong(3, start)
            programmeInsert.bindLong(4, stop)
            programmeInsert.bindString(5, title.take(300))
            programmeInsert.bindString(6, description.take(1000))
            programmeInsert.bindString(7, subTitle.take(300))
            programmeInsert.bindString(8, categories.joinToString("\u001F"))
            programmeInsert.bindString(9, episode)
            if (icon == null) programmeInsert.bindNull(10) else programmeInsert.bindString(10, icon)
            programmeInsert.bindString(11, date)
            programmeInsert.bindString(12, rating)
            val flags = (if (isNew) 1 else 0) or (if (previouslyShown) 2 else 0)
            programmeInsert.bindLong(13, flags.toLong())
            programmeInsert.executeInsert()
            programmes++
        }
    }

    /**
     * Replace one source's rows. [block] streams the new rows and returns true
     * to commit. Returning false or throwing rolls back, and the old copy stays.
     */
    fun replaceSource(
        url: String,
        label: String,
        signature: String,
        now: Long,
        block: (Writer) -> Boolean,
    ): Boolean {
        val db = writableDatabase
        var channelInsert: SQLiteStatement? = null
        var programmeInsert: SQLiteStatement? = null
        var inTx = false
        try {
            channelInsert = db.compileStatement(
                "INSERT OR REPLACE INTO channels(source, id, names, icon) VALUES(?,?,?,?)"
            )
            programmeInsert = db.compileStatement(
                "INSERT INTO programmes" +
                    "(source, channel_id, start, stop, title, description, sub_title, categories, episode, icon, date, rating, flags) " +
                    "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)"
            )
            db.beginTransactionNonExclusive()
            inTx = true
            db.delete("programmes", "source = ?", arrayOf(url))
            db.delete("channels", "source = ?", arrayOf(url))
            val writer = Writer(url, channelInsert, programmeInsert)
            if (!block(writer)) return false
            db.execSQL(
                "INSERT OR REPLACE INTO sources" +
                    "(url, label, fetched_at, signature, programmes, failures, last_attempt) " +
                    "VALUES(?,?,?,?,?,0,?)",
                arrayOf<Any>(url, label, now, signature, writer.programmes, now),
            )
            db.setTransactionSuccessful()
            return true
        } finally {
            if (inTx) runCatching { db.endTransaction() }
            runCatching { channelInsert?.close() }
            runCatching { programmeInsert?.close() }
        }
    }

    // ------------------------------------------------------------ read

    /** Every stored guide channel. [order] gives each source URL its rank and label. */
    fun catalogue(order: List<Pair<String, String>>): List<EpgMatch.Entry> {
        val rank = HashMap<String, Int>()
        val label = HashMap<String, String>()
        order.forEachIndexed { index, (name, url) ->
            rank[url] = index
            label[url] = name
        }
        val out = ArrayList<EpgMatch.Entry>()
        readableDatabase.rawQuery("SELECT source, id, names, icon FROM channels", null).use { c ->
            while (c.moveToNext()) {
                val source = c.getString(0)
                val r = rank[source] ?: continue
                val rawNames = c.getString(2)
                val sep = if ('\u001F' in rawNames) '\u001F' else '|'
                out.add(
                    EpgMatch.Entry(
                        id = c.getString(1),
                        names = rawNames.split(sep).filter { it.isNotBlank() },
                        source = label[source].orEmpty(),
                        rank = r,
                        icon = c.getString(3),
                    )
                )
            }
        }
        return out
    }

    /**
     * Programmes for these EPG ids inside one window, grouped by EPG id. When
     * two sources carry the same slot, only the first is kept.
     *
     * [maxProgrammes] stops the read. The rows stay in memory for the screens,
     * and a guide for several countries holds far more than a TV box should
     * keep, so the caller passes the ids in priority order and the first
     * channels keep their rows.
     */
    /** Rows for the screens, and whether [maxProgrammes] left any behind. */
    data class Window(val rows: Map<String, List<Program>>, val truncated: Boolean)

    fun window(
        ids: List<String>,
        from: Long,
        until: Long,
        maxProgrammes: Int = Int.MAX_VALUE,
    ): Window {
        if (ids.isEmpty()) return Window(emptyMap(), false)
        val out = HashMap<String, MutableList<Program>>(ids.size)
        var loaded = 0
        var truncated = false
        // Smaller chunks preserve caller priority order (sports channels first).
        for (chunk in ids.chunked(200)) {
            if (loaded >= maxProgrammes) {
                if (hasProgramme(chunk, from, until)) { truncated = true; break }
                continue
            }
            val marks = chunk.joinToString(",") { "?" }
            val chunkRows = HashMap<String, MutableList<Program>>(chunk.size)
            readableDatabase.rawQuery(
                "SELECT channel_id, start, stop, title, description, sub_title, categories, " +
                    "episode, icon, date, rating, flags " +
                    "FROM programmes WHERE channel_id IN ($marks) AND stop > ? AND start < ? " +
                    "ORDER BY channel_id, start, rowid",
                (chunk + from.toString() + until.toString()).toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val list = chunkRows.getOrPut(id) { ArrayList() }
                    val start = cursor.getLong(1)
                    if (list.isNotEmpty() && start < list.last().stop) continue
                    val categories = cursor.getString(6)
                    val flags = cursor.getInt(11)
                    list.add(
                        Program(
                            title = cursor.getString(3),
                            description = cursor.getString(4).take(MAX_DESCRIPTION),
                            start = start,
                            stop = cursor.getLong(2),
                            subTitle = cursor.getString(5),
                            categories = if (categories.isBlank()) emptyList()
                            else categories.split('\u001F'),
                            episode = cursor.getString(7).orEmpty(),
                            icon = cursor.getString(8)?.takeIf { it.isNotBlank() },
                            date = cursor.getString(9).orEmpty(),
                            rating = cursor.getString(10).orEmpty(),
                            isNew = flags and 1 != 0,
                            previouslyShown = flags and 2 != 0,
                        )
                    )
                }
            }
            for (id in chunk) {
                val list = chunkRows[id] ?: continue
                for (prog in list) {
                    if (loaded >= maxProgrammes) {
                        truncated = true
                        break
                    }
                    out.getOrPut(id) { ArrayList() }.add(prog)
                    loaded++
                }
                if (truncated) break
            }
            if (truncated) break
        }
        return Window(out, truncated)
    }

    /** True when one of these EPG ids has a programme inside the window. */
    private fun hasProgramme(ids: List<String>, from: Long, until: Long): Boolean {
        val marks = ids.joinToString(",") { "?" }
        readableDatabase.rawQuery(
            "SELECT 1 FROM programmes WHERE channel_id IN ($marks) AND stop > ? AND start < ? LIMIT 1",
            (ids + from.toString() + until.toString()).toTypedArray(),
        ).use { return it.moveToFirst() }
    }

    /** Size of the stored guide on disk: the database file and its write-ahead log. */
    fun bytes(): Long = runCatching {
        val path = readableDatabase.path
        File(path).length() + File("$path-wal").length()
    }.getOrDefault(0L)

    /**
     * Programmes whose title holds [phrase], limited to these EPG ids and to
     * slots ending after [from]. On-now first, then soonest. Pairs are
     * (EPG id, programme).
     */
    fun searchTitles(
        phrase: String,
        ids: Collection<String>,
        from: Long,
        now: Long,
        limit: Int,
    ): List<Pair<String, Program>> {
        val needle = phrase.trim()
        if (needle.length < 2 || ids.isEmpty()) return emptyList()
        val pattern = "%" + needle.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val collected = ArrayList<Pair<String, Program>>()
        val seen = HashSet<String>()
        val perChunkLimit = (limit * 2).coerceAtLeast(32)
        // Filter by wanted channel_id in SQL so unmatched channels never crowd out results,
        // and rank Live (0) -> Upcoming soonest (1) -> Recently ended catch-up (2).
        for (chunk in ids.distinct().chunked(800)) {
            val marks = chunk.joinToString(",") { "?" }
            val args = ArrayList<String>(chunk.size + 6).apply {
                add(pattern)
                add(from.toString())
                addAll(chunk)
                add(now.toString())
                add(now.toString())
                add(now.toString())
                add(now.toString())
                add(perChunkLimit.toString())
            }
            readableDatabase.rawQuery(
                "SELECT channel_id, start, stop, title, description, sub_title, categories, " +
                    "episode, icon, date, rating, flags " +
                    "FROM programmes WHERE title LIKE ? ESCAPE '\\' AND stop > ? AND channel_id IN ($marks) " +
                    "ORDER BY CASE WHEN start <= ? AND stop > ? THEN 0 WHEN start > ? THEN 1 ELSE 2 END, " +
                    "CASE WHEN stop <= ? THEN -start ELSE start END LIMIT ?",
                args.toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val start = cursor.getLong(1)
                    if (!seen.add("$id|$start")) continue
                    val categories = cursor.getString(6)
                    val flags = cursor.getInt(11)
            val desc = cursor.getString(4).orEmpty()
                    collected += id to Program(
                        title = cursor.getString(3).orEmpty(),
                        description = if (desc.length > 240) desc.take(240) else desc,
                        start = start,
                        stop = cursor.getLong(2),
                        subTitle = cursor.getString(5),
                        categories = if (categories.isBlank()) emptyList() else categories.split('\u001F'),
                        episode = cursor.getString(7).orEmpty(),
                        icon = cursor.getString(8)?.takeIf { it.isNotBlank() },
                        date = cursor.getString(9).orEmpty(),
                        rating = cursor.getString(10).orEmpty(),
                        isNew = flags and 1 != 0,
                        previouslyShown = flags and 2 != 0,
                    )
                }
            }
        }
        return collected.sortedWith(
            compareBy<Pair<String, Program>> { (_, p) ->
                when {
                    p.start <= now && p.stop > now -> 0
                    p.start > now -> 1
                    else -> 2
                }
            }.thenBy { (_, p) -> if (p.stop <= now) -p.start else p.start },
        ).take(limit)
    }

    /** Which of these guide ids have at least one stored programme. */
    fun filledIds(ids: Collection<String>): Set<String> {
        if (ids.isEmpty()) return emptySet()
        val out = HashSet<String>()
        for (chunk in ids.chunked(900)) {
            val marks = chunk.joinToString(",") { "?" }
            readableDatabase.rawQuery(
                "SELECT DISTINCT channel_id FROM programmes WHERE channel_id IN ($marks)",
                chunk.toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) out.add(cursor.getString(0))
            }
        }
        return out
    }

    /** Channel icons from the guide itself, keyed by EPG id. */
    fun icons(ids: List<String>): Map<String, String> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<String, String>(ids.size)
        for (chunk in ids.chunked(900)) {
            val marks = chunk.joinToString(",") { "?" }
            readableDatabase.rawQuery(
                "SELECT id, icon FROM channels WHERE id IN ($marks) AND icon IS NOT NULL",
                chunk.toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val icon = cursor.getString(1)?.trim().orEmpty()
                    if (icon.startsWith("http://") || icon.startsWith("https://")) {
                        out.putIfAbsent(cursor.getString(0), icon)
                    }
                }
            }
        }
        return out
    }

    /** One XMLTV channel candidate for the manual EPG relink picker. */
    data class ChannelOption(
        val id: String,
        val name: String,
        val source: String,
        val hasProgrammes: Boolean,
    )

    /** Search stored XMLTV channels by display name or id, preferring channels with programmes. */
    fun searchChannels(query: String, limit: Int = 40): List<ChannelOption> {
        val q = query.trim()
        val sql: String
        val args: Array<String>
        if (q.isEmpty()) {
            sql = """
                SELECT c.id, c.names, COALESCE(s.label, c.source),
                       EXISTS(SELECT 1 FROM programmes p WHERE p.channel_id = c.id) AS filled
                FROM channels c
                LEFT JOIN sources s ON s.url = c.source
                ORDER BY filled DESC, c.names ASC
                LIMIT ?
            """.trimIndent()
            args = arrayOf(limit.toString())
        } else {
            val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            val like = "%$escaped%"
            sql = """
                SELECT c.id, c.names, COALESCE(s.label, c.source),
                       EXISTS(SELECT 1 FROM programmes p WHERE p.channel_id = c.id) AS filled
                FROM channels c
                LEFT JOIN sources s ON s.url = c.source
                WHERE c.names COLLATE NOCASE LIKE ? ESCAPE '\' OR c.id COLLATE NOCASE LIKE ? ESCAPE '\'
                ORDER BY filled DESC, c.names ASC
                LIMIT ?
            """.trimIndent()
            args = arrayOf(like, like, limit.toString())
        }
        val out = ArrayList<ChannelOption>(limit)
        val seen = HashSet<String>(limit)
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                if (!seen.add(id)) continue
                val rawNames = c.getString(1).orEmpty()
                val sep = if ('\u001F' in rawNames) '\u001F' else '|'
                val name = rawNames.split(sep).firstOrNull { it.isNotBlank() } ?: id
                out.add(
                    ChannelOption(
                        id = id,
                        name = name,
                        source = c.getString(2).orEmpty(),
                        hasProgrammes = c.getInt(3) != 0,
                    ),
                )
            }
        }
        return out
    }

    companion object {
        /** Longest synopsis kept in memory: the rest stays on disk. */
        private const val MAX_DESCRIPTION = 240

        /**
         * The identity a source URL is stored under in epg.db (sources.url,
         * channels.source, programmes.source). The Xtream guide URL carries the
         * panel credentials in its query string, and a URL that carries a
         * credential is a secret (decisions.md) that must never sit in the
         * database as plaintext — rows are keyed by the SHA-256 of the URL.
         * Switching keys costs one clean guide rebuild: keepOnly drops rows
         * whose key no longer matches.
         */
        fun sourceKey(url: String): String =
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(url.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        @Volatile
        private var instance: EpgDatabase? = null

        fun get(context: Context): EpgDatabase =
            instance ?: synchronized(this) {
                instance ?: EpgDatabase(context).also { instance = it }
            }
    }
}
