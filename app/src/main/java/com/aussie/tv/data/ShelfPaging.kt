package com.aussie.tv.data

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState

/**
 * Paging 3 source for a TMDB/Cinemeta/Collections shelf.
 *
 * One TMDB page = 20 items. UI previously fetched 2 pages per step to compensate
 * for English-only filtering; [pageSize] controls upstream pages per load.
 */
class ShelfPagingSource(
    private val prefs: Prefs,
    private val shelf: Shelf,
    private val upstreamPagesPerLoad: Int = 2,
) : PagingSource<Int, TmdbCard>() {

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, TmdbCard> {
        val start = params.key ?: 1
        return try {
            val collected = ArrayList<TmdbCard>()
            var lastError: Throwable? = null
            var endReached = false
            var pagesRead = 0
            for (step in 0 until upstreamPagesPerLoad) {
                val page = start + step
                if (page > MAX_PAGE) {
                    endReached = true
                    break
                }
                val res = attempt { TmdbShelves.page(prefs, shelf, page) }
                if (res.isSuccess) {
                    val batch = res.getOrDefault(emptyList())
                    pagesRead++
                    if (batch.isEmpty()) {
                        endReached = true
                        break
                    }
                    collected += batch
                } else {
                    lastError = res.exceptionOrNull()
                    break
                }
            }
            if (collected.isEmpty() && lastError != null) {
                return LoadResult.Error(lastError)
            }
            val items = collected.distinctBy { it.key }
            val next = (start + pagesRead).takeIf { !endReached && pagesRead > 0 && it <= MAX_PAGE && items.isNotEmpty() }
            LoadResult.Page(
                data = items,
                prevKey = if (start == 1) null else (start - upstreamPagesPerLoad).coerceAtLeast(1),
                nextKey = next,
            )
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (e: Exception) {
            LoadResult.Error(e)
        }
    }

    override fun getRefreshKey(state: PagingState<Int, TmdbCard>): Int? {
        val anchor = state.anchorPosition ?: return null
        val page = state.closestPageToPosition(anchor) ?: return null
        return page.prevKey?.plus(upstreamPagesPerLoad) ?: page.nextKey?.minus(upstreamPagesPerLoad)
    }

    companion object {
        const val MAX_PAGE = 25

        fun pager(prefs: Prefs, shelf: Shelf): Pager<Int, TmdbCard> = Pager(
            config = PagingConfig(
                pageSize = 20 * 2,
                prefetchDistance = 14,
                enablePlaceholders = false,
                initialLoadSize = 40,
            ),
            pagingSourceFactory = { ShelfPagingSource(prefs, shelf) },
        )
    }
}
