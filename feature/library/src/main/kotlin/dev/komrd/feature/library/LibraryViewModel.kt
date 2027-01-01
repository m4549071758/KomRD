package dev.komrd.feature.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import coil3.ImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.komrd.core.data.library.ImageLoaderProvider
import dev.komrd.core.data.library.LibraryRepository
import dev.komrd.core.datastore.ActiveServerStore
import dev.komrd.core.datastore.LibraryFilterStore
import dev.komrd.core.datastore.LibraryFilters
import dev.komrd.core.model.Library
import dev.komrd.core.model.ReadStatusFilter
import dev.komrd.core.model.Series
import dev.komrd.core.model.SeriesSort
import dev.komrd.core.model.Server
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
@Suppress("TooManyFunctions") // 画面の操作ごとの公開関数と、その補助。
class LibraryViewModel
    @Inject
    constructor(
        private val getServerLibraryGroups: GetServerLibraryGroupsUseCase,
        private val libraryRepository: LibraryRepository,
        private val activeServerStore: ActiveServerStore,
        private val libraryFilterStore: LibraryFilterStore,
        private val imageLoaders: ImageLoaderProvider,
        private val savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        /**
         * 開きたいライブラリ。遷移引数が初期値で、以後はユーザーの選択で上書きする。
         * 一覧を取得できないうちは保持し、取得できた時点で適用する。プロセス再生成後も引き継ぐ。
         */
        private var requested: LibraryKey
            get() = LibraryKey(savedStateHandle[KEY_SERVER_ID], savedStateHandle[KEY_LIBRARY_ID])
            set(value) {
                savedStateHandle[KEY_SERVER_ID] = value.serverId
                savedStateHandle[KEY_LIBRARY_ID] = value.libraryId
            }

        private val refreshes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        private val selection = MutableStateFlow<LibrarySelection?>(null)

        private val mutableState = MutableStateFlow(LibraryUiState())
        val uiState: StateFlow<LibraryUiState> = mutableState.asStateFlow()

        @OptIn(ExperimentalCoroutinesApi::class)
        val seriesPaging: Flow<PagingData<Series>> =
            selection
                .flatMapLatest { sel ->
                    if (sel == null) {
                        flowOf(PagingData.empty())
                    } else {
                        libraryRepository.seriesPager(
                            server = sel.server,
                            libraryId = sel.libraryId,
                            sort = sel.filters.sort.toApiSort(),
                            readStatusFilter = sel.filters.readStatusFilter,
                        )
                    }
                }.cachedIn(viewModelScope)

        init {
            viewModelScope.launch {
                combine(
                    getServerLibraryGroups(refreshes),
                    activeServerStore.activeServerId,
                ) { groups, activeId -> groups to activeId }
                    .collectLatest { (groups, activeId) -> onGroupsLoaded(groups, activeId) }
            }
        }

        private suspend fun onGroupsLoaded(
            groups: List<ServerLibraries>,
            activeId: String?,
        ) {
            if (groups.isEmpty()) {
                selection.value = null
                mutableState.value = LibraryUiState(loading = false, noServer = true)
                return
            }
            mutableState.update { it.copy(noServer = false, serverGroups = groups) }
            val target = requested
            val group =
                groups.firstOrNull { it.server.id == target.serverId }
                    ?: groups.firstOrNull { it.server.id == mutableState.value.selectedServer?.id }
                    ?: groups.firstOrNull { it.server.id == activeId }
                    ?: groups.first()
            val library =
                group.libraries.firstOrNull { it.id == target.libraryId }
                    ?: group.libraries.firstOrNull().takeUnless { mayAppearLater(target, group) }
            when {
                library != null -> {
                    requested = LibraryKey(group.server.id, library.id)
                    applySelection(group.server, library)
                }
                group.loading -> mutableState.update { it.copy(loading = true) }
                else -> showWithoutLibrary(group)
            }
        }

        /** 前回の内容しか手元に無いうちは、指定されたライブラリが無くても、無いとは決められない。 */
        private fun mayAppearLater(
            target: LibraryKey,
            group: ServerLibraries,
        ): Boolean {
            val isTargetServer = target.libraryId != null && target.serverId == group.server.id
            return isTargetServer && (group.loading || group.error != null)
        }

        private fun showWithoutLibrary(group: ServerLibraries) {
            selection.value = null
            mutableState.update {
                it.copy(
                    loading = false,
                    selectedServer = group.server,
                    selectedLibrary = null,
                    selectedServerError = group.error,
                )
            }
        }

        /** 保存済みのソート/フィルタを読み込んで表示を切り替える。読込中に別のライブラリが選ばれたら何もしない。 */
        private suspend fun applySelection(
            server: Server,
            library: Library,
        ) {
            val filters = libraryFilterStore.filters(server.id, library.id).first()
            if (requested != LibraryKey(server.id, library.id)) return
            selection.value = LibrarySelection(server, library.id, filters)
            mutableState.update {
                it.copy(
                    loading = false,
                    selectedServer = server,
                    selectedLibrary = library,
                    selectedServerError = null,
                    currentSort = filters.sort,
                    readStatusFilter = filters.readStatusFilter,
                )
            }
        }

        fun onSelectLibrary(
            serverId: String,
            libraryId: String,
        ) {
            val state = mutableState.value
            val group = state.serverGroups.firstOrNull { it.server.id == serverId } ?: return
            val library = group.libraries.firstOrNull { it.id == libraryId } ?: return
            requested = LibraryKey(serverId, libraryId)
            viewModelScope.launch {
                applySelection(group.server, library)
                if (serverId != state.selectedServer?.id) activeServerStore.setActive(serverId)
            }
        }

        fun onSortChanged(sort: SeriesSort) {
            changeFilters { serverId, libraryId -> libraryFilterStore.setSort(serverId, libraryId, sort) }
        }

        fun onFilterChanged(filter: ReadStatusFilter) =
            changeFilters { serverId, libraryId -> libraryFilterStore.setReadStatusFilter(serverId, libraryId, filter) }

        private fun changeFilters(save: suspend (serverId: String, libraryId: String) -> Unit) {
            val server = mutableState.value.selectedServer ?: return
            val library = mutableState.value.selectedLibrary ?: return
            viewModelScope.launch {
                save(server.id, library.id)
                applySelection(server, library)
            }
        }

        fun onRetry() {
            mutableState.update { it.copy(loading = true) }
            refreshes.tryEmit(Unit)
        }

        /** 前面に戻ったとき、取得できていないサーバがあれば取り直す。 */
        fun onResume() {
            if (mutableState.value.serverGroups.any { it.needsRefresh }) refreshes.tryEmit(Unit)
        }

        fun imageLoaderFor(server: Server): ImageLoader = imageLoaders.forServer(server)

        private companion object {
            const val KEY_SERVER_ID = "serverId"
            const val KEY_LIBRARY_ID = "libraryId"
        }
    }

private data class LibraryKey(
    val serverId: String?,
    val libraryId: String?,
)

private data class LibrarySelection(
    val server: Server,
    val libraryId: String,
    val filters: LibraryFilters,
)
