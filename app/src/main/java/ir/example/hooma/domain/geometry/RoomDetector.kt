package ir.example.hooma.domain.geometry

import ir.example.hooma.domain.model.HomeDocument
import ir.example.hooma.domain.model.Point2
import ir.example.hooma.domain.model.Room
import ir.example.hooma.domain.model.Wall
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Detects every bounded face in the wall plan.
 * Unlike the previous grid flood-fill this works with diagonal, non-grid-aligned,
 * concave and edge-touching polygons. A room is a closed planar region; a door
 * object does not break its host wall's room boundary.
 */
object RoomDetector {
    private const val EPS = 1e-5
    private data class Vertex(val x: Double, val y: Double) {
        fun point() = Point2(x, y)
    }
    private data class Segment(val wall: Wall, val a: Vertex, val b: Vertex)
    private data class Directed(val from: Vertex, val to: Vertex)

    fun detect(document: HomeDocument): List<Room> {
        val segments = document.walls.mapNotNull { wall ->
            val a = Vertex(wall.start.x, wall.start.y)
            val b = Vertex(wall.end.x, wall.end.y)
            if (distance(a, b) <= EPS) null else Segment(wall, a, b)
        }
        if (segments.size < 3) return emptyList()

        // Split segments at every crossing so the resulting graph is planar.
        val split = Array(segments.size) { mutableListOf(0.0, 1.0) }
        for (i in segments.indices) for (j in i + 1 until segments.size) {
            intersectionParameters(segments[i], segments[j])?.let { (ti, tj) ->
                split[i] += ti
                split[j] += tj
            }
        }

        val adjacency = LinkedHashMap<Vertex, MutableSet<Vertex>>()
        val edgeWalls = HashMap<String, MutableSet<String>>()
        for (i in segments.indices) {
            val s = segments[i]
            val ts = split[i].map { it.coerceIn(0.0, 1.0) }.distinctBy { (it / EPS).toLong() }.sorted()
            for (k in 0 until ts.lastIndex) {
                val t0 = ts[k]; val t1 = ts[k + 1]
                if (t1 - t0 <= EPS) continue
                val a = snap(interpolate(s.a, s.b, t0))
                val b = snap(interpolate(s.a, s.b, t1))
                if (a == b) continue
                adjacency.getOrPut(a) { linkedSetOf() }.add(b)
                adjacency.getOrPut(b) { linkedSetOf() }.add(a)
                edgeWalls.getOrPut(edgeKey(a, b)) { linkedSetOf() }.add(s.wall.id)
            }
        }

        val ordered = adjacency.mapValues { (origin, neighbors) ->
            neighbors.sortedBy { atan2(it.y - origin.y, it.x - origin.x) }
        }
        val visited = HashSet<String>()
        val faces = mutableListOf<List<Vertex>>()
        for ((from, neighbors) in ordered) for (to in neighbors) {
            val firstKey = directedKey(from, to)
            if (firstKey in visited) continue
            val face = mutableListOf<Vertex>()
            var a = from
            var b = to
            var closed = false
            var guard = adjacency.size * 8 + 16
            while (guard-- > 0) {
                val key = directedKey(a, b)
                if (key in visited) {
                    closed = a == from && b == to
                    break
                }
                visited += key
                face += a
                val around = ordered[b] ?: break
                val reverseIndex = around.indexOf(a)
                if (reverseIndex < 0 || around.isEmpty()) break
                // Previous neighbor in CCW order keeps the traversed face on the left.
                val next = around[(reverseIndex - 1 + around.size) % around.size]
                a = b
                b = next
                if (a == from && b == to) {
                    closed = true
                    break
                }
            }
            if (!closed || face.size < 3) continue
            val cleaned = removeCollinear(face)
            val area = signedArea(cleaned)
            // The unbounded exterior face is clockwise; bounded rooms are CCW.
            if (area > 1e-4) faces += cleaned
        }

        val unique = faces.distinctBy { canonicalPolygonKey(it) }
            .sortedWith(compareByDescending<List<Vertex>> { signedArea(it) }.thenBy { it.minOf { p -> p.y } }.thenBy { it.minOf { p -> p.x } })
        val cellArea = document.gridSettings.cellSizeMeters * document.gridSettings.cellSizeMeters
        return unique.mapIndexed { index, polygon ->
            val boundary = polygon.map { it.point() }
            val wallIds = segments.filter { segment ->
                segmentLiesOnBoundary(segment.a, segment.b, polygon)
            }.map { it.wall.id }.distinct()
            Room(
                name = "اتاق ${index + 1}",
                boundary = boundary,
                areaSquareMeters = abs(signedArea(polygon)) * cellArea,
                connectedWallIds = wallIds
            )
        }
    }

