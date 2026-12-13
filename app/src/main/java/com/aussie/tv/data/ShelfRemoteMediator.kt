package com.aussie.tv.data

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Paging 3 RemoteMediator that persists shelf pages into [CatalogDb] (offline-first).
 * Room can replace CatalogDb later; the mediator contract stays the same.
 */
@OptIn(ExperimentalPagingApi::class)
class ShelfRemoteMediator(
    private val prefs: Prefs,
    private val shelf: Shelf,
    private val db: CatalogDb,
) : RemoteMediator<Int, TmdbCard>() {

    @Volatile private var nextUpstreamPage = 1
    @Volatile private var nextDbPage = 1

    override suspend fun load(loadType: LoadType, state: PagingState<Int, TmdbCard>): MediatorResult {
        val startPage = when (loadType) {
            LoadType.REFRESH -> {
                nextUpstreamPage = 1
                nextDbPage = 1
                1
            }
            LoadType.PREPEND -> return MediatorResult.Success(endOfPaginationReached = true)
            LoadType.APPEND -> {
                if (state.lastItemOrNull() == null) return MediatorResult.Success(endOfPaginationReached = true)
                nextUpstreamPage
            }
        }
        if (startPage > ShelfPagingSource.MAX_PAGE) {
            return MediatorResult.Success(endOfPaginationReached = true)
        }
        return try {
            val collected = ArrayList<TmdbCard>()
            var lastError: Throwable? = null
            var pagesRead = 0
            for (step in 0 until 2) {
                val p = startPage + step
                if (p > ShelfPagingSource.MAX_PAGE) break
                val res = attempt { TmdbShelves.page(prefs, shelf, p) }
                res.onSuccess {
                    collected += it
                    pagesRead++
                }.onFailure { lastError = it }
            }
            if (collected.isEmpty() && lastError != null) {
                return MediatorResult.Error(lastError)
            }
            val items = collected.distinctBy { it.key }
            withContext(Dispatchers.IO) {
                if (loadType == LoadType.REFRESH) db.clearShelf(shelf.key)
                var p = nextDbPage
                items.chunked(20).forEach { chunk ->
                    db.putShelfPage(shelf.key, p++, chunk)
                }
                nextDbPage = p
            }
            nextUpstreamPage = startPage + pagesRead.coerceAtLeast(1)
            MediatorResult.Success(endOfPaginationReached = items.isEmpty() || nextUpstreamPage > ShelfPagingSource.MAX_PAGE)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            MediatorResult.Error(e)
        }
    }
}
