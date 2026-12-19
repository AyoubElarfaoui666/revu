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
    val Headphones: ImageVector = ImageVector.Builder("Headphones", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(4f, 14f); lineTo(4f, 12f); curveTo(4f, 7.6f, 7.6f, 4f, 12f, 4f)
            curveTo(16.4f, 4f, 20f, 7.6f, 20f, 12f); lineTo(20f, 18f)
            curveTo(20f, 19.1f, 19.1f, 20f, 18f, 20f); lineTo(16f, 20f); lineTo(16f, 13f); lineTo(20f, 13f)
            moveTo(4f, 13f); lineTo(8f, 13f); lineTo(8f, 20f); lineTo(6f, 20f)
            curveTo(4.9f, 20f, 4f, 19.1f, 4f, 18f); close()
        }
    }.build()
    val Lock: ImageVector = ImageVector.Builder("Lock", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(7f, 10f); lineTo(7f, 7f); curveTo(7f, 4.2f, 9.2f, 2f, 12f, 2f)
            curveTo(14.8f, 2f, 17f, 4.2f, 17f, 7f); lineTo(17f, 10f)
            moveTo(5f, 10f); lineTo(19f, 10f); lineTo(19f, 21f); lineTo(5f, 21f); close()
            moveTo(12f, 14f); lineTo(12f, 17f)
        }
    }.build()
    val Previous: ImageVector = ImageVector.Builder("Previous", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(5f, 5f); lineTo(7f, 5f); lineTo(7f, 19f); lineTo(5f, 19f); close()
            moveTo(8f, 12f); lineTo(19f, 5f); lineTo(19f, 19f); close()
        }
    }.build()
    val Next: ImageVector = ImageVector.Builder("Next", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(17f, 5f); lineTo(19f, 5f); lineTo(19f, 19f); lineTo(17f, 19f); close()
            moveTo(16f, 12f); lineTo(5f, 5f); lineTo(5f, 19f); close()
        }
    }.build()
    val Heart: ImageVector = ImageVector.Builder("Heart", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, 20.5f); lineTo(4.3f, 13.2f)
            curveTo(1.1f, 10.2f, 2.9f, 4.7f, 7.3f, 4.7f)
            curveTo(9.4f, 4.7f, 11f, 5.9f, 12f, 7.3f)
            curveTo(13f, 5.9f, 14.6f, 4.7f, 16.7f, 4.7f)
            curveTo(21.1f, 4.7f, 22.9f, 10.2f, 19.7f, 13.2f); close()
        }
    }.build()
    val Bookmark: ImageVector = ImageVector.Builder("Bookmark", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(6f, 4f); curveTo(6f, 3.4f, 6.4f, 3f, 7f, 3f); lineTo(17f, 3f)
            curveTo(17.6f, 3f, 18f, 3.4f, 18f, 4f); lineTo(18f, 21f); lineTo(12f, 17f); lineTo(6f, 21f); close()
        }
    }.build()
    val Comment: ImageVector = ImageVector.Builder("Comment", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(5f, 4f); lineTo(19f, 4f); curveTo(20.7f, 4f, 22f, 5.3f, 22f, 7f)
            lineTo(22f, 15f); curveTo(22f, 16.7f, 20.7f, 18f, 19f, 18f); lineTo(11f, 18f)
            lineTo(6f, 21f); lineTo(6f, 18f); lineTo(5f, 18f); curveTo(3.3f, 18f, 2f, 16.7f, 2f, 15f)
            lineTo(2f, 7f); curveTo(2f, 5.3f, 3.3f, 4f, 5f, 4f); close()
            moveTo(7f, 9f); lineTo(17f, 9f); moveTo(7f, 13f); lineTo(14f, 13f)
        }
    }.build()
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
    val CaptionsOn: ImageVector = ImageVector.Builder("CaptionsOn", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(19f, 4f); lineTo(5f, 4f); curveTo(3.89f, 4f, 3f, 4.9f, 3f, 6f); lineTo(3f, 18f)
            curveTo(3f, 19.1f, 3.89f, 20f, 5f, 20f); lineTo(19f, 20f); curveTo(20.1f, 20f, 21f, 19.1f, 21f, 18f)
            lineTo(21f, 6f); curveTo(21f, 4.9f, 20.1f, 4f, 19f, 4f); close()
            moveTo(11f, 11f); lineTo(9.5f, 11f); lineTo(9.5f, 10.5f); lineTo(7.5f, 10.5f); lineTo(7.5f, 13.5f)
            lineTo(9.5f, 13.5f); lineTo(9.5f, 13f); lineTo(11f, 13f); lineTo(11f, 14f)
            curveTo(11f, 14.55f, 10.55f, 15f, 10f, 15f); lineTo(7f, 15f); curveTo(6.45f, 15f, 6f, 14.55f, 6f, 14f)
            lineTo(6f, 10f); curveTo(6f, 9.45f, 6.45f, 9f, 7f, 9f); lineTo(10f, 9f); curveTo(10.55f, 9f, 11f, 9.45f, 11f, 10f); close()
            moveTo(18f, 11f); lineTo(16.5f, 11f); lineTo(16.5f, 10.5f); lineTo(14.5f, 10.5f); lineTo(14.5f, 13.5f)
            lineTo(16.5f, 13.5f); lineTo(16.5f, 13f); lineTo(18f, 13f); lineTo(18f, 14f)
            curveTo(18f, 14.55f, 17.55f, 15f, 17f, 15f); lineTo(14f, 15f); curveTo(13.45f, 15f, 13f, 14.55f, 13f, 14f)
            lineTo(13f, 10f); curveTo(13f, 9.45f, 13.45f, 9f, 14f, 9f); lineTo(17f, 9f); curveTo(17.55f, 9f, 18f, 9.45f, 18f, 10f); close()
        }
    }.build()
    val CaptionsOff: ImageVector = ImageVector.Builder("CaptionsOff", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(5f, 5f); lineTo(19f, 5f); curveTo(20.1f, 5f, 21f, 5.9f, 21f, 7f); lineTo(21f, 17f)
            curveTo(21f, 18.1f, 20.1f, 19f, 19f, 19f); lineTo(5f, 19f); curveTo(3.9f, 19f, 3f, 18.1f, 3f, 17f)
            lineTo(3f, 7f); curveTo(3f, 5.9f, 3.9f, 5f, 5f, 5f); close()
            moveTo(10.5f, 10.2f); curveTo(10.1f, 9.6f, 9.4f, 9.2f, 8.6f, 9.2f); curveTo(7.2f, 9.2f, 6.2f, 10.4f, 6.2f, 12f)
            curveTo(6.2f, 13.6f, 7.2f, 14.8f, 8.6f, 14.8f); curveTo(9.4f, 14.8f, 10.1f, 14.4f, 10.5f, 13.8f)
            moveTo(17.5f, 10.2f); curveTo(17.1f, 9.6f, 16.4f, 9.2f, 15.6f, 9.2f); curveTo(14.2f, 9.2f, 13.2f, 10.4f, 13.2f, 12f)
            curveTo(13.2f, 13.6f, 14.2f, 14.8f, 15.6f, 14.8f); curveTo(16.4f, 14.8f, 17.1f, 14.4f, 17.5f, 13.8f)
        }
    }.build()
}
