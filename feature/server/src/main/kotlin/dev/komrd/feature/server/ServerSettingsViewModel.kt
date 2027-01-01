package dev.komrd.feature.server

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.server.ServerSettingsRepository
import dev.komrd.core.data.server.UserRepository
import dev.komrd.core.model.ServerSettings
import dev.komrd.core.model.SettingsUpdate
import dev.komrd.core.model.UserAccount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface ServerSettingsUiState {
    data object Loading : ServerSettingsUiState

    data class Error(
        val message: String,
    ) : ServerSettingsUiState

    /**
     * 設定編集可能状態。[isAdmin]がfalseのときは読取のみ+警告表示。
     * [original]は取得時のスナップショットで差分PATCHの比較基準。
     */
    data class Content(
        val original: ServerSettings,
        val form: ServerSettingsForm,
        val user: UserAccount?,
        val isAdmin: Boolean,
        val saving: Boolean = false,
        val feedback: ServerSettingsFeedback? = null,
    ) : ServerSettingsUiState
}

sealed interface ServerSettingsFeedback {
    data class Success(
        @StringRes val message: Int,
    ) : ServerSettingsFeedback

    /** [detail]はサーバや通信が返した詳細。 */
    data class Failure(
        @StringRes val message: Int,
        val detail: String? = null,
    ) : ServerSettingsFeedback
}

data class ServerSettingsForm(
    val deleteEmptyCollections: Boolean = false,
    val deleteEmptyReadLists: Boolean = false,
    val taskPoolSize: String = "",
    val rememberMeDurationDays: String = "",
    val renewRememberMeKey: Boolean = false,
    val serverPort: String = "",
    val serverContextPath: String = "",
    val thumbnailSize: String = "",
    val koboPort: String = "",
    val koboProxy: Boolean = false,
)

/** thumbnailSizeの選択肢（Komga enum: DEFAULT/MEDIUM/LARGE/XLARGE）。 */
val ThumbnailSizeOptions = listOf("DEFAULT", "MEDIUM", "LARGE", "XLARGE")

