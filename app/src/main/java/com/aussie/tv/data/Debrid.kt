package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Two Debrid back-ends: Real-Debrid and TorBox. A torrent is shown as one
 * library item; its video files are resolved to direct links on demand.
 */
object DebridRepository {

    private const val RD = "https://api.real-debrid.com/rest/1.0"
    private const val PM = "https://www.premiumize.me/api"
    private const val TB = "https://api.torbox.app/v1/api"

    // ------------------------------------------- Real-Debrid device-flow session
    // With a paired OAuth sign-in the access token lives in Prefs.rdKey and is
    // swapped here when it nears expiry. A pasted private API token has no
    // refresh token and passes straight through, so both setups share one path.
    @Volatile private var rdSave: (suspend (RdTokens) -> Unit)? = null
    @Volatile private var rdSwapped: RdTokens? = null
    @Volatile private var rdSwappedAt: Long = 0L
    @Volatile private var rdSwappedFor: String? = null
    private val rdSession = Mutex()

    /** Called once by the UI with the settings store's writer, like TraktSession.install. */
    fun installRdSave(save: suspend (RdTokens) -> Unit) {
        rdSave = save
    }

    /** Drops any in-memory swapped token (sign-out / account change). */
    fun clearRdSession() {
        rdSwapped = null
        rdSwappedAt = 0L
        rdSwappedFor = null
    }

    /** The Real-Debrid bearer token for [prefs]: pasted key as-is, else a fresh access token. */
    private suspend fun rdToken(prefs: Prefs): String {
        if (prefs.rdRefreshToken.isBlank()) {
            clearRdSession()
            return prefs.rdKey
        }
        val ageMs = System.currentTimeMillis() - prefs.rdTokenAt
        if (prefs.rdKey.isNotBlank() && ageMs < prefs.rdTokenIn * 1000L - RD_TOKEN_SLACK_MS) {
            return prefs.rdKey
        }
        return rdSession.withLock {
            val swapped = rdSwapped
            val swappedAgeMs = System.currentTimeMillis() - rdSwappedAt
            val swappedMatches = rdSwappedFor == prefs.rdRefreshToken
            if (swapped != null && swappedMatches && swappedAgeMs < swapped.expiresInSeconds * 1000L - RD_TOKEN_SLACK_MS) {
                return@withLock swapped.access
            }
            if (prefs.rdClientId.isBlank() || prefs.rdClientSecret.isBlank()) {
                throw IllegalStateException("Real-Debrid sign-in is incomplete. Pair again in Options.")
            }
            val refreshToken = swapped?.takeIf { swappedMatches }?.refresh?.takeIf { it.isNotBlank() } ?: prefs.rdRefreshToken
            val tokens = RdAuth.refresh(refreshToken, RdCredentials(prefs.rdClientId, prefs.rdClientSecret))
                ?: throw IllegalStateException("Real-Debrid sign-in expired. Pair Real-Debrid again in Options.")
            rdSwapped = tokens
            rdSwappedAt = System.currentTimeMillis()
            rdSwappedFor = prefs.rdRefreshToken
            rdSave?.invoke(tokens)
            tokens.access
        }
    }

    suspend fun library(prefs: Prefs): List<DebridItem> = withContext(Dispatchers.IO) {
        val items = ArrayList<DebridItem>()
        val errors = ArrayList<String>()
        if (prefs.rdKey.isNotBlank()) {
            // The token refresh sits inside the attempt on purpose: a dead pairing or
            // a failed refresh degrades this provider's row, it must not abort the
            // whole listing before TorBox and Premiumize get their turn.
            attempt { rdList(rdToken(prefs)) }
                .onSuccess { items.addAll(it) }
                .onFailure { errors.add("Real-Debrid: " + (it.message ?: "failed")) }
        }
        if (prefs.tbKey.isNotBlank()) {
            attempt { tbList(prefs.tbKey) }
                .onSuccess { items.addAll(it) }
                .onFailure { errors.add("TorBox: " + (it.message ?: "failed")) }
        }
        if (prefs.pmKey.isNotBlank()) {
            attempt { pmLibrary(prefs.pmKey) }
                .onSuccess { items.addAll(it) }
                .onFailure { errors.add("Premiumize: " + (it.message ?: "failed")) }
        }
        if (items.isEmpty() && errors.isNotEmpty()) throw IllegalStateException(errors.joinToString(" - "))
        items.sortedByDescending { it.bytes }
    }

    suspend fun files(prefs: Prefs, item: DebridItem): List<DebridFile> = withContext(Dispatchers.IO) {
        when {
            item.provider == "rd" -> rdFiles(rdToken(prefs), item.key.removePrefix("rd:"))
            item.provider == "tb" -> tbFiles(prefs.tbKey, item.key.removePrefix("tb:"), item)
            // Premiumize folders were listed with their files; a loose file is its own item.
            item.provider == "pm" -> item.files
            else -> emptyList()
        }
    }

    suspend fun play(prefs: Prefs, item: DebridItem, file: DebridFile): PlayRequest =
        withContext(Dispatchers.IO) {
            when {
                item.provider == "rd" -> {
                    val id = item.key.removePrefix("rd:")
                    val rdKey = rdToken(prefs)
                    val info = rdInfo(rdKey, id)
                    val link = linkFor(info, file.id)
                    if (link.isBlank()) {
                        throw IllegalStateException("This link isn't ready yet. Try again shortly.")
                    }
                    val direct = rdUnrestrict(rdKey, link)
                    PlayRequest(
                        title = item.title.removeSuffix(file.name).trim().ifBlank { file.name },
                        subtitle = "REAL-DEBRID - ${bytesLabel(file.bytes)}",
                        url = direct,
                        headers = mapOf("User-Agent" to UA_HEADER),
                    )
                }
                item.provider == "tb" -> {
                    val url = tbDownload(prefs.tbKey, item.key.removePrefix("tb:"), file.id)
                    PlayRequest(
                        title = item.title.removeSuffix(file.name).trim().ifBlank { file.name },
                        subtitle = "TORBOX - ${bytesLabel(file.bytes)}",
                        url = url,
                        headers = mapOf("User-Agent" to UA_HEADER),
                    )
                }
                item.provider == "pm" -> {
                    val fileId = URLEncoder.encode(file.id, "UTF-8")
                    val url = pmJson(Net.get("$PM/item/details?id=$fileId", pmHeaders(prefs.pmKey)), "the file").str("link")
                    if (url.isBlank()) throw IllegalStateException("Premiumize couldn't create a download link. Choose another file.")
                    PlayRequest(
                        title = item.title.removeSuffix(file.name).trim().ifBlank { file.name },
                        subtitle = "PREMIUMIZE - ${bytesLabel(file.bytes)}",
                        url = url,
                        headers = mapOf("User-Agent" to UA_HEADER),
                    )
                }
                else -> throw IllegalStateException("Unknown provider")
            }
        }

