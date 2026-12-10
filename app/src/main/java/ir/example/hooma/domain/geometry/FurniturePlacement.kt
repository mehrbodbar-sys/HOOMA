package ir.example.hooma.domain.geometry

import ir.example.hooma.domain.model.Furniture
import ir.example.hooma.domain.model.HomeDocument
import ir.example.hooma.domain.model.Point2
import ir.example.hooma.domain.model.Room
import ir.example.hooma.domain.model.Wall
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Constraint-aware placement for furniture dragged from the 3D viewport. */
object FurniturePlacement {
    private const val ANGLE_TOLERANCE_COS = 0.94 // approximately 20 degrees
    private const val SNAP_DISTANCE_METERS = 0.24
    private const val WALL_CLEARANCE_METERS = 0.012
    private const val EPS = 1e-7

    /**
     * [centerXMetres]/[centerZMetres] are the intended centre of the object on the floor.
     * Returns null when the new position violates room, wall, grid or overlap constraints.
     */
    fun moveToCenter(
        document: HomeDocument,
        furnitureId: String,
        centerXMetres: Double,
        centerZMetres: Double
    ): Furniture? {
        val item = document.furniture.firstOrNull { it.id == furnitureId } ?: return null
        val cell = document.gridSettings.cellSizeMeters.takeIf { it > 0.0 } ?: return null
        if (!centerXMetres.isFinite() || !centerZMetres.isFinite()) return null
        val room = item.roomId?.let { id -> document.rooms.firstOrNull { it.id == id } }
            ?: findRoomAt(document.rooms, centerXMetres / cell, centerZMetres / cell)

        val plainCenter = centerXMetres to centerZMetres
        val snappedCenter = if (document.gridSettings.snapFurnitureToWalls) {
            snapToNearestWall(item, document.walls, plainCenter.first, plainCenter.second, cell)
        } else null
        val candidates = buildList {
            if (snappedCenter != null) add(snappedCenter)
            if (snappedCenter == null || hypot(snappedCenter.first - plainCenter.first, snappedCenter.second - plainCenter.second) > 0.001) {
                add(plainCenter)
            }
        }

        for ((cxMetres, czMetres) in candidates) {
            val candidate = item.copy(
                x = cxMetres / cell - item.width / cell / 2.0,
                y = czMetres / cell - item.depth / cell / 2.0
            )
            if (!insideGrid(document, candidate, cell)) continue
            if (document.gridSettings.keepFurnitureInsideRooms && room != null && !insideRoom(candidate, room, cell)) continue
            if (intersectsBlockingWall(document, candidate, room, cell)) continue
            if (document.gridSettings.preventFurnitureOverlap && overlapsOtherFurniture(document, candidate, cell)) continue
            return candidate
        }
        return null
    }

    private fun snapToNearestWall(
        item: Furniture,
        walls: List<Wall>,
        centerX: Double,
        centerZ: Double,
        cellScale: Double
    ): Pair<Double, Double>? {
        val angle = Math.toRadians(item.rotationDegrees)
        val widthAxisX = cos(angle)
        val widthAxisZ = -sin(angle)
        val depthAxisX = sin(angle)
        val depthAxisZ = cos(angle)
        var best: Pair<Double, Double>? = null
        var bestShift = Double.MAX_VALUE

        for (wall in walls) {
            val dx = wall.end.x - wall.start.x
            val dz = wall.end.y - wall.start.y
            val lengthCells = hypot(dx, dz)
            if (lengthCells <= EPS) continue
            val ux = dx / lengthCells
            val uz = dz / lengthCells
            val lengthMetres = lengthCells * cellScale
            val widthAlignment = abs(widthAxisX * ux + widthAxisZ * uz)
            val depthAlignment = abs(depthAxisX * ux + depthAxisZ * uz)
            val halfNormal = when {
                widthAlignment >= ANGLE_TOLERANCE_COS -> item.depth / 2.0
                depthAlignment >= ANGLE_TOLERANCE_COS -> item.width / 2.0
                else -> continue
            }
            val normalX = -uz
            val normalZ = ux
            // Convert the wall's grid coordinates to metres while measuring the offset.
            val startX = wall.start.x * cellScale
            val startZ = wall.start.y * cellScale
            val segmentLength = lengthMetres
            val nx = normalX
            val nz = normalZ
            val relativeX = centerX - startX
            val relativeZ = centerZ - startZ
            val along = relativeX * ux + relativeZ * uz
            val perpendicular = relativeX * nx + relativeZ * nz
            val halfAlong = if (widthAlignment >= depthAlignment) item.width / 2.0 else item.depth / 2.0
            // The whole furniture edge must fit on the wall segment; merely touching
            // the segment with one corner would let the object hang past the wall end.
            if (along - halfAlong < -EPS || along + halfAlong > segmentLength + EPS) continue
            val desired = halfNormal + wall.thickness / 2.0 + WALL_CLEARANCE_METERS
            val shift = abs(abs(perpendicular) - desired)
            if (shift > SNAP_DISTANCE_METERS || shift >= bestShift) continue
            val sign = if (perpendicular >= 0.0) 1.0 else -1.0
            val correction = sign * desired - perpendicular
            best = (centerX + nx * correction) to (centerZ + nz * correction)
            bestShift = shift
        }
        return best
    }

    private fun insideGrid(document: HomeDocument, item: Furniture, cell: Double): Boolean {
        val corners = corners(item, cell)
        val maxX = document.gridSettings.columns.toDouble()
        val maxY = document.gridSettings.rows.toDouble()
        return corners.all { it.x >= -EPS && it.y >= -EPS && it.x <= maxX + EPS && it.y <= maxY + EPS }
    }

