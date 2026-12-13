package cz.goedel.irsendhex.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

@Suppress("CheckReturnValue")
val SensorsIcon: ImageVector
    get() {
        if (_sensors != null) {
            return _sensors!!
        }
        _sensors =
            ImageVector.Builder(
                name = "sensors",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
                .apply {
                    path(
                        fill = SolidColor(Color.Black),
                        fillAlpha = 1f,
                        stroke = null,
                        strokeAlpha = 1f,
                        strokeLineWidth = 1f,
                        strokeLineCap = StrokeCap.Butt,
                        strokeLineJoin = StrokeJoin.Bevel,
                        strokeLineMiter = 1f,
                        pathFillType = PathFillType.Companion.NonZero,
                    ) {
                        moveTo(4.93f, 19.08f)
                        quadTo(3.58f, 17.7f, 2.79f, 15.89f)
                        reflectiveQuadTo(2f, 12f)
                        quadTo(2f, 9.9f, 2.79f, 8.09f)
                        reflectiveQuadTo(4.93f, 4.93f)
                        lineTo(6.35f, 6.35f)
                        quadTo(5.25f, 7.45f, 4.63f, 8.9f)
                        reflectiveQuadTo(4f, 12f)
                        quadToRelative(0f, 1.67f, 0.63f, 3.13f)
                        reflectiveQuadToRelative(1.73f, 2.52f)
                        lineTo(4.93f, 19.08f)
                        close()
                        moveTo(7.75f, 16.25f)
                        quadTo(6.95f, 15.43f, 6.48f, 14.34f)
                        reflectiveQuadTo(6f, 12f)
                        quadTo(6f, 10.73f, 6.48f, 9.64f)
                        reflectiveQuadTo(7.75f, 7.75f)
                        lineTo(9.18f, 9.17f)
                        quadTo(8.63f, 9.73f, 8.31f, 10.45f)
                        reflectiveQuadTo(8f, 12f)
                        reflectiveQuadToRelative(0.31f, 1.55f)
                        reflectiveQuadToRelative(0.86f, 1.28f)
                        lineTo(7.75f, 16.25f)
                        close()
                        moveToRelative(2.84f, -2.84f)
                        quadTo(10f, 12.83f, 10f, 12f)
                        reflectiveQuadToRelative(0.59f, -1.41f)
                        reflectiveQuadTo(12f, 10f)
                        reflectiveQuadToRelative(1.41f, 0.59f)
                        quadTo(14f, 11.18f, 14f, 12f)
                        reflectiveQuadToRelative(-0.59f, 1.41f)
                        reflectiveQuadTo(12f, 14f)
                        reflectiveQuadTo(10.59f, 13.41f)
                        close()
                        moveToRelative(5.66f, 2.84f)
                        lineTo(14.83f, 14.83f)
                        quadToRelative(0.55f, -0.55f, 0.86f, -1.28f)
                        reflectiveQuadTo(16f, 12f)
                        reflectiveQuadTo(15.69f, 10.45f)
                        reflectiveQuadTo(14.83f, 9.17f)
                        lineTo(16.25f, 7.75f)
                        quadToRelative(0.8f, 0.8f, 1.28f, 1.89f)
                        reflectiveQuadTo(18f, 12f)
                        quadToRelative(0f, 1.25f, -0.47f, 2.34f)
                        quadToRelative(-0.48f, 1.09f, -1.28f, 1.91f)
                        close()
                        moveToRelative(2.82f, 2.82f)
                        lineTo(17.65f, 17.65f)
                        quadToRelative(1.1f, -1.1f, 1.72f, -2.55f)
                        reflectiveQuadTo(20f, 12f)
                        quadTo(20f, 10.33f, 19.38f, 8.88f)
                        reflectiveQuadTo(17.65f, 6.35f)
                        lineTo(19.08f, 4.93f)
                        quadToRelative(1.35f, 1.35f, 2.14f, 3.16f)
                        reflectiveQuadTo(22f, 12f)
                        quadToRelative(0f, 2.07f, -0.79f, 3.89f)
                        reflectiveQuadToRelative(-2.14f, 3.19f)
                        close()
                    }
                }
                .build()
        return _sensors!!
    }

private var _sensors: ImageVector? = null

@Suppress("CheckReturnValue")
val DeveloperBoardIcon: ImageVector
    get() {
        if (_developerBoard != null) {
            return _developerBoard!!
        }
        _developerBoard =
            ImageVector.Builder(
                name = "developer_board",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
                .apply {
                    path(
                        fill = SolidColor(Color.Black),
                        fillAlpha = 1f,
                        stroke = null,
                        strokeAlpha = 1f,
                        strokeLineWidth = 1f,
                        strokeLineCap = StrokeCap.Butt,
                        strokeLineJoin = StrokeJoin.Bevel,
                        strokeLineMiter = 1f,
                        pathFillType = PathFillType.Companion.NonZero,
                    ) {
                        moveTo(4f, 21f)
                        quadTo(3.18f, 21f, 2.59f, 20.41f)
                        reflectiveQuadTo(2f, 19f)
                        verticalLineTo(5f)
                        quadTo(2f, 4.17f, 2.59f, 3.59f)
                        reflectiveQuadTo(4f, 3f)
                        horizontalLineTo(18f)
                        quadToRelative(0.82f, 0f, 1.41f, 0.59f)
                        reflectiveQuadTo(20f, 5f)
                        verticalLineTo(7f)
                        horizontalLineToRelative(2f)
                        verticalLineTo(9f)
                        horizontalLineTo(20f)
                        verticalLineToRelative(2f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(2f)
                        horizontalLineTo(20f)
                        verticalLineToRelative(2f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(2f)
                        horizontalLineTo(20f)
                        verticalLineToRelative(2f)
                        quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                        reflectiveQuadTo(18f, 21f)
                        horizontalLineTo(4f)
                        close()
                        moveTo(4f, 19f)
                        horizontalLineTo(18f)
                        verticalLineTo(5f)
                        horizontalLineTo(4f)
                        verticalLineTo(19f)
                        close()
                        moveTo(6f, 17f)
                        horizontalLineToRelative(5f)
                        verticalLineTo(13f)
                        horizontalLineTo(6f)
                        verticalLineToRelative(4f)
                        close()
                        moveToRelative(6f, -7f)
                        horizontalLineToRelative(4f)
                        verticalLineTo(7f)
                        horizontalLineTo(12f)
                        verticalLineToRelative(3f)
                        close()
                        moveTo(6f, 12f)
                        horizontalLineToRelative(5f)
                        verticalLineTo(7f)
                        horizontalLineTo(6f)
                        verticalLineToRelative(5f)
                        close()
                        moveToRelative(6f, 5f)
                        horizontalLineToRelative(4f)
                        verticalLineTo(11f)
                        horizontalLineTo(12f)
                        verticalLineToRelative(6f)
                        close()
                        moveTo(4f, 5f)
                        verticalLineTo(19f)
                        verticalLineTo(5f)
                        close()
                    }
                }
                .build()
        return _developerBoard!!
    }

private var _developerBoard: ImageVector? = null

@Suppress("CheckReturnValue")
val AddIcon: ImageVector
    get() {
        if (_add != null) {
            return _add!!
        }
        _add =
            ImageVector.Builder(
                name = "add",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
                .apply {
                    path(
                        fill = SolidColor(Color.Black),
                        fillAlpha = 1f,
                        stroke = null,
                        strokeAlpha = 1f,
                        strokeLineWidth = 1f,
                        strokeLineCap = StrokeCap.Butt,
                        strokeLineJoin = StrokeJoin.Bevel,
                        strokeLineMiter = 1f,
                        pathFillType = PathFillType.Companion.NonZero,
                    ) {
                        moveTo(11f, 13f)
                        horizontalLineTo(5f)
                        verticalLineTo(11f)
                        horizontalLineToRelative(6f)
                        verticalLineTo(5f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(6f)
                        horizontalLineToRelative(6f)
                        verticalLineToRelative(2f)
                        horizontalLineTo(13f)
                        verticalLineToRelative(6f)
                        horizontalLineTo(11f)
                        verticalLineTo(13f)
                        close()
                    }
                }
                .build()
        return _add!!
    }

private var _add: ImageVector? = null

@Suppress("CheckReturnValue")
val AddAPhotoIcon: ImageVector
    get() {
        if (_addAPhoto != null) {
            return _addAPhoto!!
        }
        _addAPhoto =
            ImageVector.Builder(
                name = "add_a_photo",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
                .apply {
                    path(
                        fill = SolidColor(Color.Black),
                        fillAlpha = 1f,
                        stroke = null,
                        strokeAlpha = 1f,
                        strokeLineWidth = 1f,
                        strokeLineCap = StrokeCap.Butt,
                        strokeLineJoin = StrokeJoin.Bevel,
                        strokeLineMiter = 1f,
                        pathFillType = PathFillType.Companion.NonZero,
                    ) {
                        moveTo(11f, 13f)
                        close()
                        moveTo(3f, 21f)
                        quadTo(2.18f, 21f, 1.59f, 20.41f)
                        reflectiveQuadTo(1f, 19f)
                        verticalLineTo(7f)
                        quadTo(1f, 6.18f, 1.59f, 5.59f)
                        reflectiveQuadTo(3f, 5f)
                        horizontalLineTo(6.15f)
                        lineTo(8f, 3f)
                        horizontalLineToRelative(6f)
                        verticalLineTo(5f)
                        horizontalLineTo(8.88f)
                        lineTo(7.05f, 7f)
                        horizontalLineTo(3f)
                        verticalLineTo(19f)
                        horizontalLineTo(19f)
                        verticalLineTo(10f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(9f)
                        quadToRelative(0f, 0.82f, -0.59f, 1.41f)
                        reflectiveQuadTo(19f, 21f)
                        horizontalLineTo(3f)
                        close()
                        moveTo(19f, 7f)
                        verticalLineTo(5f)
                        horizontalLineTo(17f)
                        verticalLineTo(3f)
                        horizontalLineToRelative(2f)
                        verticalLineTo(1f)
                        horizontalLineToRelative(2f)
                        verticalLineTo(3f)
                        horizontalLineToRelative(2f)
                        verticalLineTo(5f)
                        horizontalLineTo(21f)
                        verticalLineTo(7f)
                        horizontalLineTo(19f)
                        close()
                        moveTo(11f, 17.5f)
                        quadToRelative(1.88f, 0f, 3.19f, -1.31f)
                        reflectiveQuadTo(15.5f, 13f)
                        reflectiveQuadTo(14.19f, 9.81f)
                        reflectiveQuadTo(11f, 8.5f)
                        reflectiveQuadTo(7.81f, 9.81f)
                        reflectiveQuadTo(6.5f, 13f)
                        reflectiveQuadToRelative(1.31f, 3.19f)
                        reflectiveQuadTo(11f, 17.5f)
                        close()
                        moveToRelative(0f, -2f)
                        quadToRelative(-1.05f, 0f, -1.78f, -0.72f)
                        reflectiveQuadTo(8.5f, 13f)
                        reflectiveQuadTo(9.23f, 11.23f)
                        reflectiveQuadTo(11f, 10.5f)
                        reflectiveQuadToRelative(1.78f, 0.72f)
                        reflectiveQuadTo(13.5f, 13f)
                        reflectiveQuadToRelative(-0.72f, 1.78f)
                        reflectiveQuadTo(11f, 15.5f)
                        close()
                    }
                }
                .build()
        return _addAPhoto!!
    }

private var _addAPhoto: ImageVector? = null

@Suppress("CheckReturnValue")
val ArrowBackIcon: ImageVector
    get() {
        if (_arrowBack != null) {
            return _arrowBack!!
        }
        _arrowBack =
            ImageVector.Builder(
                name = "arrow_back",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            )
                .apply {
                    path(
                        fill = SolidColor(Color.Black),
                        fillAlpha = 1f,
                        stroke = null,
                        strokeAlpha = 1f,
                        strokeLineWidth = 1f,
                        strokeLineCap = StrokeCap.Butt,
                        strokeLineJoin = StrokeJoin.Bevel,
                        strokeLineMiter = 1f,
                        pathFillType = PathFillType.Companion.NonZero,
                    ) {
                        moveTo(7.83f, 13f)
                        lineToRelative(5.6f, 5.6f)
                        lineTo(12f, 20f)
                        lineTo(4f, 12f)
                        lineTo(12f, 4f)
                        lineToRelative(1.43f, 1.4f)
                        lineTo(7.83f, 11f)
                        horizontalLineTo(20f)
                        verticalLineToRelative(2f)
                        horizontalLineTo(7.83f)
                        close()
                    }
                }
                .build()
        return _arrowBack!!
    }

private var _arrowBack: ImageVector? = null
