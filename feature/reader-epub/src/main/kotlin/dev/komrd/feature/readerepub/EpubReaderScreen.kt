package dev.komrd.feature.readerepub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.komrd.core.designsystem.KomrdIcons
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.Icon
import dev.komrd.core.designsystem.components.IconButton
import dev.komrd.core.designsystem.components.IconButtonVariant
import dev.komrd.core.designsystem.components.LoadErrorMessage
import dev.komrd.core.designsystem.components.LoadingIndicator
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.Slider
import dev.komrd.core.designsystem.components.Text
import dev.komrd.core.designsystem.components.topbar.ScreenTopBar
import dev.komrd.core.model.EpubHref
import dev.komrd.core.model.EpubManifest
import dev.komrd.core.model.Server
import dev.komrd.core.prefetch.PrefetchState

@Suppress("LongParameterList") // Compose画面のstate+コールバック集約。既存パターンに倣う。
@Composable
fun EpubReaderScreen(
    state: EpubReaderUiState,
    server: Server?,
    webViewHost: EpubWebViewHost,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSelectChapter: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val title =
        (state as? EpubReaderUiState.Ready)
            ?.let { chapterTitle(it.manifest, it.currentChapterIndex) }
            ?: "EPUB"
    Scaffold(
        modifier = modifier,
        topBar = { ScreenTopBar(title = title, onBack = onBack) },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            EpubReaderContent(
                state = state,
                server = server,
                webViewHost = webViewHost,
                onRetry = onRetry,
                onPrevChapter = onPrevChapter,
                onNextChapter = onNextChapter,
                onSelectChapter = onSelectChapter,
            )
        }
    }
}

@Suppress("LongParameterList") // state分岐でコールバック集約。既存パターンに倣う。
@Composable
private fun EpubReaderContent(
    state: EpubReaderUiState,
    server: Server?,
    webViewHost: EpubWebViewHost,
    onRetry: () -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSelectChapter: (Int) -> Unit,
) {
    when (state) {
        EpubReaderUiState.Loading -> LoadingIndicator()
        is EpubReaderUiState.Error -> LoadErrorMessage(stringResource(state.message), onRetry)
        is EpubReaderUiState.Ready ->
            if (server != null) {
                Column(modifier = Modifier.fillMaxSize()) {
                    EpubChapterWebView(
                        server = server,
                        state = state,
                        host = webViewHost,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    EpubChapterBar(
                        chapterCount =
                            state.manifest.readingOrder.size
                                .coerceAtLeast(1),
                        chapterIndex = state.currentChapterIndex,
                        onPrev = onPrevChapter,
                        onNext = onNextChapter,
                        onSelect = onSelectChapter,
                        prefetchState = state.prefetchState,
                    )
                }
            }
    }
}

@Composable
private fun EpubChapterWebView(
    server: Server,
    state: EpubReaderUiState.Ready,
    host: EpubWebViewHost,
    modifier: Modifier = Modifier,
) {
    val chapter = state.manifest.readingOrder.getOrNull(state.currentChapterIndex) ?: return
    val progression = state.locator?.progression ?: 0f
    AndroidView(
        modifier = modifier,
        factory = { context ->
            EpubWebView(context, server, state.book.id, state.manifest, host).apply {
                openChapter(chapter.href, progression)
            }
        },
        update = { webView -> webView.openChapter(chapter.href, progression) },
        onRelease = { webView -> webView.destroy() },
    )
}

/** 章タイトル(manifest.readingOrderのtitle優先、無ければtoc、無ければhref)。 */
private fun chapterTitle(
    manifest: EpubManifest,
    chapterIndex: Int,
): String {
    val chapter = manifest.readingOrder.getOrNull(chapterIndex) ?: return "EPUB"
    val tocEntry = manifest.toc.firstOrNull { EpubHref.withoutFragment(it.href) == chapter.href }
    return chapter.title ?: tocEntry?.title ?: chapter.href
}

/** 章の移動。高さが変わると本文の位置がずれるため、先読みの表示は章番号と同じ行に出す。 */
@Composable
private fun EpubChapterBar(
    chapterCount: Int,
    chapterIndex: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSelect: (Int) -> Unit,
    prefetchState: PrefetchState,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPrev, variant = IconButtonVariant.Ghost, enabled = chapterIndex > 0) {
            Icon(KomrdIcons.Back, contentDescription = stringResource(R.string.reader_epub_chapter_previous))
        }
        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Slider(
                value = chapterIndex.toFloat(),
                onValueChange = { onSelect(it.toInt()) },
                valueRange = 0f..(chapterCount - 1).toFloat(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text = "${chapterIndex + 1} / $chapterCount", style = KomrdTheme.typography.label3)
                if (prefetchState is PrefetchState.Running) {
                    Text(
                        text =
                            stringResource(
                                R.string.reader_epub_prefetch_progress,
                                prefetchState.total - prefetchState.remaining,
                                prefetchState.total,
                            ),
                        style = KomrdTheme.typography.label3,
                        color = KomrdTheme.colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
        IconButton(onClick = onNext, variant = IconButtonVariant.Ghost, enabled = chapterIndex < chapterCount - 1) {
            Icon(KomrdIcons.Forward, contentDescription = stringResource(R.string.reader_epub_chapter_next))
        }
    }
}
