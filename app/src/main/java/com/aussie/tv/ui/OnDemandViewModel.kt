package com.aussie.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.Shelf
import com.aussie.tv.data.ShelfPagingSource
import com.aussie.tv.data.TmdbCard
import com.aussie.tv.data.TmdbStatus
import com.aussie.tv.data.TmdbShelves
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job

class OnDemandViewModel : ViewModel() {

    private class CachedShelf(
        val scope: CoroutineScope,
        val flow: Flow<PagingData<TmdbCard>>,
    )

    /** Most recently used first: evicted pagers cancel their child scope so Multicaster coroutines don't leak (M25). */
    private val shelfFlows = object : LinkedHashMap<String, CachedShelf>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedShelf>): Boolean {
            if (size > MAX_CACHED_FLOWS) {
                eldest.value.scope.cancel()
                return true
            }
            return false
        }
    }

    val tmdbStatus: StateFlow<TmdbStatus> = TmdbShelves.status

    fun shelfPager(prefs: Prefs, shelf: Shelf): Flow<PagingData<TmdbCard>> {
        // The key, token and MDBList key are credentials: a new account must never be
        // shown another one's cached pages (M25).
        val key = "${shelf.key}|${prefs.tmdbKey}|${prefs.tmdbToken}|${prefs.mdblistKey}"
        return synchronized(shelfFlows) {
            shelfFlows.getOrPut(key) {
                val childScope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext.job))
                CachedShelf(childScope, ShelfPagingSource.pager(prefs, shelf).flow.cachedIn(childScope))
            }.flow
        }
    }

    private companion object {
        const val MAX_CACHED_FLOWS = 24
    }
}
