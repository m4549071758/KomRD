package dev.komrd.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** アプリ共通の線画アイコン。24x24、線幅2。 */
object KomrdIcons {
    val Home by lazy { strokeIcon("Home", "M4 11l8-7 8 7v9h-5v-6H9v6H4z") }
    val Library by lazy { strokeIcon("Library", "M5 4v16M10 4v16M14 5l5 15") }
    val Search by lazy { strokeIcon("Search", "M17 11a6 6 0 1 1-12 0a6 6 0 1 1 12 0M16 16l4 4") }
    val Settings by lazy {
        strokeIcon(
            "Settings",
            "M15 12a3 3 0 1 1-6 0a3 3 0 1 1 6 0M12 3v3M12 18v3M3 12h3M18 12h3" +
                "M5.6 5.6l2.2 2.2M16.2 16.2l2.2 2.2M5.6 18.4l2.2-2.2M16.2 7.8l2.2-2.2",
        )
    }
    val Menu by lazy { strokeIcon("Menu", "M4 7h16M4 12h16M4 17h16") }
    val Back by lazy { strokeIcon("Back", "M19 12H5M11 6l-6 6 6 6", autoMirror = true) }
    val Forward by lazy { strokeIcon("Forward", "M5 12h14M13 6l6 6-6 6", autoMirror = true) }
    val Add by lazy { strokeIcon("Add", "M12 5v14M5 12h14") }
    val More by lazy { strokeIcon("More", "M12 5v.01M12 12v.01M12 19v.01") }
    val Expand by lazy { strokeIcon("Expand", "M6 9l6 6 6-6") }
    val Check by lazy { strokeIcon("Check", "M5 12l5 5 9-10") }
    val Sort by lazy { strokeIcon("Sort", "M7 5v14M4 16l3 3 3-3M13 7h7M13 12h5M13 17h3") }
    val Filter by lazy { strokeIcon("Filter", "M4 6h16M7 12h10M10 18h4") }
    val Bookmark by lazy { strokeIcon("Bookmark", BOOKMARK_PATH) }
    val BookmarkFilled by lazy { strokeIcon("BookmarkFilled", BOOKMARK_PATH, filled = true) }
    val BookmarkList by lazy { strokeIcon("BookmarkList", "M9 6h11M9 12h11M9 18h11M4 6h1M4 12h1M4 18h1") }
    val Spread by lazy {
        strokeIcon("Spread", "M12 6v14M12 6c-2-2-5-2-8-1v14c3-1 6-1 8 1 2-2 5-2 8-1V5c-3-1-6-1-8 1z")
    }
    val Direction by lazy { strokeIcon("Direction", "M4 8h15M15 4l4 4-4 4M20 16H5M9 12l-4 4 4 4") }

    private const val BOOKMARK_PATH = "M7 4h10v16l-5-4-5 4z"

    private fun strokeIcon(
        name: String,
        pathData: String,
        autoMirror: Boolean = false,
        filled: Boolean = false,
    ): ImageVector =
        ImageVector
            .Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = autoMirror)
            .addPath(
                pathData = addPathNodes(pathData),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ).build()
}
