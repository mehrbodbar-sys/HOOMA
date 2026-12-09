package ir.example.hooma.domain.geometry

import ir.example.hooma.domain.model.Door
import ir.example.hooma.domain.model.HomeDocument
import ir.example.hooma.domain.model.Point2
import ir.example.hooma.domain.model.Wall
import ir.example.hooma.domain.model.WindowOpening
import kotlin.math.hypot

/**
 * Engine-independent triangle mesh output in meters. The OpenGL ES viewport
 * consumes these buffers while keeping the document coordinates grid-based.
 */
data class MeshData(
    val positions: FloatArray,
    val indices: IntArray,
    val materialKey: String
)

object MeshBuilder {
    /** Wall coordinates in the document are grid cells; mesh output is in meters. */
    fun buildWallMeshes(document: HomeDocument): List<MeshData> =
        document.walls.flatMap { sourceWall ->
            val scale = document.gridSettings.cellSizeMeters
            val wall = sourceWall.copy(
                start = Point2(sourceWall.start.x * scale, sourceWall.start.y * scale),
                end = Point2(sourceWall.end.x * scale, sourceWall.end.y * scale)
            )
            val cuts = mutableListOf<OpeningCut>()
            document.doors.filter { it.hostWallId == sourceWall.id }.forEach {
                cuts += OpeningCut(it.offsetMeters, it.width, 0.0, it.height, "door")
            }
            document.windows.filter { it.hostWallId == sourceWall.id }.forEach {
                cuts += OpeningCut(it.offsetMeters, it.width, it.sillHeight, it.sillHeight + it.height, "window")
            }
            buildWallWithOpenings(wall, cuts)
        }

    private data class OpeningCut(
        val start: Double, val width: Double,
        val bottom: Double, val top: Double, val kind: String
    )

    private fun buildWallWithOpenings(wall: Wall, cuts: List<OpeningCut>): List<MeshData> {
        val length = wall.lengthMeters
        if (length <= 0.0001) return emptyList()
        val valid = cuts.mapNotNull {
            val s = it.start.coerceIn(0.0, length)
            val e = (it.start + it.width).coerceIn(0.0, length)
            if (e <= s) null else it.copy(start = s, width = e - s,
                bottom = it.bottom.coerceIn(0.0, wall.height),
                top = it.top.coerceIn(0.0, wall.height))
        }.sortedBy { it.start }

        // Divide the wall into vertical strips at every opening boundary.
        val boundaries = (listOf(0.0, length) + valid.flatMap { listOf(it.start, it.start + it.width) })
            .distinct().sorted()
        val meshes = mutableListOf<MeshData>()
        for (i in 0 until boundaries.lastIndex) {
            val x0 = boundaries[i]
            val x1 = boundaries[i + 1]
            val opening = valid.firstOrNull { x0 >= it.start && x1 <= it.start + it.width }
            val verticalRanges = if (opening == null) listOf(0.0 to wall.height) else buildList {
                if (opening.bottom > 0) add(0.0 to opening.bottom)
                if (opening.top < wall.height) add(opening.top to wall.height)
            }
            verticalRanges.forEach { (z0, z1) ->
                if (z1 > z0) meshes += stripMesh(wall, x0, x1, z0, z1)
            }
        }
        return meshes
    }

    private fun stripMesh(wall: Wall, from: Double, to: Double, bottom: Double, top: Double): MeshData {
        val dx = wall.end.x - wall.start.x
        val dy = wall.end.y - wall.start.y
        val length = hypot(dx, dy)
        val ux = dx / length
        val uy = dy / length
        val nx = -uy * wall.thickness / 2.0
        val ny = ux * wall.thickness / 2.0
        fun p(distance: Double, side: Double, z: Double): FloatArray {
            val t = distance
            val x = wall.start.x + ux * t + nx * side
            val y = wall.start.y + uy * t + ny * side
            return floatArrayOf(x.toFloat(), z.toFloat(), y.toFloat())
        }
        val vertices = floatArrayOf(
            *p(from, -1.0, bottom), *p(to, -1.0, bottom),
            *p(to, -1.0, top), *p(from, -1.0, top),
            *p(from, 1.0, bottom), *p(to, 1.0, bottom),
            *p(to, 1.0, top), *p(from, 1.0, top)
        )
        val indices = intArrayOf(
            0,1,2, 0,2,3, 4,6,5, 4,7,6,
            0,4,5, 0,5,1, 3,2,6, 3,6,7,
            0,3,7, 0,7,4, 1,5,6, 1,6,2
        )
        return MeshData(vertices, indices, "painted_wall")
    }
}
