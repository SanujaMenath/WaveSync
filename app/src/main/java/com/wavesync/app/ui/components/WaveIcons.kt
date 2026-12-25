package com.wavesync.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Small self-contained icon set for the console. Drawn as vector paths so the
 * app does not depend on an extended icon pack. Icons are tinted by [Icon].
 */
object WaveIcons {
    private val iconColor = SolidColor(Color.Black)

    private fun icon(name: String, build: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(build).build()

    private fun ImageVector.Builder.strokePath(
        strokeWidth: Float = 2f,
        block: PathBuilder.() -> Unit
    ) {
        path(
            stroke = iconColor,
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block
        )
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx, cy - r)
        curveTo(cx + r * 0.5523f, cy - r, cx + r, cy - r * 0.5523f, cx + r, cy)
        curveTo(cx + r, cy + r * 0.5523f, cx + r * 0.5523f, cy + r, cx, cy + r)
        curveTo(cx - r * 0.5523f, cy + r, cx - r, cy + r * 0.5523f, cx - r, cy)
        curveTo(cx - r, cy - r * 0.5523f, cx - r * 0.5523f, cy - r, cx, cy - r)
        close()
    }

    val Play: ImageVector by lazy {
        icon("Play") {
            path(fill = iconColor) {
                moveTo(8f, 5f)
                lineTo(19.5f, 12f)
                lineTo(8f, 19f)
                close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        icon("Pause") {
            path(fill = iconColor) {
                moveTo(7f, 5f)
                lineTo(10.5f, 5f)
                lineTo(10.5f, 19f)
                lineTo(7f, 19f)
                close()
                moveTo(13.5f, 5f)
                lineTo(17f, 5f)
                lineTo(17f, 19f)
                lineTo(13.5f, 19f)
                close()
            }
        }
    }

    val Stop: ImageVector by lazy {
        icon("Stop") {
            path(fill = iconColor) {
                moveTo(6f, 6f)
                lineTo(18f, 6f)
                lineTo(18f, 18f)
                lineTo(6f, 18f)
                close()
            }
        }
    }

    val SkipBack: ImageVector by lazy {
        icon("SkipBack") {
            path(fill = iconColor) {
                moveTo(5f, 5f)
                lineTo(7.5f, 5f)
                lineTo(7.5f, 19f)
                lineTo(5f, 19f)
                close()
                moveTo(19f, 5f)
                lineTo(19f, 19f)
                lineTo(9f, 12f)
                close()
            }
        }
    }

    val SkipForward: ImageVector by lazy {
        icon("SkipForward") {
            path(fill = iconColor) {
                moveTo(16.5f, 5f)
                lineTo(19f, 5f)
                lineTo(19f, 19f)
                lineTo(16.5f, 19f)
                close()
                moveTo(5f, 5f)
                lineTo(15f, 12f)
                lineTo(5f, 19f)
                close()
            }
        }
    }

    val Library: ImageVector by lazy {
        icon("Library") {
            strokePath(2f) {
                moveTo(9f, 17f)
                lineTo(9f, 5f)
                lineTo(18f, 3f)
                lineTo(18f, 15f)
            }
            path(fill = iconColor) {
                circle(6.5f, 17.5f, 2.6f)
                circle(15.5f, 15.5f, 2.6f)
            }
        }
    }

    val MusicNote: ImageVector by lazy {
        icon("MusicNote") {
            strokePath(2f) {
                moveTo(12f, 17f)
                lineTo(12f, 5f)
                lineTo(19f, 3.5f)
                lineTo(19f, 15f)
            }
            path(fill = iconColor) {
                circle(9.5f, 17.5f, 2.6f)
                circle(16.5f, 15.5f, 2.6f)
            }
        }
    }

    val More: ImageVector by lazy {
        icon("More") {
            path(fill = iconColor) {
                circle(5f, 12f, 1.9f)
                circle(12f, 12f, 1.9f)
                circle(19f, 12f, 1.9f)
            }
        }
    }

    val Sliders: ImageVector by lazy {
        icon("Sliders") {
            strokePath(2f) {
                moveTo(6f, 4f)
                lineTo(6f, 20f)
                moveTo(12f, 4f)
                lineTo(12f, 20f)
                moveTo(18f, 4f)
                lineTo(18f, 20f)
            }
            path(fill = iconColor) {
                circle(6f, 15f, 2.4f)
                circle(12f, 8f, 2.4f)
                circle(18f, 13f, 2.4f)
            }
        }
    }

    val Close: ImageVector by lazy {
        icon("Close") {
            strokePath(2f) {
                moveTo(6f, 6f)
                lineTo(18f, 18f)
                moveTo(18f, 6f)
                lineTo(6f, 18f)
            }
        }
    }

    val Search: ImageVector by lazy {
        icon("Search") {
            path(
                stroke = iconColor,
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 11f)
                arcTo(5f, 5f, 0f, false, true, 16f, 11f)
                arcTo(5f, 5f, 0f, false, true, 6f, 11f)
                close()
                moveTo(15f, 15f)
                lineTo(20f, 20f)
            }
        }
    }

    val Plus: ImageVector by lazy {
        icon("Plus") {
            strokePath(2f) {
                moveTo(12f, 5f)
                lineTo(12f, 19f)
                moveTo(5f, 12f)
                lineTo(19f, 12f)
            }
        }
    }

    val ArrowBack: ImageVector by lazy {
        icon("ArrowBack") {
            strokePath(2f) {
                moveTo(19f, 12f)
                lineTo(5f, 12f)
                moveTo(11f, 6f)
                lineTo(5f, 12f)
                lineTo(11f, 18f)
            }
        }
    }

    val Record: ImageVector by lazy {
        icon("Record") {
            path(fill = iconColor) {
                circle(12f, 12f, 6f)
            }
        }
    }

    val Playlist: ImageVector by lazy {
        icon("Playlist") {
            strokePath(2f) {
                moveTo(4f, 7f)
                lineTo(15f, 7f)
                moveTo(4f, 12f)
                lineTo(15f, 12f)
                moveTo(4f, 17f)
                lineTo(11f, 17f)
                moveTo(18f, 13f)
                lineTo(18f, 20f)
                moveTo(14.5f, 16.5f)
                lineTo(21.5f, 16.5f)
            }
        }
    }
}
