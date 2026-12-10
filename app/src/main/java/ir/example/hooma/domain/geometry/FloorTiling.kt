package ir.example.hooma.domain.geometry

import ir.example.hooma.domain.model.Point2
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/** A tile clipped to the exact room polygon. Coordinates are expressed in metres. */
data class FloorTilePatch(
    val column: Int,
    val row: Int,
    val polygonMeters: List<Point2>
)

data class Triangle2(val a: Point2, val b: Point2, val c: Point2)

/**
 * Builds floor tiles by clipping each tile cell against the actual room boundary.
 * No tile can extend outside the room, including around non-grid-aligned edges.
 */
object FloorTiling {
    private const val EPS = 1e-8

    fun buildTiles(
        roomBoundaryGrid: List<Point2>,
        cellSizeMeters: Double,
        tileSizeMeters: Double = 0.40,
        groutGapMeters: Double = 0.012
    ): List<FloorTilePatch> {
        if (roomBoundaryGrid.size < 3 || cellSizeMeters <= 0.0 || tileSizeMeters <= 0.0) return emptyList()
        val boundary = roomBoundaryGrid.map { Point2(it.x * cellSizeMeters, it.y * cellSizeMeters) }
        val minX = boundary.minOf { it.x }
        val maxX = boundary.maxOf { it.x }
        val minY = boundary.minOf { it.y }
        val maxY = boundary.maxOf { it.y }
        val firstColumn = floor(minX / tileSizeMeters).toInt()
        val lastColumn = ceil(maxX / tileSizeMeters).toInt() - 1
        val firstRow = floor(minY / tileSizeMeters).toInt()
        val lastRow = ceil(maxY / tileSizeMeters).toInt() - 1
        val columnCount = (lastColumn - firstColumn + 1).coerceAtLeast(0)
        val rowCount = (lastRow - firstRow + 1).coerceAtLeast(0)
        if (columnCount.toLong() * rowCount.toLong() > 200_000L) return emptyList()

        // Triangulate first. Clipping a concave polygon directly against a tile can
        // accidentally join disconnected pieces; every triangle is convex, so each
        // clipped fragment is an exact, independent polygon and cannot bridge a void.
        val triangles = triangulate(boundary)
        if (triangles.isEmpty()) return emptyList()
        val gap = groutGapMeters.coerceIn(0.0, tileSizeMeters * 0.25) / 2.0
        val result = ArrayList<FloorTilePatch>()
        for (row in firstRow..lastRow) {
            for (column in firstColumn..lastColumn) {
                val x0 = column * tileSizeMeters + gap
                val x1 = (column + 1) * tileSizeMeters - gap
                val y0 = row * tileSizeMeters + gap
                val y1 = (row + 1) * tileSizeMeters - gap
                if (x1 <= x0 || y1 <= y0) continue
                for (triangle in triangles) {
                    var clipped = listOf(triangle.a, triangle.b, triangle.c)
                    clipped = clip(clipped, axisX = true, bound = x0, keepGreater = true)
                    clipped = clip(clipped, axisX = true, bound = x1, keepGreater = false)
                    clipped = clip(clipped, axisX = false, bound = y0, keepGreater = true)
                    clipped = clip(clipped, axisX = false, bound = y1, keepGreater = false)
                    if (clipped.size >= 3 && polygonArea(clipped) > 1e-7) {
                        result += FloorTilePatch(column, row, clipped)
                    }
                }
            }
        }
        return result
    }

    /** Inset each tile a few millimetres. The room's exact polygon remains as the grout bed below it. */
    fun inset(polygon: List<Point2>, insetMeters: Double): List<Point2> {
        if (polygon.size < 3 || insetMeters <= 0.0) return polygon
        val center = Point2(polygon.map { it.x }.average(), polygon.map { it.y }.average())
        val moved = polygon.map { point ->
            val dx = center.x - point.x
            val dy = center.y - point.y
            val length = hypot(dx, dy)
            if (length <= EPS) point else {
                val amount = insetMeters.coerceAtMost(length * 0.18)
                Point2(point.x + dx / length * amount, point.y + dy / length * amount)
            }
        }
        return if (moved.size >= 3 && polygonArea(moved) > 1e-7) moved else polygon
    }

