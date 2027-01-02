package dev.komrd.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import coil3.ImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.library.ImageLoaderProvider
import dev.komrd.core.data.library.LibraryRepository
import dev.komrd.core.data.server.ServerRepository
import dev.komrd.core.model.Book
import dev.komrd.core.model.Server
import dev.komrd.core.sync.ReadStatusUpdater
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import javax.inject.Inject

/** シリーズ全巻の既読・未読の切り替え。確認を求めてから完了するまでの状態。 */
data class SeriesReadChange(
    val read: Boolean,
    val updating: Boolean = false,
    val failed: Boolean = false,
)

@HiltViewModel
class SeriesDetailViewModel
    @Inject
    constructor(
        private val serverRepository: ServerRepository,
        private val libraryRepository: LibraryRepository,
        private val readStatusUpdater: ReadStatusUpdater,
        private val imageLoaders: ImageLoaderProvider,
    ) : ViewModel() {
        private var seriesId: String? = null
        private val serverFlow = MutableStateFlow<Server?>(null)

        val server: StateFlow<Server?> = serverFlow.asStateFlow()

        private val mutableReadChange = MutableStateFlow<SeriesReadChange?>(null)
        val readChange: StateFlow<SeriesReadChange?> = mutableReadChange.asStateFlow()

        private val mutableReadChanged = MutableSharedFlow<Unit>()

        /** 切り替えが終わったとき。一覧を取り直す合図。 */
        val readChanged: SharedFlow<Unit> = mutableReadChanged.asSharedFlow()

        @OptIn(ExperimentalCoroutinesApi::class)
        val booksPaging: Flow<PagingData<Book>> =
            serverFlow
                .filterNotNull()
                .flatMapLatest { srv ->
                    val id = seriesId
                    if (id == null) flowOf(PagingData.empty()) else libraryRepository.booksPager(srv, id)
                }.cachedIn(viewModelScope)

        /** ナビ引数を一度だけ受け取り、Serverを解決する。 */
        fun bind(
            serverId: String,
            seriesId: String,
        ) {
            if (this.seriesId != null) return
            this.seriesId = seriesId
            viewModelScope.launch { serverFlow.value = serverRepository.byId(serverId) }
        }

        fun requestReadChange(read: Boolean) {
            mutableReadChange.value = SeriesReadChange(read)
        }

        fun cancelReadChange() {
            if (mutableReadChange.value?.updating != true) mutableReadChange.value = null
        }

        fun confirmReadChange() {
            val change = mutableReadChange.value?.takeUnless { it.updating }
            val server = serverFlow.value
            val id = seriesId
            if (change == null || server == null || id == null) return
            mutableReadChange.value = change.copy(updating = true, failed = false)
            viewModelScope.launch {
                when (readStatusUpdater.setSeriesRead(server, id, change.read)) {
                    is KomgaResult.Success -> {
                        mutableReadChange.value = null
                        mutableReadChanged.emit(Unit)
                    }
                    is KomgaResult.Failure -> mutableReadChange.value = change.copy(updating = false, failed = true)
                }
            }
        }

        fun imageLoaderFor(server: Server): ImageLoader = imageLoaders.forServer(server)
    }
