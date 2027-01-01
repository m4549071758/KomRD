package dev.komrd.feature.readerepub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.komrd.core.designsystem.KomrdTheme
import dev.komrd.core.designsystem.components.Icon
import dev.komrd.core.designsystem.components.IconButton
import dev.komrd.core.designsystem.components.Scaffold
import dev.komrd.core.designsystem.components.Text
import dev.komrd.core.designsystem.components.topbar.TopBar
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
        topBar = { EpubReaderTopBar(title = title, onBack = onBack) },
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

@Composable
private fun EpubReaderTopBar(
    title: String,
    onBack: () -> Unit,
) {
    TopBar {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.reader_epub_nav_back),
                )
            }
            Text(
                text = title,
                style = KomrdTheme.typography.body2,
                modifier = Modifier.padding(start = 8.dp),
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
        EpubReaderUiState.Loading ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.reader_epub_loading), style = KomrdTheme.typography.body2)
            }

        is EpubReaderUiState.Error ->
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(state.message, style = KomrdTheme.typography.body2)
                androidx.compose.foundation.layout
                    .Spacer(Modifier.padding(16.dp))
                dev.komrd.core.designsystem.components.Button(
                    text = stringResource(R.string.reader_epub_retry),
                    variant = dev.komrd.core.designsystem.components.ButtonVariant.Ghost,
                    onClick = onRetry,
                )
            }

        is EpubReaderUiState.Ready -> {
            val ready = state
            if (server != null) {
                EpubChapterWebView(
                    server = server,
                    state = ready,
                    host = webViewHost,
                    modifier = Modifier.fillMaxSize(),
                )
                EpubChapterNavOverlay(
                    manifest = ready.manifest,
                    chapterIndex = ready.currentChapterIndex,
                    onPrev = onPrevChapter,
                    onNext = onNextChapter,
                    onSelect = onSelectChapter,
                    prefetchState = ready.prefetchState,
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

@Composable
private fun EpubChapterNavOverlay(
    manifest: EpubManifest,
    chapterIndex: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSelect: (Int) -> Unit,
    prefetchState: PrefetchState,
) {
    val chapterCount = manifest.readingOrder.size.coerceAtLeast(1)
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onPrev, enabled = chapterIndex > 0) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.reader_epub_chapter_previous),
                )
            }
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                dev.komrd.core.designsystem.components.Slider(
                    value = chapterIndex.toFloat(),
                    onValueChange = { onSelect(it.toInt()) },
                    valueRange = 0f..(chapterCount - 1).toFloat(),
                )
                Text(
                    text = "${chapterIndex + 1} / $chapterCount",
                    style = KomrdTheme.typography.label3,
                )
                if (prefetchState is PrefetchState.Running) {
                    Text(
                        text =
                            stringResource(
                                R.string.reader_epub_prefetch_progress,
                                prefetchState.total - prefetchState.remaining,
                                prefetchState.total,
                            ),
                        style = KomrdTheme.typography.label3,
                    )
                }
            }
            IconButton(onClick = onNext, enabled = chapterIndex < chapterCount - 1) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = stringResource(R.string.reader_epub_chapter_next),
                )
            }
        }
    }
}
