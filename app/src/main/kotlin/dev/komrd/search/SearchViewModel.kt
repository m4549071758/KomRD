package dev.komrd.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import coil3.ImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.library.ImageLoaderProvider
import dev.komrd.core.data.library.LibraryRepository
import dev.komrd.core.data.search.SearchRepository
import dev.komrd.core.data.server.ServerRepository
import dev.komrd.core.datastore.ActiveServerStore
import dev.komrd.core.model.Book
import dev.komrd.core.model.Library
import dev.komrd.core.model.Series
import dev.komrd.core.model.Server
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SearchTab { SERIES, BOOKS }

data class SearchUiState(
    val loading: Boolean = true,
    val servers: List<Server> = emptyList(),
    val activeServerId: String? = null,
    val query: String = "",
    val selectedTab: SearchTab = SearchTab.SERIES,
    val libraries: List<Library> = emptyList(),
    val selectedLibraryId: String? = null,
) {
    val activeServer: Server?
        get() = servers.firstOrNull { it.id == activeServerId } ?: servers.firstOrNull()
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class SearchViewModel
    @Inject
    constructor(
        serverRepository: ServerRepository,
        private val activeServerStore: ActiveServerStore,
        private val libraryRepository: LibraryRepository,
        private val searchRepository: SearchRepository,
        private val imageLoaders: ImageLoaderProvider,
    ) : ViewModel() {
        private val mutableState = MutableStateFlow(SearchUiState())
        val uiState: StateFlow<SearchUiState> = mutableState.asStateFlow()

        private data class SearchRequest(
            val server: Server,
            val libraryId: String?,
            val query: String,
        )

        /**
         * 検索条件。入力のたびに変わる[mutableState]から必要な値だけを取り出し、
         * debounceが済むまで再検索しない。サーバ未登録・クエリ空はnull。
         */
        private val requests: Flow<SearchRequest?> =
            combine(
                mutableState.map { it.activeServer to it.selectedLibraryId }.distinctUntilChanged(),
                mutableState.map { it.query }.distinctUntilChanged().debounce(QUERY_DEBOUNCE_MS),
            ) { (server, libraryId), query ->
                if (server == null || query.isBlank()) null else SearchRequest(server, libraryId, query)
            }.distinctUntilChanged()

        val seriesPaging: Flow<PagingData<Series>> =
            requests
                .flatMapLatest { request ->
                    if (request == null) {
                        flowOf(PagingData.empty())
                    } else {
                        searchRepository.searchSeriesPager(request.server, request.query, request.libraryId)
                    }
                }.cachedIn(viewModelScope)

        val booksPaging: Flow<PagingData<Book>> =
            requests
                .flatMapLatest { request ->
                    if (request == null) {
                        flowOf(PagingData.empty())
                    } else {
                        searchRepository.searchBooksPager(request.server, request.query, request.libraryId)
                    }
                }.cachedIn(viewModelScope)

        init {
            viewModelScope.launch {
                combine(serverRepository.servers, activeServerStore.activeServerId, ::Pair)
                    .collect { (servers, activeId) ->
                        mutableState.update {
                            it.copy(loading = false, servers = servers, activeServerId = activeId)
                        }
                    }
            }
            viewModelScope.launch {
                mutableState
                    .map { it.activeServer }
                    .distinctUntilChanged()
                    .collectLatest { server ->
                        // 前のサーバのLibraryで絞り込んだままにしない。
                        mutableState.update { it.copy(libraries = emptyList(), selectedLibraryId = null) }
                        if (server != null) loadLibraries(server)
                    }
            }
        }

        private suspend fun loadLibraries(server: Server) {
            when (val result = libraryRepository.libraries(server)) {
                is KomgaResult.Success -> mutableState.update { it.copy(libraries = result.value) }
                is KomgaResult.Failure -> mutableState.update { it.copy(libraries = emptyList()) }
            }
        }

        fun onQueryChanged(query: String) {
            mutableState.update { it.copy(query = query) }
        }

        fun onTabSelected(tab: SearchTab) {
            mutableState.update { it.copy(selectedTab = tab) }
        }

        fun onSelectServer(id: String) {
            viewModelScope.launch { activeServerStore.setActive(id) }
        }

        fun onSelectLibrary(libraryId: String?) {
            mutableState.update { it.copy(selectedLibraryId = libraryId) }
        }

        fun imageLoaderFor(server: Server): ImageLoader = imageLoaders.forServer(server)

        private companion object {
            const val QUERY_DEBOUNCE_MS = 300L
        }
    }