    /**
     * The one-key playback path: add a magnet to the user's debrid account,
     * wait for the cached torrent, pick the file the viewer asked for and
     * unlock it. Works for every wrapped source because they all hand us a
     * magnet/hash, and for season packs because the file is chosen by name.
     */
    suspend fun resolveMagnet(
        prefs: Prefs,
        magnet: String,
        title: String,
        season: Int? = null,
        episode: Int? = null,
        fileIdx: Int? = null,
        filename: String? = null,
        infoHash: String? = null,
        deleteUncached: Boolean = false,
    ): PlayRequest = withContext(Dispatchers.IO) {
        val provider = activeProvider(prefs) ?: throw IllegalStateException(
            "Add a Real-Debrid, TorBox or Premiumize key in Options to play this source."
        )
        val rdKey = if (provider == "rd") rdToken(prefs) else ""
        // TorBox and Premiumize can report cache state before touching the account.
        if (provider == "tb" || provider == "pm") {
            normalizeHash(infoHash)?.let { hash ->
                val cached = cachedHashes(prefs, listOf(hash))
                if (cached != null && hash !in cached) {
                    val label = if (provider == "pm") "Premiumize" else "TorBox"
                    throw NotCachedException(
                        "This release isn't cached on $label. Choose another source."
                    )
                }
            }
        }
        // Reuse an already-present Real-Debrid or TorBox torrent with the same hash so
        // we never duplicate or delete the viewer's own existing library item (H6).
        val wantedHash = normalizeHash(infoHash) ?: normalizeHash(ScraperRepository.magnetHash(magnet))
        // B1: "absent" and "could not check" are not the same. A 429 or timeout on the library
        // lookup must not mark the viewer's own torrent as absent, because addMagnet is idempotent
        // on Real-Debrid and would hand back the existing id for us to delete on a later failure.
        // No hash means there is nothing to look for, which is also an unknown answer.
        val library = when {
            wantedHash == null -> LibraryCheck.Unknown
            provider == "rd" -> checkLibrary { findExistingRdTorrent(rdKey, wantedHash) }
            provider == "tb" -> checkLibrary { findExistingTbTorrent(prefs.tbKey, wantedHash) }
            else -> LibraryCheck.Unknown
        }
        // Premiumize opens a transfer of its own and removes it itself when that fails.
        val id = when {
            provider == "pm" -> ""
            library is LibraryCheck.Present -> library.id
            else -> addMagnetId(prefs, magnet, provider, rdKey)
        }
        // Delete only a torrent this call created and the lookup proved absent: a spare library
        // item is cheap, the viewer's own torrent is not.
        val createdNew = library == LibraryCheck.Absent
        val resolved = try {
            when (provider) {
                "rd" -> rdResolve(rdKey, id, season, episode, fileIdx, filename)
                "pm" -> pmResolve(prefs.pmKey, magnet, season, episode, fileIdx, filename, deleteUncached)
                else -> tbResolve(prefs.tbKey, id, season, episode, fileIdx, filename)
            }
        } catch (error: Throwable) {
            // Only delete a torrent we just created. During automated failover (deleteUncached=true),
            // also remove newly created uncached torrents so one click never leaks up to 10 downloads (M15).
            if (createdNew && (deleteUncached || error !is NotCachedException)) {
                withContext(NonCancellable) {
                    attempt { deleteTorrent(prefs, provider, id) }
                }
            }
            throw error
        }
        val label = when (provider) {
            "rd" -> "REAL-DEBRID"
            "pm" -> "PREMIUMIZE"
            else -> "TORBOX"
        }
        val episodeLabel = if (season != null && episode != null) "S${season}E${episode}" else null
        resolved.copy(
            title = title,
            subtitle = listOfNotNull(label, "CACHED STREAM", episodeLabel).joinToString(" - "),
        )
    }

    /** The provider resolveMagnet() will use first for [prefs]. */
    fun activeProvider(prefs: Prefs): String? = when {
        prefs.rdKey.isNotBlank() -> "rd"
        prefs.tbKey.isNotBlank() -> "tb"
        prefs.pmKey.isNotBlank() -> "pm"
        else -> null
    }

    private suspend fun addMagnetId(prefs: Prefs, magnet: String, provider: String, rdKey: String): String = when (provider) {
        "rd" -> {
            val json = Net.postForm(
                "$RD/torrents/addMagnet",
                mapOf("magnet" to magnet),
                rdHeaders(rdKey),
            )
            val id = JSONObject(json).str("id")
            if (id.isBlank()) throw IllegalStateException("Real-Debrid didn't accept the magnet link")
            rdExistingCache = null
            id
        }
        "tb" -> {
            // TorBox specifies multipart/form-data for this endpoint and answers
            // 400 without a boundary. The id comes back as a number.
            val boundary = "AUSSIE" + System.nanoTime().toString(16)
            val body = buildString {
                append("--").append(boundary).append("\r\n")
                append("Content-Disposition: form-data; name=\"magnet\"\r\n\r\n")
                append(magnet).append("\r\n")
                append("--").append(boundary).append("--\r\n")
            }.toByteArray(Charsets.UTF_8)
            val json = Net.request(
                "POST",
                "$TB/torrents/createtorrent",
                tbHeaders(prefs.tbKey) + ("Content-Type" to "multipart/form-data; boundary=$boundary"),
                body,
            )
            val root = attempt { JSONObject(json) }.getOrNull()
            val data = root?.optJSONObject("data") ?: root
            val id = data?.str("torrent_id").orEmpty().ifBlank { root?.strOrNull("torrent_id").orEmpty() }
            if (id.isBlank()) throw IllegalStateException("TorBox didn't accept this torrent.")
            tbExistingCache = null
            id
        }
        else -> throw IllegalStateException("Choose a debrid provider")
    }

    // ---------------------------------------------------- resolve one release

