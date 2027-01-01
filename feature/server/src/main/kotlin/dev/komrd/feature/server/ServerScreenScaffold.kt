package dev.komrd.feature.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.komrd.core.designsystem.KomrdIcons
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.Button
import dev.komrd.core.designsystem.components.ButtonVariant
import dev.komrd.core.designsystem.components.DropdownMenu
import dev.komrd.core.designsystem.components.DropdownMenuItem
import dev.komrd.core.designsystem.components.ExtendedFloatingActionButton
import dev.komrd.core.designsystem.components.Icon
import dev.komrd.core.designsystem.components.IconButton
import dev.komrd.core.designsystem.components.IconButtonVariant
import dev.komrd.core.designsystem.components.LoadingIndicator
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.Text
import dev.komrd.core.designsystem.components.card.Card
import dev.komrd.core.designsystem.components.topbar.ScreenTopBar
import dev.komrd.core.model.Server

@Suppress("LongParameterList", "LongMethod")
@Composable
fun ServerScreenScaffold(
    state: ServerUiState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (Server) -> Unit,
    onDelete: (String) -> Unit,
    onSelectActive: (String) -> Unit,
    onVerifyConnection: (Server) -> Unit,
    isCertificatePinned: (String) -> Boolean,
    onUnpinCertificate: (String) -> Unit,
    onOpenSettings: (Server) -> Unit,
    onDismissConnectionTest: () -> Unit,
    onConfirmPin: () -> Unit,
    onCancelPin: () -> Unit,
    onFormNameChange: (String) -> Unit,
    onFormUrlChange: (String) -> Unit,
    onFormAuthChange: (AuthMethodSelection) -> Unit,
    onFormApiKeyChange: (String) -> Unit,
    onFormUsernameChange: (String) -> Unit,
    onFormPasswordChange: (String) -> Unit,
    onSaveForm: () -> Unit,
    onCancelForm: () -> Unit,
) {
    Scaffold(
        topBar = { ScreenTopBar(title = stringResource(R.string.server_screen_title), onBack = onBack) },
        floatingActionButton = {
            if (state.form == null) {
                ExtendedFloatingActionButton(
                    onClick = onAdd,
                    icon = { Icon(KomrdIcons.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.server_add_fab)) },
                )
            }
        },
    ) { padding ->
        val form = state.form
        if (form != null) {
            ServerFormScreen(
                form = form,
                onNameChange = onFormNameChange,
                onUrlChange = onFormUrlChange,
                onAuthChange = onFormAuthChange,
                onApiKeyChange = onFormApiKeyChange,
                onUsernameChange = onFormUsernameChange,
                onPasswordChange = onFormPasswordChange,
                onSave = onSaveForm,
                onCancel = onCancelForm,
                modifier = Modifier.fillMaxSize().padding(padding).imePadding(),
            )
        } else if (state.loading) {
            LoadingIndicator(Modifier.padding(padding))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                // 末尾の項目が追加ボタンに隠れないようにする。
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.servers, key = { it.server.id }) { row ->
                    ServerRowItem(
                        row = row,
                        onVerify = { onVerifyConnection(row.server) },
                        onEdit = { onEdit(row.server) },
                        onDelete = { onDelete(row.server.id) },
                        onSetActive = { onSelectActive(row.server.id) },
                        isCertificatePinned = { isCertificatePinned(row.server.id) },
                        onUnpinCertificate = { onUnpinCertificate(row.server.id) },
                        onOpenSettings = { onOpenSettings(row.server) },
                    )
                }
            }
        }
    }

    state.connectionTest?.let { test ->
        ConnectionTestResultView(
            state = test,
            onDismiss = onDismissConnectionTest,
        )
    }

    state.trustDialog?.let { dialog ->
        TrustConfirmationDialog(
            state = dialog,
            onConfirm = onConfirmPin,
            onCancel = onCancelPin,
        )
    }
}

@Suppress("LongParameterList") // 行ごとの操作のコールバック集約。
@Composable
private fun ServerRowItem(
    row: ServerRow,
    isCertificatePinned: () -> Boolean,
    onUnpinCertificate: () -> Unit,
    onVerify: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSetActive: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.server.name + if (row.isActive) stringResource(R.string.server_active_suffix) else "",
                    style = KomrdTheme.typography.h3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ServerRowMenu(isCertificatePinned, onUnpinCertificate, onEdit, onOpenSettings, onDelete)
            }
            Text(
                text = "${row.server.baseUrl}\n${row.authLabel}",
                style = KomrdTheme.typography.body3,
                color = KomrdTheme.colors.textSecondary,
            )
            Row(modifier = Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!row.isActive) {
                    Button(
                        text = stringResource(R.string.server_activate_button),
                        variant = ButtonVariant.Primary,
                        onClick = onSetActive,
                    )
                }
                Button(
                    text = stringResource(R.string.server_connection_test_button),
                    variant = ButtonVariant.PrimaryOutlined,
                    onClick = onVerify,
                )
            }
        }
    }
}

@Composable
private fun ServerRowMenu(
    isCertificatePinned: () -> Boolean,
    onUnpinCertificate: () -> Unit,
    onEdit: () -> Unit,
    onOpenSettings: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, variant = IconButtonVariant.Ghost) {
            Icon(KomrdIcons.More, contentDescription = stringResource(R.string.server_menu_button))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val items =
                listOfNotNull(
                    R.string.server_edit_menu_item to onEdit,
                    R.string.server_settings_menu_item to onOpenSettings,
                    (R.string.server_unpin_menu_item to onUnpinCertificate).takeIf { isCertificatePinned() },
                    R.string.server_delete_menu_item to onDelete,
                )
            items.forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        expanded = false
                        action()
                    },
                )
            }
        }
    }
}
