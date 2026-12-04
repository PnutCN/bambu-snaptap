package com.bambusnaptap.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Lightweight custom ImageVector icons so the app NEVER needs `material-icons-extended`
 * (~14 MB bloat), keeping the release APK lean and crisp.
 */
object SnapTapIcons {

    private fun icon(
        name: String,
        block: ImageVector.Builder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build()

    val CameraSnap: ImageVector by lazy {
        icon("CameraSnap") {
            // Viewfinder corners + center ring
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4f, 8f); verticalLineTo(5f); horizontalLineTo(7f)
                moveTo(17f, 5f); horizontalLineTo(20f); verticalLineTo(8f)
                moveTo(20f, 16f); verticalLineTo(19f); horizontalLineTo(17f)
                moveTo(7f, 19f); horizontalLineTo(4f); verticalLineTo(16f)
            }
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
            ) {
                moveTo(12f, 8.5f)
                arcToRelative(3.5f, 3.5f, 0f, true, false, 0f, 7f)
                arcToRelative(3.5f, 3.5f, 0f, true, false, 0f, -7f)
                close()
            }
        }
    }

    val PaletteCatalog: ImageVector by lazy {
        icon("PaletteCatalog") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // 2x2 swatch grid
                moveTo(4f, 4f); horizontalLineTo(10.5f); verticalLineTo(10.5f); horizontalLineTo(4f); close()
                moveTo(13.5f, 4f); horizontalLineTo(20f); verticalLineTo(10.5f); horizontalLineTo(13.5f); close()
                moveTo(4f, 13.5f); horizontalLineTo(10.5f); verticalLineTo(20f); horizontalLineTo(4f); close()
                moveTo(13.5f, 13.5f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(13.5f); close()
            }
        }
    }

    val NfcWave: ImageVector by lazy {
        icon("NfcWave") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5f, 5f); horizontalLineTo(19f); verticalLineTo(19f); horizontalLineTo(5f); close()
                moveTo(9f, 15.5f); verticalLineTo(8.5f); lineTo(15f, 15.5f); verticalLineTo(8.5f)
            }
        }
    }

    val SpoolLedger: ImageVector by lazy {
        icon("SpoolLedger") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
            ) {
                // Concentric filament spool rings
                moveTo(12f, 3.5f)
                arcToRelative(8.5f, 8.5f, 0f, true, false, 0f, 17f)
                arcToRelative(8.5f, 8.5f, 0f, true, false, 0f, -17f)
                close()
                moveTo(12f, 8.5f)
                arcToRelative(3.5f, 3.5f, 0f, true, false, 0f, 7f)
                arcToRelative(3.5f, 3.5f, 0f, true, false, 0f, -7f)
                close()
            }
        }
    }

    val TorchOn: ImageVector by lazy {
        icon("TorchOn") {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
                moveTo(7f, 2f); horizontalLineTo(17f); verticalLineTo(5f)
                lineTo(14.5f, 8.5f); verticalLineTo(22f); horizontalLineTo(9.5f)
                verticalLineTo(8.5f); lineTo(7f, 5f); close()
            }
        }
    }

    val TorchOff: ImageVector by lazy {
        icon("TorchOff") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(7f, 3f); horizontalLineTo(17f); verticalLineTo(5.5f)
                lineTo(14.5f, 9f); verticalLineTo(21f); horizontalLineTo(9.5f)
                verticalLineTo(9f); lineTo(7f, 5.5f); close()
                moveTo(3f, 3f); lineTo(21f, 21f)
            }
        }
    }

    val ShieldCheck: ImageVector by lazy {
        icon("ShieldCheck") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3f); lineTo(19f, 6f); verticalLineTo(12f)
                curveTo(19f, 16.5f, 15.8f, 19.6f, 12f, 21f)
                curveTo(8.2f, 19.6f, 5f, 16.5f, 5f, 12f)
                verticalLineTo(6f); close()
                moveTo(9f, 12f); lineTo(11f, 14f); lineTo(15.5f, 9.5f)
            }
        }
    }

    val WipeEraser: ImageVector by lazy {
        icon("WipeEraser") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(16.2f, 3.8f); lineTo(20.2f, 7.8f); lineTo(10.5f, 17.5f)
                horizontalLineTo(5.5f); lineTo(3.8f, 15.8f); close()
                moveTo(4f, 20f); horizontalLineTo(20f)
            }
        }
    }

    val CopyClone: ImageVector by lazy {
        icon("CopyClone") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(8f, 8f); horizontalLineTo(19f); verticalLineTo(19f); horizontalLineTo(8f); close()
                moveTo(5f, 15f); verticalLineTo(5f); horizontalLineTo(15f)
            }
        }
    }

    val TextOnly: ImageVector by lazy {
        icon("TextOnly") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
            ) {
                moveTo(4f, 6f); horizontalLineTo(20f)
                moveTo(12f, 6f); verticalLineTo(19f)
                moveTo(8f, 19f); horizontalLineTo(16f)
            }
        }
    }

    val DualColorDrop: ImageVector by lazy {
        icon("DualColorDrop") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(9f, 6f)
                arcToRelative(5f, 5f, 0f, true, false, 0f, 10f)
                arcToRelative(5f, 5f, 0f, true, false, 0f, -10f)
                close()
                moveTo(15f, 8f)
                arcToRelative(5f, 5f, 0f, true, false, 0f, 10f)
                arcToRelative(5f, 5f, 0f, true, false, 0f, -10f)
                close()
            }
        }
    }

    val RecycleReclaim: ImageVector by lazy {
        icon("RecycleReclaim") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4f, 12f); arcToRelative(8f, 8f, 0f, false, true, 13.5f, -5.8f)
                moveTo(18f, 3f); verticalLineTo(7f); horizontalLineTo(14f)
                moveTo(20f, 12f); arcToRelative(8f, 8f, 0f, false, true, -13.5f, 5.8f)
                moveTo(6f, 21f); verticalLineTo(17f); horizontalLineTo(10f)
            }
        }
    }
}
