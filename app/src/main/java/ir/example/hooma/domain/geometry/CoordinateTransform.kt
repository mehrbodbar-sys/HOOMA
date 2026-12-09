package ir.example.hooma.domain.geometry

import androidx.compose.ui.geometry.Offset
import ir.example.hooma.domain.model.Point2

data class Camera2D(
    val panX: Float = 24f,
    val panY: Float = 24f,
    val zoom: Float = 1f
)

object CoordinateTransform {
    fun worldToScreen(point: Point2, camera: Camera2D, pixelsPerCell: Float): Offset =
        Offset(
            camera.panX + point.x.toFloat() * pixelsPerCell * camera.zoom,
            camera.panY + point.y.toFloat() * pixelsPerCell * camera.zoom
        )

    fun screenToWorld(point: Offset, camera: Camera2D, pixelsPerCell: Float): Point2 =
        Point2(
            ((point.x - camera.panX) / (pixelsPerCell * camera.zoom)).toDouble(),
            ((point.y - camera.panY) / (pixelsPerCell * camera.zoom)).toDouble()
        )

    fun snap(point: Point2): Point2 = Point2(
        kotlin.math.round(point.x),
        kotlin.math.round(point.y)
    )
}
