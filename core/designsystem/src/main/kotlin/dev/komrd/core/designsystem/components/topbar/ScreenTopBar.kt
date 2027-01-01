package dev.komrd.core.designsystem.components.topbar

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.komrd.core.designsystem.KomrdIcons
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.LocalContentColor
import dev.komrd.core.designsystem.R
import dev.komrd.core.designsystem.components.Icon
import dev.komrd.core.designsystem.components.IconButton
import dev.komrd.core.designsystem.components.IconButtonVariant
import dev.komrd.core.designsystem.components.Text

/** 画面共通の上部バー。[onBack]を渡すと戻るボタンを表示し、見出しを一段小さくする。 */
@Composable
fun ScreenTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    containerColor: Color = KomrdTheme.colors.background,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopBar(
        modifier = modifier,
        colors = TopBarDefaults.topBarColors(containerColor = containerColor, scrolledContainerColor = containerColor),
    ) {
        CompositionLocalProvider(LocalContentColor provides KomrdTheme.colors.onBackground) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = if (onBack != null) 4.dp else 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack, variant = IconButtonVariant.Ghost) {
                        Icon(KomrdIcons.Back, contentDescription = stringResource(R.string.designsystem_back))
                    }
                }
                Text(
                    text = title,
                    style = if (onBack != null) KomrdTheme.typography.h2 else KomrdTheme.typography.h1,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = if (onBack != null) 8.dp else 0.dp),
                )
                actions()
            }
        }
    }
}
