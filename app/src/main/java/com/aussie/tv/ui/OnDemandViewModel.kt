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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

class OnDemandViewModel : ViewModel() {

    /** Most recently used first: a long session browsing many shelves never piles up pagers (M25). */
    private val shelfFlows = object : LinkedHashMap<String, Flow<PagingData<TmdbCard>>>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Flow<PagingData<TmdbCard>>>): Boolean =
            size > MAX_CACHED_FLOWS
    }

    val tmdbStatus: StateFlow<TmdbStatus> = TmdbShelves.status

    fun shelfPager(prefs: Prefs, shelf: Shelf): Flow<PagingData<TmdbCard>> {
        // The key and the token are both credentials: a new account must never be
        // shown another one's cached pages (M25).
        val key = "${shelf.key}|${prefs.tmdbKey}|${prefs.tmdbToken}"
        return synchronized(shelfFlows) {
            shelfFlows.getOrPut(key) {
                ShelfPagingSource.pager(prefs, shelf).flow.cachedIn(viewModelScope)
            }
        }
    }

    private companion object {
        const val MAX_CACHED_FLOWS = 24
    }
}