    /** Ear-clipping triangulation for simple convex or concave floor polygons. */
    fun triangulate(points: List<Point2>): List<Triangle2> {
        val polygon = removeAdjacentDuplicates(points)
        if (polygon.size < 3) return emptyList()
        if (polygon.size == 3) return listOf(Triangle2(polygon[0], polygon[1], polygon[2]))
        val ccw = signedArea(polygon) > 0.0
        val indices = polygon.indices.toMutableList()
        val triangles = ArrayList<Triangle2>(polygon.size - 2)
        var guard = polygon.size * polygon.size
        while (indices.size > 3 && guard-- > 0) {
            var earFound = false
            for (i in indices.indices) {
                val previous = indices[(i - 1 + indices.size) % indices.size]
                val current = indices[i]
                val next = indices[(i + 1) % indices.size]
                val a = polygon[previous]
                val b = polygon[current]
                val c = polygon[next]
                val cross = cross(a, b, c)
                if (if (ccw) cross <= EPS else cross >= -EPS) continue
                var containsVertex = false
                for (candidate in indices) {
                    if (candidate == previous || candidate == current || candidate == next) continue
                    if (insideTriangle(polygon[candidate], a, b, c, ccw)) {
                        containsVertex = true
                        break
                    }
                }
                if (containsVertex) continue
                triangles += if (ccw) Triangle2(a, b, c) else Triangle2(c, b, a)
                indices.removeAt(i)
                earFound = true
                break
            }
            if (!earFound) break
        }
        if (indices.size == 3) {
            val a = polygon[indices[0]]
            val b = polygon[indices[1]]
            val c = polygon[indices[2]]
            triangles += if (ccw) Triangle2(a, b, c) else Triangle2(c, b, a)
        }
        return triangles
    }

    fun polygonArea(points: List<Point2>): Double = abs(signedArea(points))

    private fun signedArea(points: List<Point2>): Double {
        if (points.size < 3) return 0.0
        var sum = 0.0
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            sum += a.x * b.y - b.x * a.y
        }
        return sum / 2.0
    }

    private fun clip(
        input: List<Point2>,
        axisX: Boolean,
        bound: Double,
        keepGreater: Boolean
    ): List<Point2> {
        if (input.isEmpty()) return emptyList()
        val output = ArrayList<Point2>()
        var previous = input.last()
        var previousValue = if (axisX) previous.x else previous.y
        var previousInside = if (keepGreater) previousValue >= bound - EPS else previousValue <= bound + EPS
        for (current in input) {
            val currentValue = if (axisX) current.x else current.y
            val currentInside = if (keepGreater) currentValue >= bound - EPS else currentValue <= bound + EPS
            if (currentInside != previousInside) {
                val denominator = currentValue - previousValue
                if (abs(denominator) > EPS) {
                    val t = ((bound - previousValue) / denominator).coerceIn(0.0, 1.0)
                    output += Point2(
                        previous.x + (current.x - previous.x) * t,
                        previous.y + (current.y - previous.y) * t
                    )
                }
            }
            if (currentInside) output += current
            previous = current
            previousValue = currentValue
            previousInside = currentInside
        }
        return removeAdjacentDuplicates(output)
    }

    private fun removeAdjacentDuplicates(points: List<Point2>): List<Point2> {
        if (points.size < 2) return points
        val result = ArrayList<Point2>(points.size)
        for (point in points) {
            val last = result.lastOrNull()
            if (last == null || hypot(last.x - point.x, last.y - point.y) > EPS) result += point
        }
        if (result.size > 1 && hypot(result.first().x - result.last().x, result.first().y - result.last().y) <= EPS) {
            result.removeAt(result.lastIndex)
        }
        return result
    }

    private fun cross(a: Point2, b: Point2, c: Point2): Double =
        (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

    private fun insideTriangle(p: Point2, a: Point2, b: Point2, c: Point2, ccw: Boolean): Boolean {
        val ab = cross(a, b, p)
        val bc = cross(b, c, p)
        val ca = cross(c, a, p)
        return if (ccw) ab >= -EPS && bc >= -EPS && ca >= -EPS
        else ab <= EPS && bc <= EPS && ca <= EPS
    }
}
