package dev.komrd.feature.library

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.library.ImageLoaderProvider
import dev.komrd.core.data.reader.BookOverviewRepository
import dev.komrd.core.data.server.ServerRepository
import dev.komrd.core.model.BookOverview
import dev.komrd.core.model.ReadStatus
import dev.komrd.core.model.Server
import dev.komrd.core.sync.ReadStatusUpdater
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface BookDetailUiState {
    data object Loading : BookDetailUiState

    data class Success(
        val overview: BookOverview,
        val server: Server,
        val updating: Boolean = false,
        val updateFailed: Boolean = false,
    ) : BookDetailUiState

    data class Error(
        @StringRes val message: Int,
    ) : BookDetailUiState
}

@HiltViewModel
class BookDetailViewModel
    @Inject
    constructor(
        private val serverRepository: ServerRepository,
        private val bookOverviewRepository: BookOverviewRepository,
        private val readStatusUpdater: ReadStatusUpdater,
        private val imageLoaders: ImageLoaderProvider,
    ) : ViewModel() {
        private val _state = MutableStateFlow<BookDetailUiState>(BookDetailUiState.Loading)
        val state: StateFlow<BookDetailUiState> = _state.asStateFlow()

        private var target: Pair<String, String>? = null
        private var refreshJob: Job? = null

        fun bind(
            serverId: String,
            bookId: String,
        ) {
            if (target != null) return
            target = serverId to bookId
            load(serverId, bookId)
        }

        fun retry() {
            target?.let { (serverId, bookId) -> load(serverId, bookId) }
        }

        /** 読書から戻ったときに既読・未読を取り直す。取得できなければ前の表示を残す。 */
        fun refresh() {
            val current = _state.value as? BookDetailUiState.Success ?: return
            if (current.updating) return
            refreshJob?.cancel()
            refreshJob =
                viewModelScope.launch {
                    val result = bookOverviewRepository.loadOverview(current.server, current.overview.id)
                    if (result is KomgaResult.Success) _state.value = current.copy(overview = result.value)
                }
        }

        fun setRead(read: Boolean) {
            val current = _state.value as? BookDetailUiState.Success ?: return
            if (current.updating) return
            refreshJob?.cancel()
            _state.value = current.copy(updating = true, updateFailed = false)
            viewModelScope.launch {
                val status = if (read) ReadStatus.READ else ReadStatus.UNREAD
                _state.value =
                    when (readStatusUpdater.setBookRead(current.server, current.overview.id, read)) {
                        is KomgaResult.Success ->
                            current.copy(overview = current.overview.copy(readStatus = status), updateFailed = false)
                        is KomgaResult.Failure -> current.copy(updateFailed = true)
                    }
            }
        }

        private fun load(
            serverId: String,
            bookId: String,
        ) {
            _state.value = BookDetailUiState.Loading
            viewModelScope.launch {
                val server = serverRepository.byId(serverId)
                _state.value =
                    if (server == null) {
                        BookDetailUiState.Error(R.string.book_detail_server_not_found)
                    } else {
                        when (val result = bookOverviewRepository.loadOverview(server, bookId)) {
                            is KomgaResult.Success -> BookDetailUiState.Success(result.value, server)
                            is KomgaResult.Failure -> BookDetailUiState.Error(R.string.book_detail_load_error)
                        }
                    }
            }
        }

        fun imageLoaderFor(server: Server): ImageLoader = imageLoaders.forServer(server)
    }