    /**
     * Real-Debrid resolve. Polls `/torrents/info/{id}`, which is one request per
     * tick, instead of the whole library. A cached pack must be selected whole:
     * a strict subset makes Real-Debrid start a fresh download. The wanted
     * episode is then read out of the `links` array.
     */
    private suspend fun rdResolve(
        key: String,
        id: String,
        season: Int?,
        episode: Int?,
        fileIdx: Int?,
        filename: String?,
    ): PlayRequest {
        var info = rdInfo(key, id)
        var filesSelected = false
        var reselected = ""
        var ticks = 0
        // Unified state machine: handles magnet_conversion -> waiting_files_selection -> downloaded
        // even when magnet_conversion takes longer than a few seconds.
        while (true) {
            val status = info.str("status")
            val links = info.optJSONArray("links")?.length() ?: 0
            if (status == "downloaded" && links > 0) {
                // A pack downloaded with one episode selected keeps the other
                // episodes out of its links array: re-open the selection for the
                // wanted file instead of pushing the next episode onto a fresh
                // torrent. Bounded by the same tick cap as every other wait.
                val wanted = pickPackFile(rdPack(info), season, episode, fileIdx, filename)
                if (wanted == null || linkFor(info, wanted.file.id).isNotBlank() || wanted.file.id == reselected) break
                if (ticks++ >= 10) throw IllegalStateException("Real-Debrid is still preparing this release. Try again shortly.")
                reselected = wanted.file.id
                Net.postForm(
                    "$RD/torrents/selectFiles/$id",
                    mapOf("files" to wanted.file.id),
                    rdHeaders(key),
                )
                delay(1_500)
                info = rdInfo(key, id)
                continue
            }
            if (status in RD_FATAL) {
                throw IllegalStateException("Real-Debrid can't play this release. Choose another source.")
            }
            if (status in RD_NOT_CACHED) throw notCached("Real-Debrid")
            if (status == "waiting_files_selection" && !filesSelected) {
                filesSelected = true
                val pack = rdPack(info)
                if (pack.isEmpty()) throw IllegalStateException("Real-Debrid is still preparing this release.")
                val wanted = pickPackFile(pack, season, episode, fileIdx, filename)
                // Select only the matched file: selecting every episode in a pack would start
                // downloads for all of them on the viewer's RD account to play one episode.
                val selection = listOfNotNull(wanted)
                if (selection.isEmpty()) throw IllegalStateException("No video files in this release.")
                Net.postForm(
                    "$RD/torrents/selectFiles/$id",
                    mapOf("files" to selection.joinToString(",") { it.file.id }),
                    rdHeaders(key),
                )
                // Refresh immediately: cached torrents switch to "downloaded" right away, avoiding a 3s delay.
                info = rdInfo(key, id)
                continue
            }
            if (ticks++ >= 10) throw IllegalStateException("Real-Debrid is still preparing this release. Try again shortly.")
            delay(if (status == "magnet_conversion") 1_500 else 3_000)
            info = rdInfo(key, id)
        }

        val picked = pickPackFile(rdPack(info), season, episode, fileIdx, filename)
            ?: throw IllegalStateException("This release doesn't have that episode.")
        val link = linkFor(info, picked.file.id)
        if (link.isBlank()) {
            throw IllegalStateException("This file isn't ready on Real-Debrid. Choose another source.")
        }
        return PlayRequest(
            title = picked.file.name,
            subtitle = "REAL-DEBRID - ${bytesLabel(picked.file.bytes)}",
            url = rdUnrestrict(key, link),
            headers = mapOf("User-Agent" to UA_HEADER),
        )
    }

    /** TorBox resolve. Same idea, one torrent per request, episode picked by name. */
    private suspend fun tbResolve(
        key: String,
        id: String,
        season: Int?,
        episode: Int?,
        fileIdx: Int?,
        filename: String?,
    ): PlayRequest {
        var data = tbItem(key, id)
        var ticks = 0
        while (true) {
            if (tbReady(data)) break
            if (tbFailed(data)) {
                throw IllegalStateException("TorBox can't play this release. Choose another source.")
            }
            if (tbWaiting(data)) throw notCached("TorBox")
            if (ticks++ >= 5) throw IllegalStateException("TorBox is still preparing this release. Try again shortly.")
            delay(3_000)
            data = tbItem(key, id)
        }

        val picked = pickPackFile(tbPack(data), season, episode, fileIdx, filename)
            ?: throw IllegalStateException("This release doesn't have that episode.")
        return PlayRequest(
            title = picked.file.name,
            subtitle = "TORBOX - ${bytesLabel(picked.file.bytes)}",
            url = tbDownload(key, id, picked.file.id),
            headers = mapOf("User-Agent" to UA_HEADER),
        )
    }

    private class NotCachedException(message: String) : IllegalStateException(message)

    private fun notCached(provider: String) = NotCachedException(
        "This release isn't cached on $provider. It's downloading now and will appear in On Demand shortly."
    )

    /**
     * Cache truth for the active debrid provider before any add.
     * Real-Debrid has no public cache endpoint, so when RD is active we do not stamp
     * TorBox cache results onto streams RD will resolve (prevents false CACHED badges).
     */
    suspend fun cachedHashes(prefs: Prefs, hashes: List<String>): Set<String>? =
        withContext(Dispatchers.IO) {
            val wanted = hashes.mapNotNull { normalizeHash(it) }.distinct()
            if (wanted.isEmpty()) return@withContext null
            // One probe per search, however many chunks the provider needs: a
            // long list must not hold a search open.
            when (activeProvider(prefs)) {
                "tb" -> attempt {
                    kotlinx.coroutines.withTimeoutOrNull(CACHE_CHECK_DEADLINE_MS) { tbCached(prefs.tbKey, wanted) }
                }.getOrNull()
                "pm" -> attempt {
                    kotlinx.coroutines.withTimeoutOrNull(CACHE_CHECK_DEADLINE_MS) { pmCached(prefs.pmKey, wanted) }
                }.getOrNull()
                else -> null
            }
        }

    private const val CACHE_CHECK_DEADLINE_MS = 20_000L

    /**
     * The answer to "is this torrent already in the viewer's library?" (B1). [Absent] is the only
     * answer that lets [resolveMagnet] delete a torrent it added; [Unknown] never does.
     */
    private sealed interface LibraryCheck {
        /** The library holds it, under this id. */
        data class Present(val id: String) : LibraryCheck
        /** The library was read and does not hold it. */
        object Absent : LibraryCheck
        /** The library could not be read, or there was no hash to look for. */
        object Unknown : LibraryCheck
    }