    private fun intersectionParameters(a: Segment, b: Segment): Pair<Double, Double>? {
        val rx = a.b.x - a.a.x; val ry = a.b.y - a.a.y
        val sx = b.b.x - b.a.x; val sy = b.b.y - b.a.y
        val denominator = cross(rx, ry, sx, sy)
        if (abs(denominator) <= EPS) return null
        val qx = b.a.x - a.a.x; val qy = b.a.y - a.a.y
        val t = cross(qx, qy, sx, sy) / denominator
        val u = cross(qx, qy, rx, ry) / denominator
        return if (t >= -EPS && t <= 1.0 + EPS && u >= -EPS && u <= 1.0 + EPS) t to u else null
    }

    private fun interpolate(a: Vertex, b: Vertex, t: Double) = Vertex(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    private fun snap(p: Vertex) = Vertex(kotlin.math.round(p.x / EPS) * EPS, kotlin.math.round(p.y / EPS) * EPS)
    private fun distance(a: Vertex, b: Vertex) = hypot(a.x - b.x, a.y - b.y)
    private fun cross(ax: Double, ay: Double, bx: Double, by: Double) = ax * by - ay * bx
    private fun signedArea(points: List<Vertex>): Double {
        var sum = 0.0
        for (i in points.indices) {
            val a = points[i]; val b = points[(i + 1) % points.size]
            sum += a.x * b.y - b.x * a.y
        }
        return sum / 2.0
    }
    private fun removeCollinear(points: List<Vertex>): List<Vertex> {
        if (points.size <= 3) return points
        return points.filterIndexed { i, p ->
            val prev = points[(i - 1 + points.size) % points.size]
            val next = points[(i + 1) % points.size]
            abs(cross(p.x - prev.x, p.y - prev.y, next.x - p.x, next.y - p.y)) > EPS
        }
    }
    private fun edgeKey(a: Vertex, b: Vertex) = if (a.x < b.x || (a.x == b.x && a.y <= b.y)) "${a.x},${a.y}|${b.x},${b.y}" else "${b.x},${b.y}|${a.x},${a.y}"
    private fun directedKey(a: Vertex, b: Vertex) = "${a.x},${a.y}>${b.x},${b.y}"
    private fun canonicalPolygonKey(points: List<Vertex>): String {
        val values = points.map { "${(it.x / EPS).toLong()},${(it.y / EPS).toLong()}" }
        val rotations = values.indices.map { i -> (values.drop(i) + values.take(i)).joinToString(";") }
        return rotations.minOrNull() ?: ""
    }
    private fun segmentLiesOnBoundary(a: Vertex, b: Vertex, polygon: List<Vertex>): Boolean =
        polygon.indices.any { i ->
            val p = polygon[i]; val q = polygon[(i + 1) % polygon.size]
            pointOnSegment(a, p, q) && pointOnSegment(b, p, q)
        }
    private fun pointOnSegment(p: Vertex, a: Vertex, b: Vertex): Boolean {
        val area = abs(cross(b.x - a.x, b.y - a.y, p.x - a.x, p.y - a.y))
        if (area > EPS * maxOf(1.0, distance(a, b))) return false
        val dot = (p.x - a.x) * (p.x - b.x) + (p.y - a.y) * (p.y - b.y)
        return dot <= EPS
    }
}