    private fun insideRoom(item: Furniture, room: Room, cell: Double): Boolean {
        if (room.boundary.size < 3) return true
        val rectangle = corners(item, cell)
        val samples = rectangle + rectangle.indices.map { index ->
            val next = rectangle[(index + 1) % rectangle.size]
            Point2((rectangle[index].x + next.x) / 2.0, (rectangle[index].y + next.y) / 2.0)
        }
        return samples.all { pointInPolygon(it, room.boundary) }
    }

    private fun intersectsBlockingWall(document: HomeDocument, item: Furniture, room: Room?, cell: Double): Boolean {
        val connected = room?.connectedWallIds?.toSet().orEmpty()
        val centerX = (item.x + item.width / cell / 2.0) * cell
        val centerZ = (item.y + item.depth / cell / 2.0) * cell
        val angle = Math.toRadians(item.rotationDegrees)
        val wx = cos(angle); val wz = -sin(angle)
        val dx = sin(angle); val dz = cos(angle)
        return document.walls.any { wall ->
            if (wall.id in connected) return@any false
            val sx = wall.start.x * cell
            val sz = wall.start.y * cell
            val vx = (wall.end.x - wall.start.x) * cell
            val vz = (wall.end.y - wall.start.y) * cell
            val length = hypot(vx, vz)
            if (length <= EPS) return@any false
            val ux = vx / length; val uz = vz / length
            val nx = -uz; val nz = ux
            val relX = centerX - sx; val relZ = centerZ - sz
            val along = relX * ux + relZ * uz
            val perpendicular = abs(relX * nx + relZ * nz)
            val extentAlong = abs(wx * ux + wz * uz) * item.width / 2.0 + abs(dx * ux + dz * uz) * item.depth / 2.0
            val extentNormal = abs(wx * nx + wz * nz) * item.width / 2.0 + abs(dx * nx + dz * nz) * item.depth / 2.0
            val overlapsSegment = along + extentAlong > 0.0 && along - extentAlong < length
            overlapsSegment && perpendicular < extentNormal + wall.thickness / 2.0 - 0.002
        }
    }

    private fun overlapsOtherFurniture(document: HomeDocument, item: Furniture, cell: Double): Boolean =
        document.furniture.asSequence().filter { it.id != item.id && it.visible }.any { other ->
            rectanglesOverlap(item, other, cell)
        }

    private fun rectanglesOverlap(a: Furniture, b: Furniture, cell: Double): Boolean {
        val aCenter = Point2((a.x + a.width / cell / 2.0) * cell, (a.y + a.depth / cell / 2.0) * cell)
        val bCenter = Point2((b.x + b.width / cell / 2.0) * cell, (b.y + b.depth / cell / 2.0) * cell)
        val axes = listOf(
            axis(a.rotationDegrees, width = true), axis(a.rotationDegrees, width = false),
            axis(b.rotationDegrees, width = true), axis(b.rotationDegrees, width = false)
        )
        return axes.none { axis ->
            val centerDistance = abs((bCenter.x - aCenter.x) * axis.first + (bCenter.y - aCenter.y) * axis.second)
            val aRadius = projectionRadius(a, axis.first, axis.second)
            val bRadius = projectionRadius(b, axis.first, axis.second)
            centerDistance >= aRadius + bRadius - 0.003
        }
    }

    private fun projectionRadius(item: Furniture, axisX: Double, axisZ: Double): Double {
        val angle = Math.toRadians(item.rotationDegrees)
        val widthX = cos(angle); val widthZ = -sin(angle)
        val depthX = sin(angle); val depthZ = cos(angle)
        return abs(widthX * axisX + widthZ * axisZ) * item.width / 2.0 +
            abs(depthX * axisX + depthZ * axisZ) * item.depth / 2.0
    }

    private fun axis(rotation: Double, width: Boolean): Pair<Double, Double> {
        val angle = Math.toRadians(rotation)
        return if (width) cos(angle) to -sin(angle) else sin(angle) to cos(angle)
    }

    private fun corners(item: Furniture, cell: Double): List<Point2> {
        val centerX = item.x + item.width / cell / 2.0
        val centerZ = item.y + item.depth / cell / 2.0
        val halfWidth = item.width / cell / 2.0
        val halfDepth = item.depth / cell / 2.0
        val angle = Math.toRadians(item.rotationDegrees)
        val wx = cos(angle); val wz = -sin(angle)
        val dx = sin(angle); val dz = cos(angle)
        return listOf(-1.0 to -1.0, 1.0 to -1.0, 1.0 to 1.0, -1.0 to 1.0).map { (sx, sz) ->
            Point2(centerX + sx * halfWidth * wx + sz * halfDepth * dx,
                centerZ + sx * halfWidth * wz + sz * halfDepth * dz)
        }
    }

    private fun findRoomAt(rooms: List<Room>, x: Double, y: Double): Room? =
        rooms.firstOrNull { it.boundary.size >= 3 && pointInPolygon(Point2(x, y), it.boundary) }

    private fun pointInPolygon(point: Point2, polygon: List<Point2>): Boolean {
        var inside = false
        var j = polygon.lastIndex
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[j]
            if (distanceToSegment(point, a, b) <= 1e-6) return true
            if ((a.y > point.y) != (b.y > point.y)) {
                val crossX = (b.x - a.x) * (point.y - a.y) / (b.y - a.y) + a.x
                if (point.x < crossX) inside = !inside
            }
            j = i
        }
        return inside
    }

    private fun distanceToSegment(p: Point2, a: Point2, b: Point2): Double {
        val dx = b.x - a.x; val dy = b.y - a.y
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared <= EPS) return hypot(p.x - a.x, p.y - a.y)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lengthSquared).coerceIn(0.0, 1.0)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }
}