    /** Runs a library lookup and keeps "the call failed" apart from "the torrent is absent". */
    private suspend fun checkLibrary(find: suspend () -> String?): LibraryCheck =
        attempt { find() }.fold(
            onSuccess = { id -> if (id != null) LibraryCheck.Present(id) else LibraryCheck.Absent },
            onFailure = { LibraryCheck.Unknown },
        )

    private data class ExistingCache(val keyHash: Int, val atMs: Long, val byHash: Map<String, String>, val complete: Boolean = true)
    @Volatile private var rdExistingCache: ExistingCache? = null
    @Volatile private var tbExistingCache: ExistingCache? = null
    private const val EXISTING_TTL_MS = 20_000L

    private suspend fun findExistingRdTorrent(key: String, hash: String): String? {
        val now = System.currentTimeMillis()
        val snap = rdExistingCache
        if (snap != null && snap.keyHash == key.hashCode() && now - snap.atMs < EXISTING_TTL_MS) {
            // An incomplete walk must not answer "absent" (B1/H6): the wanted torrent can
            // sit beyond the page cap. Fail so the caller records Unknown, never Absent.
            if (!snap.complete) throw IllegalStateException("Real-Debrid library page cap reached")
            return snap.byHash[hash.lowercase()]
        }
        val map = HashMap<String, String>()
        var offset = 0
        var complete = false
        // Walk the pages like rdList: a big library must not be silently cut at
        // the newest page, or H6 would let addMagnet hand back the viewer's own
        // torrent id for us to delete. Past the page cap the walk stays
        // incomplete and the lookup reports Unknown, never Absent.
        while (true) {
            // Real-Debrid returns HTTP 204 with an empty body for an empty account or past the last page.
            val json = Net.get("$RD/torrents?limit=$RD_PAGE&offset=$offset", rdHeaders(key)).trim()
            if (json.isEmpty()) {
                complete = true
                break
            }
            val array = JSONArray(json)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val h = obj.strOrNull("hash")?.lowercase() ?: continue
                val id = obj.strOrNull("id") ?: continue
                // Prefer downloaded torrents, but also record any existing user torrent so H6 never deletes it.
                if (obj.str("status") == "downloaded") {
                    map[h] = id
                } else {
                    map.putIfAbsent(h, id)
                }
            }
            offset += RD_PAGE
            if (array.length() < RD_PAGE) {
                complete = true
                break
            }
            if (offset >= RD_PAGE * RD_MAX_PAGES) break
        }
        rdExistingCache = ExistingCache(key.hashCode(), System.currentTimeMillis(), map, complete)
        if (!complete) throw IllegalStateException("Real-Debrid library page cap reached")
        return map[hash.lowercase()]
    }

    private suspend fun findExistingTbTorrent(key: String, hash: String): String? {
        val now = System.currentTimeMillis()
        val snap = tbExistingCache
        if (snap != null && snap.keyHash == key.hashCode() && now - snap.atMs < EXISTING_TTL_MS) {
            return snap.byHash[hash.lowercase()]
        }
        val json = try {
            Net.get("$TB/torrents/mylist?bypass_cache=true", tbHeaders(key))
        } catch (e: HttpStatusException) {
            if (e.code == 404) return null
            throw e
        }
        val root = JSONObject(json)
        val data = root.opt("data")
        val array = when (data) {
            is JSONArray -> data
            is JSONObject -> JSONArray().put(data)
            null -> JSONArray()
            else -> JSONArray()
        }
        val map = HashMap<String, String>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val h = obj.strOrNull("hash")?.lowercase() ?: continue
            val id = obj.strOrNull("id") ?: continue
            map.putIfAbsent(h, id)
        }
        tbExistingCache = ExistingCache(key.hashCode(), System.currentTimeMillis(), map)
        return map[hash.lowercase()]
    }

    private suspend fun deleteTorrent(prefs: Prefs, provider: String, id: String) {
        when (provider) {
            "rd" -> {
                Net.request("DELETE", "$RD/torrents/delete/$id", rdHeaders(rdToken(prefs)))
                rdExistingCache = null
            }
            "tb" -> {
                val payload = JSONObject()
                    .put("torrent_id", id.toLongOrNull() ?: id)
                    .put("operation", "delete")
                    .toString()
                Net.request(
                    "POST",
                    "$TB/torrents/controltorrent",
                    tbHeaders(prefs.tbKey) + ("Content-Type" to "application/json"),
                    payload.toByteArray(),
                )
                tbExistingCache = null
            }
            "pm" -> {
                when {
                    id.startsWith("d:") -> Net.postForm(
                        "$PM/folder/delete",
                        mapOf("id" to id.removePrefix("d:")),
                        pmHeaders(prefs.pmKey),
                    )
                    id.startsWith("f:") -> Net.postForm(
                        "$PM/item/delete",
                        mapOf("id" to id.removePrefix("f:")),
                        pmHeaders(prefs.pmKey),
                    )
                    else -> Net.postForm(
                        "$PM/transfer/delete",
                        mapOf("id" to id),
                        pmHeaders(prefs.pmKey),
                    )
                }
            }
        }
    }

    private fun rdPack(info: JSONObject): List<PackFile> {
        val files = info.optJSONArray("files") ?: return emptyList()
        val out = ArrayList<PackFile>(files.length())
        for (i in 0 until files.length()) {
            val obj = files.optJSONObject(i) ?: continue
            val path = obj.str("path")
            if (path.isBlank()) continue
            out += PackFile(i, DebridFile(obj.str("id"), path.trimStart('/'), obj.optLong("bytes")))
        }
        return out
    }

    /** TorBox says not to trust a "completed" state: a torrent is ready only once its download finished and its files are still present. */
    private fun tbReady(data: JSONObject): Boolean =
        if (data.has("download_finished")) {
            data.optBoolean("download_finished", false) && data.optBoolean("download_present", true)
        } else {
            tbState(data) in TB_READY
        }

    private fun tbState(data: JSONObject): String = data.str("download_state").lowercase()

    private fun tbFailed(data: JSONObject): Boolean = TB_FATAL_PREFIX.any { tbState(data).startsWith(it) }

    private fun tbWaiting(data: JSONObject): Boolean = TB_NOT_CACHED_PREFIX.any { tbState(data).startsWith(it) }

    private fun tbFile(obj: JSONObject): DebridFile? {
        val name = obj.str("name").ifBlank { obj.str("short_name") }
        if (name.isBlank()) return null
        return DebridFile(obj.str("id"), name.trimStart('/'), obj.optLong("size", obj.optLong("bytes")))
    }

    private fun tbPack(data: JSONObject): List<PackFile> {
        val files = data.optJSONArray("files") ?: return emptyList()
        val out = ArrayList<PackFile>(files.length())
        for (i in 0 until files.length()) {
            val obj = files.optJSONObject(i) ?: continue
            val file = tbFile(obj) ?: continue
            out += PackFile(i, file)
        }
        return out
    }

    private suspend fun tbItem(key: String, id: String): JSONObject {
        val json = try {
            Net.get("$TB/torrents/mylist?id=$id&bypass_cache=true", tbHeaders(key))
        } catch (e: HttpStatusException) {
            // A torrent that has left the account answers 404, not an empty item.
            if (e.code == 404) throw IllegalStateException("This release is no longer in your TorBox account.")
            throw e
        }
        val root = JSONObject(json)
        return when (val data = root.opt("data")) {
            is JSONObject -> data
            is JSONArray -> data.optJSONObject(0) ?: JSONObject()
            null -> JSONObject()
            else -> JSONObject()
        }
    }

    suspend fun delete(prefs: Prefs, item: DebridItem) = withContext(Dispatchers.IO) {
        deleteTorrent(prefs, item.provider, item.key.removePrefix("${item.provider}:"))
    }

    suspend fun accountLabel(prefs: Prefs): String = withContext(Dispatchers.IO) {
        val parts = ArrayList<String>()
        if (prefs.rdKey.isNotBlank()) {
            val json = attempt { Net.get("$RD/user", rdHeaders(rdToken(prefs))) }.getOrNull()
            val user = json?.let { runCatching { JSONObject(it).str("username") }.getOrNull() }.orEmpty()
            parts.add(if (user.isBlank()) "Real-Debrid: key not accepted" else "Real-Debrid: $user")
        }
        if (prefs.tbKey.isNotBlank()) {
            val json = attempt { Net.get("$TB/user/me", tbHeaders(prefs.tbKey.trim()), 15_000) }.getOrNull()
            val ok = json?.let { runCatching { JSONObject(it).optBoolean("success", false) }.getOrDefault(false) } == true
            parts.add(if (ok) "TorBox: connected" else "TorBox: key not accepted")
        }
        if (prefs.pmKey.isNotBlank()) {
            val json = attempt { Net.get("$PM/account/info", pmHeaders(prefs.pmKey.trim()), 15_000) }.getOrNull()
            val ok = json?.let { runCatching { JSONObject(it).str("status") == "success" }.getOrDefault(false) } == true
            parts.add(if (ok) "Premiumize: connected" else "Premiumize: key not accepted")
        }
        parts.joinToString("   ")
    }

    // ------------------------------------------------------- Real-Debrid

    private fun rdHeaders(key: String) = mapOf("Authorization" to "Bearer $key")

    private suspend fun rdList(key: String): List<DebridItem> {
        // Real-Debrid allows 5000 per account and pages at `limit`; walk the pages
        // so a big library isn't silently cut at the newest 200. The page cap also
        // bounds the walk under the 250-requests-per-minute API limit.
        val result = ArrayList<DebridItem>()
        var offset = 0
        while (true) {
            val json = Net.get("$RD/torrents?limit=$RD_PAGE&offset=$offset", rdHeaders(key)).trim()
            // Real-Debrid returns HTTP 204 with an empty body when the account has zero torrents.
            if (json.isEmpty()) break
            result.addAll(rdParsePage(json))
            offset += RD_PAGE
            if (!rdHasNextPage(json, offset)) break
        }
        return result
    }

    // Internal so DebridFlowTest can build page-edge fixtures against the real limits.
    internal const val RD_PAGE = 500
    internal const val RD_MAX_PAGES = 10

    /** Refresh five minutes before the access token's reported expiry. */
    private const val RD_TOKEN_SLACK_MS = 300_000L

    internal fun rdHasNextPage(pageJson: String, nextOffset: Int): Boolean {
        val count = runCatching { JSONArray(pageJson).length() }.getOrDefault(0)
        return count >= RD_PAGE && nextOffset < RD_PAGE * RD_MAX_PAGES
    }

    internal fun rdParsePage(pageJson: String): List<DebridItem> {
        val array = JSONArray(pageJson)
        val result = ArrayList<DebridItem>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.strOrNull("id") ?: continue
            result.add(
                DebridItem(
                    key = "rd:$id",
                    provider = "rd",
                    title = obj.str("filename").ifBlank { "Torrent" },
                    bytes = obj.optLong("bytes"),
                    status = obj.str("status").ifBlank { "unknown" },
                )
            )
        }
        return result
    }

    private suspend fun rdInfo(key: String, id: String): JSONObject =
        JSONObject(Net.get("$RD/torrents/info/$id", rdHeaders(key)))

    /**
     * Real-Debrid returns `links` in the same order as the selected entries of
     * `files`, including non-video files. Index by position, never by the
     * filtered video list.
     */
    internal fun linkFor(info: JSONObject, fileId: String): String {
        val files = info.optJSONArray("files") ?: return ""
        val links = info.optJSONArray("links") ?: return ""
        val selected = (0 until files.length()).mapNotNull { files.optJSONObject(it) }.filter { isSelected(it, false) }
        // Real-Debrid does not promise one link per selected file (a pack with
        // non-video files can collapse into a single archive link). When the
        // counts differ, a position would point at another file's link.
        if (selected.size != links.length()) return ""
        val index = selected.indexOfFirst { it.str("id") == fileId }
        return if (index in 0 until links.length()) links.str(index) else ""
    }

    /** Real-Debrid sends `selected` as 0/1 on some responses and as a boolean on others. */
    private fun isSelected(file: JSONObject, fallback: Boolean): Boolean =
        if (file.has("selected")) {
            file.optBoolean("selected", false) || file.optInt("selected", 0) == 1
        } else fallback

    private suspend fun rdFiles(key: String, id: String): List<DebridFile> {
        var info = rdInfo(key, id)
        if (info.str("status") == "waiting_files_selection") {
            // Select the video files only. Selecting everything can collapse into a
            // single archive link, which would leave this list with one dead entry.
            val videos = rdPack(info).filter { isVideoFile(it.file.name) && !isSampleFile(it.file.name) }
            val files = if (videos.isNotEmpty()) videos.joinToString(",") { it.file.id } else "all"
            attempt { Net.postForm("$RD/torrents/selectFiles/$id", mapOf("files" to files), rdHeaders(key)) }
            delay(800)
            info = rdInfo(key, id)
        }
        val all = info.optJSONArray("files") ?: JSONArray()
        val result = ArrayList<DebridFile>(all.length())
        for (i in 0 until all.length()) {
            val obj = all.optJSONObject(i) ?: continue
            val path = obj.str("path")
            if (!isVideoFile(path)) continue
            result.add(
                DebridFile(
                    id = obj.str("id"),
                    name = path.trimStart('/'),
                    bytes = obj.optLong("bytes"),
                )
            )
        }
        return result.sortedByDescending { it.bytes }
    }

    /**
     * File picker for a torrent or pack, in the order Stremio clients use:
     * the addon's exact file name, the release name, the episode number, the
     * addon's file index, then the largest video. A wrong episode is worse
     * than a failed pick, so only a single match wins at every step.
     */
    internal fun pickPackFile(
        pack: List<PackFile>,
        season: Int?,
        episode: Int?,
        fileIdx: Int?,
        filename: String?,
    ): PackFile? {
        val videos = pack.filter { isVideoFile(it.file.name) }
        if (videos.isEmpty()) return null
        val playable = videos.filterNot { isSampleFile(it.file.name) }.ifEmpty { videos }

        val hint = filename?.trim()?.replace('\\', '/')?.trimStart('/')?.takeIf { it.isNotBlank() }
        if (hint != null) {
            val lower = hint.lowercase()
            playable.firstOrNull { it.file.name.lowercase() == lower }?.let { return it }
            playable.firstOrNull { it.file.name.lowercase().endsWith("/$lower") }?.let { return it }
            val base = lower.substringAfterLast('/')
            playable.filter { it.file.name.lowercase().substringAfterLast('/') == base }
                .singleOrNull()?.let { return it }
        }
        if (hint != null) {
            // Some addons send the release name without a video extension.
            val release = hint.substringBeforeLast('.', hint).substringAfterLast('/').lowercase()
            playable.filter {
                it.file.name.substringBeforeLast('.', it.file.name)
                    .substringAfterLast('/').lowercase() == release
            }.singleOrNull()?.let { return it }
        }

        if (season != null && episode != null) {
            val pattern = Regex(
                "(?<![a-z0-9])(?:s0*$season[\\s._-]*e0*$episode|0*${season}x0*$episode)(?![0-9])",
                RegexOption.IGNORE_CASE,
            )
            playable.filter { pattern.containsMatchIn(it.file.name.substringAfterLast('/')) }
                .singleOrNull()?.let { return it }
            // A pack that names other episodes must not fall back to its
            // largest file: a wrong episode is worse than a failed pick.
            if (playable.any { EPISODE_MARK.containsMatchIn(it.file.name.substringAfterLast('/')) }) return null
        }

        fileIdx?.let { index -> pack.firstOrNull { it.index == index }?.takeIf { it in playable }?.let { return it } }

        return playable.maxByOrNull { it.file.bytes }
    }

    // ------------------------------------------------------ TorBox cache

    private suspend fun tbCached(key: String, hashes: List<String>): Set<String>? {
        val out = HashSet<String>()
        // The documented query limit is about 100 hashes per call.
        hashes.chunked(100).forEach { chunk ->
            val body = JSONObject().put("hashes", JSONArray(chunk)).toString()
            val text = Net.request(
                "POST",
                "$TB/torrents/checkcached?format=list",
                tbHeaders(key) + ("Content-Type" to "application/json"),
                body.toByteArray(),
                20_000,
            )
            val parsed = parseCached(text) ?: return null
            out += parsed
        }
        return out
    }

    /**
     * Reads both documented shapes: `data` as a list of entries, or as an
     * object keyed by hash. Null means the answer cannot be trusted.
     */
    internal fun parseCached(text: String): Set<String>? {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (root.has("success") && !root.optBoolean("success", true)) return null
        val data = root.opt("data") ?: return emptySet()
        if (data === JSONObject.NULL) return emptySet()
        val out = HashSet<String>()
        when (data) {
            is JSONArray -> for (i in 0 until data.length()) {
                when (val entry = data.opt(i)) {
                    is JSONObject -> {
                        val hash = entry.str("hash").ifBlank { entry.str("infohash") }
                        if (hash.isNotBlank()) out += hash.lowercase()
                    }
                    is String -> out += entry.lowercase()
                }
            }
            is JSONObject -> {
                val names = data.keys()
                while (names.hasNext()) out += names.next().lowercase()
            }
        }
        return out
    }

    private suspend fun rdUnrestrict(key: String, link: String): String {
        val json = Net.postForm("$RD/unrestrict/link", mapOf("link" to link), rdHeaders(key))
        val direct = JSONObject(json).str("download")
        if (direct.isBlank()) throw IllegalStateException("Real-Debrid can't play this link. Choose another source.")
        return direct
    }

    // ------------------------------------------------------------ TorBox

    private fun tbHeaders(key: String) = mapOf("Authorization" to "Bearer $key")

    private suspend fun tbList(key: String): List<DebridItem> {
        val json = try {
            Net.get("$TB/torrents/mylist?bypass_cache=true", tbHeaders(key))
        } catch (e: HttpStatusException) {
            // An account with nothing in it answers 404 ITEM_NOT_FOUND, not an empty list.
            if (e.code == 404) return emptyList()
            throw e
        }
        val root = JSONObject(json)
        val data = root.opt("data")
        val array = when (data) {
            is JSONArray -> data
            is JSONObject -> JSONArray().put(data)
            null -> JSONArray()
            else -> JSONArray()
        }
        val result = ArrayList<DebridItem>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.str("id")
            if (id.isBlank()) continue
            val files = ArrayList<DebridFile>()
            val fileArray = obj.optJSONArray("files") ?: JSONArray()
            for (f in 0 until fileArray.length()) {
                val file = tbFile(fileArray.optJSONObject(f) ?: continue) ?: continue
                if (!isVideoFile(file.name)) continue
                files.add(file)
            }
            result.add(
                DebridItem(
                    key = "tb:$id",
                    provider = "tb",
                    title = obj.str("name").ifBlank { "Torrent" },
                    bytes = obj.optLong("size"),
                    status = obj.str("download_state").ifBlank { "unknown" },
                    files = files.sortedByDescending { it.bytes },
                )
            )
        }
        return result
    }

    private suspend fun tbFiles(key: String, id: String, item: DebridItem): List<DebridFile> {
        if (item.files.isNotEmpty()) return item.files
        val data = tbItem(key, id)
        val fileArray = data.optJSONArray("files") ?: return emptyList()
        val result = ArrayList<DebridFile>()
        for (i in 0 until fileArray.length()) {
            val file = tbFile(fileArray.optJSONObject(i) ?: continue) ?: continue
            if (!isVideoFile(file.name)) continue
            result.add(file)
        }
        return result.sortedByDescending { it.bytes }
    }

    /** Resolves a clean CDN URL from TorBox so the master API key is never embedded in playback URLs or caches. */
    private suspend fun tbDownload(key: String, torrentId: String, fileId: String): String {
        val url = "$TB/torrents/requestdl?token=" + URLEncoder.encode(key, "UTF-8") +
            "&torrent_id=${URLEncoder.encode(torrentId, "UTF-8")}&file_id=${URLEncoder.encode(fileId, "UTF-8")}"
        val json = Net.get(url, tbHeaders(key))
        val root = JSONObject(json)
        val direct = root.strOrNull("data")?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        if (direct.isNullOrBlank()) {
            throw IllegalStateException(root.strOrNull("detail") ?: "TorBox couldn't create a download link.")
        }
        return direct
    }

    // --------------------------------------------------------- Premiumize

    private fun pmHeaders(key: String) = mapOf("Authorization" to "Bearer $key")

    /** Premiumize answers errors with HTTP 200 too, so the envelope is what tells. */
    internal fun pmJson(text: String, what: String): JSONObject {
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: throw IllegalStateException("Premiumize didn't answer $what.")
        val status = root.str("status")
        if (status == "success") return root
        // /api/item/details returns the item object directly without a "status" envelope on success.
        if (status.isBlank() && (root.str("id").isNotBlank() || root.str("link").isNotBlank())) return root
        val message = root.str("message")
        val code = root.str("code")
        throw when (code) {
            "authentication_failed" -> IllegalStateException("Premiumize rejected the API key.")
            else -> IllegalStateException(
                if (message.isNotBlank()) "Premiumize: $message" else "Premiumize couldn't do that${if (code.isBlank()) "" else " ($code)"}.",
            )
        }
    }

    /** One playable file of a torrent and the signed address it plays from. */
    private class PmEntry(val file: DebridFile, val link: String)

    /**
     * Only entries Premiumize really resolved count: an unresolved one comes
     * back as its own address with no size, and only the signed CDN address plays.
     */
    private fun pmEntries(content: JSONArray?): List<PmEntry> {
        if (content == null) return emptyList()
        val out = ArrayList<PmEntry>()
        for (i in 0 until content.length()) {
            val entry = content.optJSONObject(i) ?: continue
            val link = entry.strOrNull("link")?.trim().orEmpty()
            val name = entry.str("path").ifBlank { entry.str("name") }
            val size = entry.optLong("size", 0L)
            val signed = runCatching { java.net.URI(link).host?.endsWith(".energycdn.com") == true }.getOrDefault(false)
            if (link.isBlank() || !(signed || size > 0L)) continue
            if (!isVideoFile(name) || isSampleFile(name)) continue
            val itemId = entry.strOrNull("id") ?: i.toString()
            out += PmEntry(DebridFile(itemId, name, size), link)
        }
        return out
    }

    /**
     * Links for a torrent Premiumize already has, straight from its cache: nothing is saved to the
     * cloud. A plain miss (success envelope, nothing playable) comes back empty so the caller can
     * fall through to a cloud transfer; a real failure — a rejected key above all — now throws
     * with its own message instead of posing as "not cached".
     */
    private suspend fun pmDirect(key: String, magnet: String): List<PmEntry> {
        val text = Net.postForm("$PM/transfer/directdl", mapOf("src" to magnet), pmHeaders(key))
        val root = pmJson(text, "the cached check")
        return pmEntries(root.optJSONArray("content"))
    }

    /** Every playable file under a cloud folder, one level of subfolders deep. */
    private suspend fun pmFolderEntries(key: String, folderId: String, depth: Int): List<PmEntry> {
        val id = URLEncoder.encode(folderId, "UTF-8")
        val root = pmJson(Net.get("$PM/folder/list?id=$id", pmHeaders(key)), "the folder")
        val content = root.optJSONArray("content") ?: return emptyList()
        val out = ArrayList<PmEntry>(pmEntries(content))
        if (depth < 1) {
            for (i in 0 until content.length()) {
                val entry = content.optJSONObject(i) ?: continue
                if (entry.str("type") != "folder") continue
                entry.strOrNull("id")?.let { out += pmFolderEntries(key, it, depth + 1) }
            }
        }
        return out
    }

    /**
     * A torrent Premiumize has not cached: queue it, wait for the cloud download
     * and read its files. What this creates is removed when it fails; a download
     * still running is left alone, as with the other providers.
     */
    private suspend fun pmThroughCloud(key: String, magnet: String, deleteUncached: Boolean = false): List<PmEntry> {
        val created = pmJson(
            Net.postForm("$PM/transfer/create", mapOf("src" to magnet), pmHeaders(key)),
            "the transfer",
        )
        val id = created.strOrNull("id") ?: throw IllegalStateException("Premiumize didn't accept this torrent.")
        try {
            var ticks = 0
            var transfer: JSONObject? = null
            while (true) {
                val list = pmJson(Net.get("$PM/transfer/list", pmHeaders(key)), "the transfer list")
                val all = list.optJSONArray("transfers")
                transfer = all?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull { it.str("id") == id } }
                val state = transfer?.str("status").orEmpty()
                if (state == "finished" || state == "seeding") break
                // error is today's word for it; waiting, banned, deleted and timeout are older ones.
                if (state in PM_FAILED) {
                    throw IllegalStateException("Premiumize can't play this release. Choose another source.")
                }
                // A just-created transfer can be missing from the next list: wait for it.
                if (ticks++ >= 5) throw notCached("Premiumize")
                delay(3_000)
            }
            val fileId = transfer?.strOrNull("file_id")
            val folderId = transfer?.strOrNull("folder_id")
            val files = when {
                fileId != null -> JSONArray().put(
                    pmJson(Net.get("$PM/item/details?id=${URLEncoder.encode(fileId, "UTF-8")}", pmHeaders(key)), "the file"),
                ).let { pmEntries(it) }
                folderId != null -> pmFolderEntries(key, folderId, 0)
                else -> throw IllegalStateException("Premiumize has no files for this release yet. Try again shortly.")
            }
            if (files.isEmpty()) throw IllegalStateException("No video files in this release.")
            return files
        } catch (error: Throwable) {
            if (deleteUncached || error !is NotCachedException) {
                withContext(NonCancellable) {
                    attempt { Net.postForm("$PM/transfer/delete", mapOf("id" to id), pmHeaders(key)) }
                }
            }
            throw error
        }
    }

    /** TorBox and Real-Debrid have a cached torrent on file; Premiumize hands out its links. */
    private suspend fun pmResolve(
        key: String,
        magnet: String,
        season: Int?,
        episode: Int?,
        fileIdx: Int?,
        filename: String?,
        deleteUncached: Boolean = false,
    ): PlayRequest {
        val entries = pmDirect(key, magnet).ifEmpty { pmThroughCloud(key, magnet, deleteUncached) }
        // pmEntries filters non-video files so its list indices don't match torrent-wide fileIdx.
        val picked = pickPackFile(entries.mapIndexed { i, entry -> PackFile(i, entry.file) }, season, episode, null, filename)
            ?: throw IllegalStateException("This release doesn't have that episode.")
        val entry = entries[picked.index]
        return PlayRequest(
            title = entry.file.name,
            subtitle = "PREMIUMIZE - ${bytesLabel(entry.file.bytes)}",
            url = entry.link,
            headers = mapOf("User-Agent" to UA_HEADER),
        )
    }

    /** The cloud's top level: a folder is one item with its files, a loose file an item of its own. */
    private suspend fun pmLibrary(key: String): List<DebridItem> = coroutineScope {
        val root = pmJson(Net.get("$PM/folder/list", pmHeaders(key)), "the folder list")
        val content = root.optJSONArray("content") ?: JSONArray()
        val folders = ArrayList<Pair<String, String>>()
        val loose = ArrayList<DebridItem>()
        for (i in 0 until content.length()) {
            val entry = content.optJSONObject(i) ?: continue
            val id = entry.strOrNull("id") ?: continue
            val name = entry.str("name")
            if (entry.str("type") == "folder") {
                folders += id to name
            } else if (isVideoFile(name) && !isSampleFile(name)) {
                val file = DebridFile(id, name, entry.optLong("size", 0L))
                loose += DebridItem(key = "pm:f:$id", provider = "pm", title = name, bytes = file.bytes, status = "finished", files = listOf(file))
            }
        }
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        val folderItems = folders.map { (id, name) ->
            async {
                gate.withPermit {
                    attempt {
                        val files = pmFolderEntries(key, id, 0).map { it.file }.sortedByDescending { it.bytes }
                        if (files.isEmpty()) null else DebridItem(
                            key = "pm:d:$id",
                            provider = "pm",
                            title = name.ifBlank { "Folder" },
                            bytes = files.sumOf { it.bytes },
                            status = "finished",
                            files = files,
                        )
                    }.getOrNull()
                }
            }
        }.awaitAll().filterNotNull()
        folderItems + loose
    }

    /**
     * Which of [hashes] Premiumize already has, or null when the answer cannot
     * be trusted. It drops blank entries, which would shift every answer.
     */
    private suspend fun pmCached(key: String, hashes: List<String>): Set<String>? {
        val body = hashes.joinToString("&") { "items[]=" + URLEncoder.encode(it, "UTF-8") }.toByteArray()
        val root = pmJson(
            Net.request(
                "POST",
                "$PM/cache/check",
                pmHeaders(key) + ("Content-Type" to "application/x-www-form-urlencoded"),
                body,
            ),
            "the cache check",
        )
        val flags = root.optJSONArray("response") ?: return null
        if (flags.length() != hashes.size) return null
        return hashes.filterIndexed { index, _ -> flags.optBoolean(index, false) }.mapNotNull { normalizeHash(it) }.toSet()
    }

    private val PM_FAILED = setOf("error", "waiting", "banned", "deleted", "timeout")

    private const val UA_HEADER =
        "Mozilla/5.0 (Linux; Android 11; SHIELD Android TV) AppleWebKit/537.36 AndroidTV/1.0"

    // Real-Debrid's eleven states. Everything that is still being prepared counts
    // as "not cached": compressing and uploading included, so a release on its
    // way to the CDN is kept, never deleted as a failure.
    private val RD_FATAL = setOf("error", "magnet_error", "dead", "virus")
    private val RD_NOT_CACHED = setOf("queued", "downloading", "compressing", "uploading")
    // TorBox states carry detail after them ("stalled (no seeds)", "failed (uploading)")
    // and borrow qBittorrent names, so they are matched by prefix.
    private val TB_FATAL_PREFIX = listOf("failed", "error", "missingfiles")
    private val TB_NOT_CACHED_PREFIX = listOf(
        "stalled", "downloading", "queued", "metad", "paused", "checking", "allocating", "forcing",
    )
    // Only a fallback for a response without the two flags below.
    private val TB_READY = setOf("cached", "completed", "finished", "downloaded")
    private val SAMPLE = Regex("(?i)(^|[/_.\\- ])sample([/_.\\- ]|$)")
    private val EPISODE_MARK = Regex("(?i)(?:s\\d{1,2}[\\s._-]*e\\d{1,3}|(?<!\\d)\\d{1,2}x\\d{1,3}(?!\\d))")

    private fun isSampleFile(name: String): Boolean = SAMPLE.containsMatchIn(name)
}

/** One entry in a torrent's file list, in the order the provider lists it. */
internal data class PackFile(val index: Int, val file: DebridFile)

/** Hex info hash for a provider call, from hex or base32 magnet text. */
internal fun normalizeHash(raw: String?): String? {
    val value = raw?.trim()?.lowercase().orEmpty()
    if (value.length == 40 && value.all { it.isDigit() || it in 'a'..'f' }) return value
    if (value.length == 32) {
        val hex = base32ToHex(value)
        if (hex.length == 40) return hex
    }
    return null
}

private fun base32ToHex(value: String): String {
    val alphabet = "abcdefghijklmnopqrstuvwxyz234567"
    var buffer = 0L
    var bits = 0
    val out = StringBuilder()
    for (c in value) {
        val index = alphabet.indexOf(c)
        if (index < 0) return ""
        buffer = (buffer shl 5) or index.toLong()
        bits += 5
        if (bits >= 8) {
            bits -= 8
            out.append(((buffer shr bits) and 0xFF).toInt().toString(16).padStart(2, '0'))
        }
    }
    return out.toString()
}
