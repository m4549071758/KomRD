package dev.komrd.core.cache

/** EPUB内の補助リソースの種別をMIMEから決める。不明なものは画像として扱う。 */
fun epubResourceKindOf(mediaType: String?): String {
    val type = mediaType?.lowercase().orEmpty()
    return when {
        "css" in type -> PrefetchStore.RESOURCE_KIND_CSS
        FONT_MARKERS.any { it in type } -> PrefetchStore.RESOURCE_KIND_FONT
        type.startsWith("text/html") || "xhtml" in type -> PrefetchStore.RESOURCE_KIND_HTML
        else -> PrefetchStore.RESOURCE_KIND_IMAGE
    }
}

private val FONT_MARKERS = listOf("font", "woff", "ttf", "otf")