@HiltViewModel
@Suppress("TooManyFunctions")
class ServerSettingsViewModel
    @Inject
    constructor(
        private val settingsRepository: ServerSettingsRepository,
        private val userRepository: UserRepository,
    ) : ViewModel() {
        private val _state = MutableStateFlow<ServerSettingsUiState>(ServerSettingsUiState.Loading)
        val state: StateFlow<ServerSettingsUiState> = _state.asStateFlow()

        private var bound = false

        fun bind(serverId: String) {
            if (bound) return
            bound = true
            viewModelScope.launch {
                val settingsResult = settingsRepository.get(serverId)
                val userResult = userRepository.currentUser(serverId)
                when (settingsResult) {
                    is KomgaResult.Failure ->
                        _state.value =
                            ServerSettingsUiState.Error(settingsResult.error.message)
                    is KomgaResult.Success -> {
                        val user = (userResult as? KomgaResult.Success)?.value
                        val isAdmin = user?.let { userRepository.isAdmin(it) } ?: false
                        _state.value =
                            ServerSettingsUiState.Content(
                                original = settingsResult.value,
                                form = settingsResult.value.toForm(),
                                user = user,
                                isAdmin = isAdmin,
                            )
                    }
                }
            }
        }

        fun onDeleteEmptyCollectionsChange(value: Boolean) = updateForm { it.copy(deleteEmptyCollections = value) }

        fun onDeleteEmptyReadListsChange(value: Boolean) = updateForm { it.copy(deleteEmptyReadLists = value) }

        fun onTaskPoolSizeChange(value: String) = updateForm { it.copy(taskPoolSize = value) }

        fun onRememberMeDurationDaysChange(value: String) = updateForm { it.copy(rememberMeDurationDays = value) }

        fun onRenewRememberMeKeyChange(value: Boolean) = updateForm { it.copy(renewRememberMeKey = value) }

        fun onServerPortChange(value: String) = updateForm { it.copy(serverPort = value) }

        fun onServerContextPathChange(value: String) = updateForm { it.copy(serverContextPath = value) }

        fun onThumbnailSizeChange(value: String) = updateForm { it.copy(thumbnailSize = value) }

        fun onKoboPortChange(value: String) = updateForm { it.copy(koboPort = value) }

        fun onKoboProxyChange(value: Boolean) = updateForm { it.copy(koboProxy = value) }

        fun onDismissFeedback() = updateContent { it.copy(feedback = null) }

        @Suppress("ReturnCount") // 非ADMIN/parse失敗/Content未確定の早期returnが明示的なため許容
        fun onSave(serverId: String) {
            val content = _state.value as? ServerSettingsUiState.Content ?: return
            if (!content.isAdmin) {
                showFeedback(ServerSettingsFeedback.Failure(R.string.server_settings_admin_required))
                return
            }
            val parsed =
                parseForm(content.form) ?: run {
                    showFeedback(ServerSettingsFeedback.Failure(R.string.server_settings_invalid_number))
                    return
                }
            val update = SettingsUpdate.diff(content.original, parsed)
            if (update.isEmpty) {
                showFeedback(ServerSettingsFeedback.Success(R.string.server_settings_no_changes))
                return
            }
            viewModelScope.launch {
                updateContent { it.copy(saving = true, feedback = null) }
                when (val result = settingsRepository.update(serverId, update)) {
                    is KomgaResult.Success -> {
                        // 保存後はoriginalを最新へ更新し、次回差分の基準をリセットする
                        val saved = content.original.updatedBy(parsed)
                        updateContent {
                            it.copy(
                                original = saved,
                                form = saved.toForm(),
                                saving = false,
                                feedback = ServerSettingsFeedback.Success(R.string.server_settings_saved),
                            )
                        }
                    }
                    is KomgaResult.Failure -> {
                        updateContent {
                            it.copy(
                                saving = false,
                                feedback =
                                    ServerSettingsFeedback.Failure(
                                        R.string.server_form_error_save_failed,
                                        result.error.message,
                                    ),
                            )
                        }
                    }
                }
            }
        }

        /** 空欄はnull(変更しない)。入力があるのに数値でない項目があればnullを返す。 */
        private fun parseForm(form: ServerSettingsForm): ServerSettings? {
            val numbers = listOf(form.taskPoolSize, form.rememberMeDurationDays, form.serverPort, form.koboPort)
            if (numbers.any { it.isNotBlank() && it.trim().toIntOrNull() == null }) return null
            return ServerSettings(
                deleteEmptyCollections = form.deleteEmptyCollections,
                deleteEmptyReadLists = form.deleteEmptyReadLists,
                taskPoolSize = form.taskPoolSize.trim().toIntOrNull(),
                rememberMeDurationDays = form.rememberMeDurationDays.trim().toLongOrNull(),
                renewRememberMeKey = form.renewRememberMeKey,
                koboPort = form.koboPort.trim().toIntOrNull(),
                koboProxy = form.koboProxy,
                thumbnailSize = form.thumbnailSize.ifBlank { null },
                serverPort = form.serverPort.trim().toIntOrNull(),
                serverContextPath = form.serverContextPath.ifBlank { null },
            )
        }

        /** 空欄(null)だった項目は、送信していないため元の値を残す。 */
        private fun ServerSettings.updatedBy(sent: ServerSettings): ServerSettings =
            sent.copy(
                taskPoolSize = sent.taskPoolSize ?: taskPoolSize,
                rememberMeDurationDays = sent.rememberMeDurationDays ?: rememberMeDurationDays,
                koboPort = sent.koboPort ?: koboPort,
                thumbnailSize = sent.thumbnailSize ?: thumbnailSize,
                serverPort = sent.serverPort ?: serverPort,
                serverContextPath = sent.serverContextPath ?: serverContextPath,
            )

        private fun ServerSettings.toForm(): ServerSettingsForm =
            ServerSettingsForm(
                deleteEmptyCollections = deleteEmptyCollections ?: false,
                deleteEmptyReadLists = deleteEmptyReadLists ?: false,
                taskPoolSize = taskPoolSize?.toString().orEmpty(),
                rememberMeDurationDays = rememberMeDurationDays?.toString().orEmpty(),
                renewRememberMeKey = renewRememberMeKey ?: false,
                serverPort = serverPort?.toString().orEmpty(),
                serverContextPath = serverContextPath.orEmpty(),
                thumbnailSize = thumbnailSize.orEmpty(),
                koboPort = koboPort?.toString().orEmpty(),
                koboProxy = koboProxy ?: false,
            )

        private fun showFeedback(feedback: ServerSettingsFeedback) = updateContent { it.copy(feedback = feedback) }

        private fun updateForm(transform: (ServerSettingsForm) -> ServerSettingsForm) {
            updateContent { content -> content.copy(form = transform(content.form)) }
        }

        private fun updateContent(transform: (ServerSettingsUiState.Content) -> ServerSettingsUiState.Content) {
            val current = _state.value as? ServerSettingsUiState.Content ?: return
            _state.value = transform(current)
        }
    }
