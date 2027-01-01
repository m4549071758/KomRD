package dev.komrd.feature.server

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun ServerRoute(
    onBack: () -> Unit = {},
    onOpenSettings: (dev.komrd.core.model.Server) -> Unit = {},
    viewModel: ServerViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // 入力中の「戻る」はフォームだけを閉じる。
    BackHandler(enabled = state.form != null, onBack = viewModel::onCancelForm)
    ServerScreenScaffold(
        state = state,
        onBack = if (state.form != null) viewModel::onCancelForm else onBack,
        onAdd = viewModel::onAdd,
        onEdit = viewModel::onEdit,
        onDelete = viewModel::onDelete,
        onSelectActive = viewModel::onSelectActive,
        onVerifyConnection = viewModel::onVerifyConnection,
        isCertificatePinned = viewModel::isCertificatePinned,
        onUnpinCertificate = viewModel::onUnpinCertificate,
        onOpenSettings = onOpenSettings,
        onDismissConnectionTest = viewModel::onDismissConnectionTest,
        onConfirmPin = viewModel::onConfirmPin,
        onCancelPin = viewModel::onCancelPin,
        onFormNameChange = viewModel::onFormNameChange,
        onFormUrlChange = viewModel::onFormUrlChange,
        onFormAuthChange = viewModel::onFormAuthChange,
        onFormApiKeyChange = viewModel::onFormApiKeyChange,
        onFormUsernameChange = viewModel::onFormUsernameChange,
        onFormPasswordChange = viewModel::onFormPasswordChange,
        onSaveForm = viewModel::onSaveForm,
        onCancelForm = viewModel::onCancelForm,
    )
}
