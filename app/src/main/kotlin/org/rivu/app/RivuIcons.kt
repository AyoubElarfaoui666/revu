package org.rivu.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Rounded, original navigation and filter marks that inherit the current icon tint. */
object RivuIcons {
    val Shorts: ImageVector = ImageVector.Builder("Shorts", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(15.8f, 2.8f)
            curveTo(18.5f, 1.7f, 21f, 3.4f, 21f, 6.1f)
            curveTo(21f, 7.7f, 20.1f, 8.9f, 18.7f, 9.6f)
            lineTo(16.7f, 10.6f)
            curveTo(19.1f, 10.8f, 20.8f, 12.4f, 20.8f, 14.8f)
            curveTo(20.8f, 16.5f, 19.8f, 17.9f, 18.2f, 18.7f)
            lineTo(8.2f, 23f)
            curveTo(5.5f, 24.1f, 3f, 22.4f, 3f, 19.7f)
            curveTo(3f, 18.1f, 3.9f, 16.9f, 5.3f, 16.2f)
            lineTo(7.3f, 15.2f)
            curveTo(4.9f, 15f, 3.2f, 13.4f, 3.2f, 11f)
            curveTo(3.2f, 9.3f, 4.2f, 7.9f, 5.8f, 7.1f)
            close()
        }
        path(fill = SolidColor(Color.Black), strokeLineJoin = StrokeJoin.Round) {
            moveTo(10.2f, 9f); lineTo(15.3f, 12f); lineTo(10.2f, 15f); close()
        }
    }.build()
    val Filters: ImageVector = ImageVector.Builder("Filters", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round) {
            moveTo(4f, 6f); lineTo(20f, 6f)
            moveTo(7f, 12f); lineTo(17f, 12f)
            moveTo(10f, 18f); lineTo(14f, 18f)
        }
    }.build()
    val Share: ImageVector = ImageVector.Builder("Share", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(14f, 5f); lineTo(20f, 11f); lineTo(14f, 17f)
            moveTo(20f, 11f); lineTo(11f, 11f)
            curveTo(6.6f, 11f, 4f, 13.8f, 4f, 19f)
        }
    }.build()
    val Microphone: ImageVector = ImageVector.Builder("Microphone", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, 3f)
            curveTo(10.3f, 3f, 9f, 4.3f, 9f, 6f)
            lineTo(9f, 12f)
            curveTo(9f, 13.7f, 10.3f, 15f, 12f, 15f)
            curveTo(13.7f, 15f, 15f, 13.7f, 15f, 12f)
            lineTo(15f, 6f)
            curveTo(15f, 4.3f, 13.7f, 3f, 12f, 3f)
            close()
            moveTo(5.5f, 11.5f)
            curveTo(5.5f, 15.2f, 8.3f, 18f, 12f, 18f)
            curveTo(15.7f, 18f, 18.5f, 15.2f, 18.5f, 11.5f)
            moveTo(12f, 18f); lineTo(12f, 21f)
            moveTo(9f, 21f); lineTo(15f, 21f)
        }
    }.build()
    val Muted: ImageVector = ImageVector.Builder("Muted", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(4f, 9f); lineTo(8f, 9f); lineTo(12f, 5f); lineTo(12f, 19f); lineTo(8f, 15f); lineTo(4f, 15f); close()
            moveTo(16f, 9f); lineTo(21f, 14f)
            moveTo(21f, 9f); lineTo(16f, 14f)
        }
    }.build()
}
