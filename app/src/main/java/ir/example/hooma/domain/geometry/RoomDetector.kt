package ir.example.hooma.domain.geometry

import ir.example.hooma.domain.model.HomeDocument
import ir.example.hooma.domain.model.Point2
import ir.example.hooma.domain.model.Room
import kotlin.math.abs

/**
 * Grid flood-fill room detector.
 *
 * Walls must lie on grid lines and be horizontal or vertical. A connected
 * component is considered an enclosed room only when it does not touch the plan border.
 * This deliberately avoids pretending that arbitrary diagonal polygons are
 * supported in this first geometry milestone.
 */
object RoomDetector {
    data class Cell(val x: Int, val y: Int)

    fun detect(document: HomeDocument): List<Room> {
        val cols = document.gridSettings.columns.coerceAtLeast(1)
        val rows = document.gridSettings.rows.coerceAtLeast(1)
        val blocked = HashSet<String>()

        document.walls.forEach { wall ->
            val sx = wall.start.x.toInt()
            val sy = wall.start.y.toInt()
            val ex = wall.end.x.toInt()
            val ey = wall.end.y.toInt()
            when {
                sy == ey -> {
                    // A horizontal wall blocks movement across a horizontal cell edge.
                    val y = sy
                    for (x in minOf(sx, ex) until maxOf(sx, ex)) {
                        blocked += edgeKey(x, y, x + 1, y)
                    }
                }
                sx == ex -> {
                    // A vertical wall blocks movement across a vertical cell edge.
                    val x = sx
                    for (y in minOf(sy, ey) until maxOf(sy, ey)) {
                        blocked += edgeKey(x, y, x, y + 1)
                    }
                }
            }
        }

        val visited = Array(rows) { BooleanArray(cols) }
        val components = mutableListOf<List<Cell>>()
        for (y in 0 until rows) for (x in 0 until cols) {
            if (visited[y][x]) continue
            val component = flood(Cell(x, y), cols, rows, blocked, visited)
            if (component.isNotEmpty() &&
                component.none { it.x == 0 || it.y == 0 || it.x == cols - 1 || it.y == rows - 1 }
            ) components += component
        }

        val cellArea = document.gridSettings.cellSizeMeters * document.gridSettings.cellSizeMeters
        return components.map { cells ->
            val minX = cells.minOf { it.x }.toDouble()
            val minY = cells.minOf { it.y }.toDouble()
            val maxX = cells.maxOf { it.x }.toDouble() + 1.0
            val maxY = cells.maxOf { it.y }.toDouble() + 1.0
            val boundary = listOf(
                Point2(minX, minY), Point2(maxX, minY),
                Point2(maxX, maxY), Point2(minX, maxY)
            )
            val touchingWalls = document.walls.filter { wall ->
                cells.any { c -> wallTouchesCellEdge(wall.start, wall.end, c) }
            }.map { it.id }.distinct()
            Room(
                name = "اتاق ${components.indexOf(cells) + 1}",
                boundary = boundary,
                areaSquareMeters = cells.size * cellArea,
                connectedWallIds = touchingWalls
            )
        }
    }

    private fun flood(
        start: Cell,
        cols: Int,
        rows: Int,
        blocked: Set<String>,
        visited: Array<BooleanArray>
    ): List<Cell> {
        val queue = ArrayDeque<Cell>()
        val result = mutableListOf<Cell>()
        queue.add(start)
        visited[start.y][start.x] = true
        val directions = listOf(
            Triple(0, -1, edgeKey(start.x, start.y, start.x + 1, start.y)),
            Triple(1, 0, edgeKey(start.x + 1, start.y, start.x + 1, start.y + 1)),
            Triple(0, 1, edgeKey(start.x, start.y + 1, start.x + 1, start.y + 1)),
            Triple(-1, 0, edgeKey(start.x, start.y, start.x, start.y + 1))
        )
        while (queue.isNotEmpty()) {
            val cell = queue.removeFirst()
            result += cell
            for ((dx, dy, _) in directions) {
                val nx = cell.x + dx
                val ny = cell.y + dy
                if (nx !in 0 until cols || ny !in 0 until rows || visited[ny][nx]) continue
                val edge = when {
                    dx == 1 -> edgeKey(cell.x + 1, cell.y, cell.x + 1, cell.y + 1)
                    dx == -1 -> edgeKey(cell.x, cell.y, cell.x, cell.y + 1)
                    dy == 1 -> edgeKey(cell.x, cell.y + 1, cell.x + 1, cell.y + 1)
                    else -> edgeKey(cell.x, cell.y, cell.x + 1, cell.y)
                }
                if (edge !in blocked) {
                    visited[ny][nx] = true
                    queue.add(Cell(nx, ny))
                }
            }
        }
        return result
    }

    private fun edgeKey(x1: Int, y1: Int, x2: Int, y2: Int): String {
        val a = "$x1,$y1"
        val b = "$x2,$y2"
        return if (a <= b) "$a|$b" else "$b|$a"
    }

    private fun wallTouchesCellEdge(a: Point2, b: Point2, c: Cell): Boolean {
        val ax = a.x.toInt(); val ay = a.y.toInt()
        val bx = b.x.toInt(); val by = b.y.toInt()
        return (ay == by && (ay == c.y || ay == c.y + 1) &&
                maxOf(minOf(ax, bx), c.x) < minOf(maxOf(ax, bx), c.x + 1)) ||
            (ax == bx && (ax == c.x || ax == c.x + 1) &&
                maxOf(minOf(ay, by), c.y) < minOf(maxOf(ay, by), c.y + 1))
    }
}
