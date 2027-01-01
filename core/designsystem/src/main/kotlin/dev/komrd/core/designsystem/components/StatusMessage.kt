package dev.komrd.core.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.R
import dev.komrd.core.designsystem.components.progressindicators.CircularProgressIndicator

/** 空・エラーなど、一覧の代わりに中央へ出すメッセージ。 */
@Composable
fun StatusMessage(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = message,
            style = KomrdTheme.typography.body1,
            color = KomrdTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null) Button(text = actionLabel, onClick = onAction)
    }
}

@Composable
fun LoadErrorMessage(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StatusMessage(
        message = message,
        actionLabel = stringResource(R.string.designsystem_retry),
        onAction = onRetry,
        modifier = modifier,
    )
}

@Composable
fun LoadingIndicator(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}
