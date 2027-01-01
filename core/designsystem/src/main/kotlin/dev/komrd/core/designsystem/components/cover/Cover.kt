package dev.komrd.core.designsystem.components.cover

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.Image
import coil3.ImageLoader
import coil3.compose.AsyncImage
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.Text

/** Komga表紙の概ねの縦長比（width:height ≈ 0.7）。 */
private const val COVER_ASPECT = 0.7f

val CoverShape = RoundedCornerShape(12.dp)

/**
 * 表紙。画像が無い間と取得に失敗したときは題名を表示する。
 *
 * @param onClick 隣に題名を表示し、まとめて押せるようにする場合はnull。表紙は読み上げの対象から外れる。
 * @param progress 読書進捗(0..1)。nullなら表示しない。
 * @param badge 右上の小さな数字。nullなら表示しない。
 */
@Composable
fun Cover(
    model: Any?,
    title: String,
    imageLoader: ImageLoader,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    badge: String? = null,
    onImageLoaded: ((Image) -> Unit)? = null,
) {
    val colors = KomrdTheme.colors
    Box(
        modifier =
            modifier
                .aspectRatio(COVER_ASPECT)
                .clip(CoverShape)
                .background(colors.outline)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Text(
            text = title,
            style = KomrdTheme.typography.label2,
            color = colors.text,
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            // 読み上げは画像のcontentDescriptionに任せる。
            modifier = Modifier.align(Alignment.Center).padding(8.dp).clearAndSetSemantics {},
        )
        AsyncImage(
            model = model,
            contentDescription = title.takeIf { onClick != null },
            imageLoader = imageLoader,
            contentScale = ContentScale.Crop,
            onSuccess = onImageLoaded?.let { callback -> { state -> callback(state.result.image) } },
            modifier = Modifier.fillMaxSize(),
        )
        // 背景と近い色の表紙でも輪郭が分かるようにする。
        Box(Modifier.fillMaxSize().border(1.dp, colors.onBackground.copy(alpha = 0.14f), CoverShape))
        if (badge != null) {
            Text(
                text = badge,
                style = KomrdTheme.typography.label2,
                color = Color.Black,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .background(Color.White, CircleShape)
                        .border(1.dp, Color.Black.copy(alpha = 0.14f), CircleShape)
                        .padding(horizontal = 7.dp, vertical = 1.dp),
            )
        }
        if (progress != null) {
            ProgressBar(
                progress = progress,
                color = Color.White,
                trackColor = Color.Black.copy(alpha = 0.55f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
            )
        }
    }
}

@Composable
fun ProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = KomrdTheme.colors.primary,
    trackColor: Color = KomrdTheme.colors.onBackground.copy(alpha = 0.16f),
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(trackColor),
    ) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(color, CircleShape))
    }
}
