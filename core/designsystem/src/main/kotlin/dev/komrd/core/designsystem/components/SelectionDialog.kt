package dev.komrd.core.designsystem.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** 選択肢から1つを選ぶダイアログ。選ぶと[onSelect]の後に閉じる。 */
@Composable
fun <T> SelectionDialog(
    title: String,
    options: List<T>,
    current: T,
    labelOf: @Composable (T) -> String,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { option ->
                    ListItem(
                        headlineContent = { Text(labelOf(option)) },
                        leadingContent = { RadioButton(selected = option == current, onClick = null) },
                        modifier =
                            Modifier.selectable(selected = option == current, role = Role.RadioButton) {
                                onSelect(option)
                                onDismiss()
                            },
                        contentPadding = ListItemPadding(horizontal = 0.dp, vertical = 4.dp),
                    )
                }
            }
        },
        confirmButton = {},
    )
}
