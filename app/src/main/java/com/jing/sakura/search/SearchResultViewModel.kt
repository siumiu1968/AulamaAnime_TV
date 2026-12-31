package com.jing.sakura.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.cachedIn
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.GuestLibraryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SearchResultViewModel(
    val keyword: String,
    private val webPageRepository: WebPageRepository,
    val sourceId: String,
    private val authRepository: AulamaAuthRepository,
    private val guestLibraryStore: GuestLibraryStore
) : ViewModel() {

    val pager = Pager(
        PagingConfig(pageSize = webPageRepository.requireAnimationSource(sourceId).pageSize),
        pagingSourceFactory = {
            AnimeDataPagingSource {
                webPageRepository.searchAnimation(keyword, it, sourceId)
            }
        }
    ).flow.cachedIn(viewModelScope)

    private val favoritesMutex = Mutex()
    private val _favoriteIds = MutableStateFlow<Set<String>>(emptySet())
    val favoriteIds = _favoriteIds.asStateFlow()
    private val _favoriteError = MutableStateFlow("")
    val favoriteError = _favoriteError.asStateFlow()

    fun refreshFavorites() {
        viewModelScope.launch(Dispatchers.IO) {
            favoritesMutex.withLock {
                runCatching {
                    if (authRepository.session.value == null) guestLibraryStore.favorites.value
                        .filter { it.sourceTypeId == sourceId }.map { it.id }.toSet()
                    else authRepository.fetchFavorites(sourceId).map { it.id }.toSet()
                }.onSuccess { _favoriteIds.value = it; _favoriteError.value = "" }
                    .onFailure { _favoriteError.value = "未能讀取收藏，請稍後再試" }
            }
        }
    }
}
