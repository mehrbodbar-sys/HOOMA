package ir.example.hooma.ui.scene3d

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import ir.example.hooma.domain.geometry.FloorTiling
import ir.example.hooma.domain.geometry.MeshBuilder
import ir.example.hooma.domain.model.Furniture
import ir.example.hooma.domain.model.HomeDocument
import ir.example.hooma.domain.model.Point2
import ir.example.hooma.domain.model.Wall
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class StandardView { ISOMETRIC, TOP, BOTTOM, FRONT, BACK, LEFT, RIGHT }

/** An actual OpenGL ES 2.0 perspective viewport. One finger orbits; two fingers pan and pinch. */
class House3DView(context: Context) : GLSurfaceView(context) {
    private val scene = HouseRenderer()
    var onEntitySelected: ((String?) -> Unit)? = null
    var onFurnitureDragStart: ((String) -> Unit)? = null
    var onFurnitureMoved: ((String, Double, Double) -> Unit)? = null
    var onFurnitureDragEnd: (() -> Unit)? = null
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastDistance = 0f
    private var lastMidX = 0f
    private var lastMidY = 0f
    private var activeFurnitureId: String? = null
    private var dragOffsetX = 0.0
    private var dragOffsetZ = 0.0
    private var dragStarted = false
    private var gestureMoved = false

    init {
        setEGLContextClientVersion(2)
        setRenderer(scene)
        renderMode = RENDERMODE_WHEN_DIRTY
        preserveEGLContextOnPause = true
        isFocusable = true
    }

    fun submit(document: HomeDocument, selectedId: String? = null) {
        scene.submit(document, selectedId)
        requestRender()
    }

    fun resetCamera() {
        scene.resetCamera()
        requestRender()
    }

    fun zoomBy(factor: Float) {
        scene.zoomBy(factor)
        requestRender()
    }

    fun setStandardView(view: StandardView) {
        scene.setStandardView(view)
        requestRender()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                activeFurnitureId = scene.pickFurniture(event.x, event.y)
                val groundAtTouch = scene.screenToGround(event.x, event.y)
                val furnitureCenter = activeFurnitureId?.let(scene::furnitureCenter)
                if (groundAtTouch != null && furnitureCenter != null) {
                    dragOffsetX = furnitureCenter.x - groundAtTouch.x
                    dragOffsetZ = furnitureCenter.y - groundAtTouch.y
                } else {
                    dragOffsetX = 0.0
                    dragOffsetZ = 0.0
                }
                dragStarted = false
                gestureMoved = false
                requestRender()
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (dragStarted) onFurnitureDragEnd?.invoke()
                activeFurnitureId = null
                dragStarted = false
                gestureMoved = true
                if (event.pointerCount >= 2) {
                    lastDistance = pointerDistance(event)
                    lastMidX = (event.getX(0) + event.getX(1)) / 2f
                    lastMidY = (event.getY(0) + event.getY(1)) / 2f
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount == 1) {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    val total = kotlin.math.hypot(event.x - downX, event.y - downY)
                    if (activeFurnitureId != null) {
                        if (total > 7f) {
                            gestureMoved = true
                            if (!dragStarted) {
                                dragStarted = true
                                onEntitySelected?.invoke(activeFurnitureId)
                                onFurnitureDragStart?.invoke(activeFurnitureId!!)
                            }
                            scene.screenToGround(event.x, event.y)?.let { ground ->
                                onFurnitureMoved?.invoke(activeFurnitureId!!, ground.x + dragOffsetX, ground.y + dragOffsetZ)
                            }
                        }
                    } else if (total > 3f) {
                        gestureMoved = true
                        scene.orbit(dx, dy, height.coerceAtLeast(1))
                    }
                    lastX = event.x
                    lastY = event.y
                } else if (event.pointerCount >= 2) {
                    val distance = pointerDistance(event).coerceAtLeast(1f)
                    val midX = (event.getX(0) + event.getX(1)) / 2f
                    val midY = (event.getY(0) + event.getY(1)) / 2f
                    if (lastDistance > 0f) scene.pinch(lastDistance / distance)
                    scene.pan(midX - lastMidX, midY - lastMidY, height.coerceAtLeast(1))
                    lastDistance = distance
                    lastMidX = midX
                    lastMidY = midY
                }
                requestRender()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (dragStarted) onFurnitureDragEnd?.invoke()
                dragStarted = false
                activeFurnitureId = null
                if (event.pointerCount > 1) {
                    val remaining = if (event.actionIndex == 0) 1 else 0
                    lastX = event.getX(remaining)
                    lastY = event.getY(remaining)
                }
                lastDistance = 0f
                requestRender()
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragStarted) {
                    onFurnitureDragEnd?.invoke()
                } else if (!gestureMoved) {
                    onEntitySelected?.invoke(scene.pickEntity(event.x, event.y))
                }
                activeFurnitureId = null
                dragStarted = false
                lastDistance = 0f
                performClick()
                requestRender()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragStarted) onFurnitureDragEnd?.invoke()
                activeFurnitureId = null
                dragStarted = false
                lastDistance = 0f
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun pointerDistance(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return sqrt(dx * dx + dy * dy)
    }
}

private data class CameraState(
    val yaw: Float = 42f,
    val pitch: Float = 50f,
    val distance: Float = 9f,
    val targetX: Float = 2.75f,
    val targetY: Float = 0.02f,
    val targetZ: Float = 2.625f
)

private class HouseRenderer : GLSurfaceView.Renderer {
    @Volatile private var document: HomeDocument? = null
    @Volatile private var selectedId: String? = null
    @Volatile private var camera = CameraState()
    private var builtDocument: HomeDocument? = null
    private var builtSelectedId: String? = null
    @Volatile private var cameraInitialized = false
    private var vertices: FloatArray = floatArrayOf()
    private var vertexBuffer: FloatBuffer? = null
    private var program = 0
    private var aPosition = 0
    private var aNormal = 0
    private var aColor = 0
    private var uMvp = 0
    @Volatile private var width = 1
    @Volatile private var height = 1
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)

    fun submit(value: HomeDocument, selected: String?) {
        // Document edits must never reset the user's camera. Initialize only once;
        // explicit "Fit house" is the only operation that reframes the scene.
        document = value
        selectedId = selected
    }

    fun resetCamera() {
        document?.let(::frameCamera) ?: run { camera = CameraState() }
    }

    fun setStandardView(view: StandardView) {
        val old = camera
        camera = when (view) {
            StandardView.ISOMETRIC -> old.copy(yaw = 42f, pitch = 50f)
            StandardView.TOP -> old.copy(yaw = 0f, pitch = 86f)
            StandardView.BOTTOM -> old.copy(yaw = 180f, pitch = 86f)
            StandardView.FRONT -> old.copy(yaw = 0f, pitch = 8f)
            StandardView.BACK -> old.copy(yaw = 180f, pitch = 8f)
            StandardView.LEFT -> old.copy(yaw = 270f, pitch = 8f)
            StandardView.RIGHT -> old.copy(yaw = 90f, pitch = 8f)
        }
    }

    fun zoomBy(factor: Float) {
        camera = camera.copy(distance = (camera.distance * factor).coerceIn(1.4f, 180f))
    }

    private fun frameCamera(doc: HomeDocument) {
        val cell = doc.gridSettings.cellSizeMeters.toFloat().coerceAtLeast(0.01f)
        val xs = ArrayList<Float>()
        val zs = ArrayList<Float>()
        doc.walls.forEach { wall ->
            xs += wall.start.x.toFloat() * cell; xs += wall.end.x.toFloat() * cell
            zs += wall.start.y.toFloat() * cell; zs += wall.end.y.toFloat() * cell
        }
        doc.furniture.forEach { item ->
            val centerX = item.x.toFloat() * cell + item.width.toFloat() / 2f
            val centerZ = item.y.toFloat() * cell + item.depth.toFloat() / 2f
            val angle = item.rotationDegrees.toFloat() * PI.toFloat() / 180f
            val ux = cos(angle); val uz = -sin(angle)
            val vx = sin(angle); val vz = cos(angle)
            for (sx in listOf(-1f, 1f)) for (sz in listOf(-1f, 1f)) {
                xs += centerX + sx * item.width.toFloat() / 2f * ux + sz * item.depth.toFloat() / 2f * vx
                zs += centerZ + sx * item.width.toFloat() / 2f * uz + sz * item.depth.toFloat() / 2f * vz
            }
        }
        doc.devices.forEach { device -> xs += device.x.toFloat() * cell; zs += device.y.toFloat() * cell }
        val minX = xs.minOrNull() ?: 0f
        val maxX = xs.maxOrNull() ?: doc.gridSettings.columns * cell
        val minZ = zs.minOrNull() ?: 0f
        val maxZ = zs.maxOrNull() ?: doc.gridSettings.rows * cell
        val extent = max(maxX - minX, maxZ - minZ).coerceAtLeast(2f)
        camera = CameraState(
            distance = (extent * 1.75f + 2.4f).coerceIn(5.5f, 90f),
            targetX = (minX + maxX) / 2f,
            targetY = 0.02f,
            targetZ = (minZ + maxZ) / 2f
        )
        cameraInitialized = true
    }

    fun orbit(dx: Float, dy: Float, viewportHeight: Int) {
        val old = camera
        camera = old.copy(
            yaw = (old.yaw + dx * 0.42f) % 360f,
            pitch = (old.pitch - dy * 0.34f).coerceIn(12f, 82f)
        )
    }

    fun pinch(scale: Float) {
        val old = camera
        camera = old.copy(distance = (old.distance * scale).coerceIn(1.4f, 180f))
    }

    fun pan(dx: Float, dy: Float, viewportHeight: Int) {
        val old = camera
        val amount = old.distance / viewportHeight.coerceAtLeast(1) * 1.65f
        val radians = old.yaw * PI.toFloat() / 180f
        val rightX = cos(radians)
        val rightZ = -sin(radians)
        val forwardX = sin(radians)
        val forwardZ = cos(radians)
        camera = old.copy(
            targetX = old.targetX - dx * amount * rightX + dy * amount * 0.35f * forwardX,
            targetZ = old.targetZ - dx * amount * rightZ + dy * amount * 0.35f * forwardZ
        )
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.91f, 0.93f, 0.94f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPosition = GLES20.glGetAttribLocation(program, "aPosition")
        aNormal = GLES20.glGetAttribLocation(program, "aNormal")
        aColor = GLES20.glGetAttribLocation(program, "aColor")
        uMvp = GLES20.glGetUniformLocation(program, "uMvp")
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        GLES20.glViewport(0, 0, width, height)
        // A very small near plane combined with an unnecessarily huge far plane
        // destroys depth-buffer precision. At long zoom distances this causes
        // coplanar/overlapping wall faces to flicker into the striped artifacts
        // seen in the viewport. Keep a practical clipping range instead.
        Matrix.perspectiveM(projection, 0, 42f, width.toFloat() / height, 0.12f, 320f)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val doc = document ?: return
        if (!cameraInitialized) frameCamera(doc)
        val currentSelection = selectedId
        if (builtDocument !== doc || builtSelectedId != currentSelection) rebuild(doc, currentSelection)
        val state = camera
        val yaw = state.yaw * PI.toFloat() / 180f
        val pitch = state.pitch * PI.toFloat() / 180f
        val horizontal = state.distance * cos(pitch)
        val eyeX = state.targetX + horizontal * sin(yaw)
        val eyeY = state.targetY + state.distance * sin(pitch)
        val eyeZ = state.targetZ + horizontal * cos(yaw)
        Matrix.setLookAtM(view, 0, eyeX, eyeY, eyeZ, state.targetX, state.targetY, state.targetZ, 0f, 1f, 0f)
        Matrix.multiplyMM(mvp, 0, projection, 0, view, 0)

        val buffer = vertexBuffer ?: return
        buffer.position(0)
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        val stride = FLOATS_PER_VERTEX * 4
        GLES20.glEnableVertexAttribArray(aPosition)
        GLES20.glEnableVertexAttribArray(aNormal)
        GLES20.glEnableVertexAttribArray(aColor)
        GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, stride, buffer)
        buffer.position(3)
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, buffer)
        buffer.position(6)
        GLES20.glVertexAttribPointer(aColor, 4, GLES20.GL_FLOAT, false, stride, buffer)
        buffer.position(0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertices.size / FLOATS_PER_VERTEX)
        GLES20.glDisableVertexAttribArray(aPosition)
        GLES20.glDisableVertexAttribArray(aNormal)
        GLES20.glDisableVertexAttribArray(aColor)
    }

    private fun rebuild(doc: HomeDocument, selection: String?) {
        val builder = SceneGeometry()
        val scale = doc.gridSettings.cellSizeMeters.toFloat().coerceAtLeast(0.01f)
        val roomPalette = listOf(
            floatArrayOf(.80f, .75f, .67f, 1f), floatArrayOf(.72f, .77f, .70f, 1f),
            floatArrayOf(.72f, .75f, .79f, 1f), floatArrayOf(.82f, .73f, .66f, 1f)
        )

        // The grout bed follows the exact room polygon. Each ceramic tile is clipped to
        // that same polygon, so neither the floor nor its tiles spill outside the walls.
        doc.rooms.forEachIndexed { index, room ->
            if (room.boundary.size >= 3) {
                val roomMeters = room.boundary.map { Point2(it.x * scale, it.y * scale) }
                val grout = floatArrayOf(.40f, .37f, .33f, 1f)
                builder.floorPolygon(roomMeters, .002f, grout)
                val base = roomPalette[index % roomPalette.size]
                val tileSize = doc.gridSettings.floorTileSizeMeters.toFloat().coerceIn(.15f, 1.2f).toDouble()
                FloorTiling.buildTiles(room.boundary, scale.toDouble(), tileSize).forEach { tile ->
                    val variation = if ((tile.column + tile.row) and 1 == 0) 1.0f else .94f
                    val color = floatArrayOf(
                        (base[0] * variation).coerceAtMost(1f),
                        (base[1] * variation).coerceAtMost(1f),
                        (base[2] * variation).coerceAtMost(1f), 1f
                    )
                    builder.floorPolygon(tile.polygonMeters, .018f, color)
                }
            }
        }

        // Real wall geometry with opening volumes removed from the wall mesh.
        MeshBuilder.buildWallMeshes(doc).forEach { mesh ->
            val positions = mesh.positions
            val indices = mesh.indices
            for (i in indices.indices step 3) {
                builder.triangle(
                    vertex(positions, indices[i]),
                    vertex(positions, indices[i + 1]),
                    vertex(positions, indices[i + 2]),
                    floatArrayOf(.78f, .75f, .68f, 1f)
                )
            }
        }
        doc.doors.forEach { door ->
            val wall = doc.walls.firstOrNull { it.id == door.hostWallId } ?: return@forEach
            builder.door(wall, scale, door.offsetMeters, door.width, door.height)
        }
        doc.windows.forEach { window ->
            val wall = doc.walls.firstOrNull { it.id == window.hostWallId } ?: return@forEach
            builder.window(wall, scale, window.offsetMeters, window.width, window.height, window.sillHeight)
        }

        doc.furniture.filter { it.visible }.forEach { item ->
            val cx = (item.x * scale + item.width / 2.0).toFloat()
            val cz = (item.y * scale + item.depth / 2.0).toFloat()
            if (item.id == selection) builder.selection(cx, cz, item.width.toFloat(), item.depth.toFloat(), item.rotationDegrees.toFloat())
            builder.furniture(item.type, cx, cz, item.width.toFloat(), item.depth.toFloat(), item.height.toFloat(), item.rotationDegrees.toFloat())
        }
        doc.devices.filter { it.visible }.forEach { device ->
            // Wall-mounted controls are stored in plan coordinates. Project the
            // picked point onto the nearest wall segment, then move the plate out
            // from the wall face so its body is never buried inside the wall mesh.
            val isWallControl = device.type.equals("switch", true) ||
                device.type.equals("socket", true) || device.type.equals("outlet", true) ||
                device.type.equals("power_outlet", true) || device.type == "پریز"
            val placement = if (isWallControl) wallMountedPlacement(device.x, device.y, doc.walls, scale) else null
            val x = placement?.x ?: (device.x * scale).toFloat()
            val z = placement?.z ?: (device.y * scale).toFloat()
            val wallRotation = placement?.rotation ?: 0f
            builder.device(device.type, x, z, device.z.toFloat(), device.isOn, device.brightness, device.colorArgb, wallRotation)
            if (device.id == selection) builder.deviceSelection(x, z, device.z.toFloat())
        }

        vertices = builder.finish()
        val byteBuffer = ByteBuffer.allocateDirect(vertices.size * 4).order(ByteOrder.nativeOrder())
        vertexBuffer = byteBuffer.asFloatBuffer().apply { put(vertices); position(0) }
        builtDocument = doc
        builtSelectedId = selection
    }

    private data class WallDevicePlacement(val x: Float, val z: Float, val rotation: Float)

    private fun wallMountedPlacement(
        px: Double,
        py: Double,
        walls: List<Wall>,
        cellScale: Float
    ): WallDevicePlacement? {
        val wall = walls.minByOrNull { candidate ->
            distanceToSegment(px, py, candidate.start.x, candidate.start.y, candidate.end.x, candidate.end.y)
        } ?: return null

        val dx = wall.end.x - wall.start.x
        val dy = wall.end.y - wall.start.y
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared <= 1e-9) return null
        val length = kotlin.math.sqrt(lengthSquared)
        val t = (((px - wall.start.x) * dx + (py - wall.start.y) * dy) / lengthSquared).coerceIn(0.0, 1.0)
        val projectedX = wall.start.x + dx * t
        val projectedY = wall.start.y + dy * t

        // Keep the device on the same side of the wall as the original picked point.
        val signedSide = dx * (py - projectedY) - dy * (px - projectedX)
        val side = if (signedSide < 0.0) -1.0 else 1.0
        val normalX = -dy / length
        val normalY = dx / length
        val plateHalfDepthMeters = 0.035 / 2.0
        val faceOffsetMeters = wall.thickness / 2.0 + plateHalfDepthMeters + 0.008
        val cellMeters = cellScale.coerceAtLeast(0.01f).toDouble()
        val offsetCells = faceOffsetMeters / cellMeters
        val worldX = projectedX + normalX * side * offsetCells
        val worldY = projectedY + normalY * side * offsetCells
        val baseRotation = Math.toDegrees(kotlin.math.atan2(-dy, dx)).toFloat()
        val rotation = if (side < 0.0) baseRotation + 180f else baseRotation
        return WallDevicePlacement((worldX * cellMeters).toFloat(), (worldY * cellMeters).toFloat(), rotation)
    }

    private fun distanceToSegment(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax; val dy = by - ay
        val length2 = dx * dx + dy * dy
        if (length2 <= 1e-9) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / length2).coerceIn(0.0, 1.0)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    private fun vertex(array: FloatArray, index: Int): Vec3 {
        val offset = index * 3
        return Vec3(array[offset], array[offset + 1], array[offset + 2])
    }

    private data class ProjectedPoint(val x: Float, val y: Float, val depth: Float)
    private data class PickCandidate(val id: String, val score: Float, val depth: Float)

    private fun cameraMvp(): FloatArray {
        val state = camera
        val yaw = state.yaw * PI.toFloat() / 180f
        val pitch = state.pitch * PI.toFloat() / 180f
        val horizontal = state.distance * cos(pitch)
        val eyeX = state.targetX + horizontal * sin(yaw)
        val eyeY = state.targetY + state.distance * sin(pitch)
        val eyeZ = state.targetZ + horizontal * cos(yaw)
        val p = FloatArray(16)
        val v = FloatArray(16)
        val out = FloatArray(16)
        Matrix.perspectiveM(p, 0, 42f, width.toFloat() / height.coerceAtLeast(1), .025f, 650f)
        Matrix.setLookAtM(v, 0, eyeX, eyeY, eyeZ, state.targetX, state.targetY, state.targetZ, 0f, 1f, 0f)
        Matrix.multiplyMM(out, 0, p, 0, v, 0)
        return out
    }

    private fun project(x: Float, y: Float, z: Float, mvp: FloatArray): ProjectedPoint? {
        val source = floatArrayOf(x, y, z, 1f)
        val clip = FloatArray(4)
        Matrix.multiplyMV(clip, 0, mvp, 0, source, 0)
        if (clip[3] <= .0001f) return null
        val nx = clip[0] / clip[3]
        val ny = clip[1] / clip[3]
        val nz = clip[2] / clip[3]
        if (nz < -1.2f || nz > 1.2f) return null
        return ProjectedPoint((nx + 1f) * .5f * width, (1f - ny) * .5f * height, nz)
    }

    fun screenToGround(screenX: Float, screenY: Float): Point2? {
        val state = camera
        val yaw = state.yaw * PI.toFloat() / 180f
        val pitch = state.pitch * PI.toFloat() / 180f
        val horizontal = state.distance * cos(pitch)
        val eyeX = state.targetX + horizontal * sin(yaw)
        val eyeY = state.targetY + state.distance * sin(pitch)
        val eyeZ = state.targetZ + horizontal * cos(yaw)
        val forward = Vec3(state.targetX - eyeX, state.targetY - eyeY, state.targetZ - eyeZ).normalized()
        val worldUp = Vec3(0f, 1f, 0f)
        val right = forward.cross(worldUp).normalized()
        val up = right.cross(forward).normalized()
        val ndcX = (2f * screenX / width.coerceAtLeast(1)) - 1f
        val ndcY = 1f - (2f * screenY / height.coerceAtLeast(1))
        val tangent = kotlin.math.tan(Math.toRadians(21.0)).toFloat()
        val aspect = width.toFloat() / height.coerceAtLeast(1)
        val direction = Vec3(
            forward.x + right.x * ndcX * tangent * aspect + up.x * ndcY * tangent,
            forward.y + right.y * ndcX * tangent * aspect + up.y * ndcY * tangent,
            forward.z + right.z * ndcX * tangent * aspect + up.z * ndcY * tangent
        ).normalized()
        if (direction.y >= -1e-5f) return null
        val distance = -eyeY / direction.y
        if (distance <= 0f || distance > state.distance * 12f) return null
        return Point2((eyeX + direction.x * distance).toDouble(), (eyeZ + direction.z * distance).toDouble())
    }

    fun furnitureCenter(id: String): Point2? {
        val doc = document ?: return null
        val item = doc.furniture.firstOrNull { it.id == id } ?: return null
        val cell = doc.gridSettings.cellSizeMeters
        return Point2(item.x * cell + item.width / 2.0, item.y * cell + item.depth / 2.0)
    }

    fun pickFurniture(screenX: Float, screenY: Float): String? {
        val doc = document ?: return null
        val cell = doc.gridSettings.cellSizeMeters.toFloat().coerceAtLeast(.01f)
        val mvp = cameraMvp()
        return doc.furniture.asSequence().filter { it.visible }.mapNotNull { item ->
            furnitureHit(item, cell, screenX, screenY, mvp)
        }.minByOrNull { it.score }?.id
    }

    fun pickEntity(screenX: Float, screenY: Float): String? {
        val doc = document ?: return null
        val cell = doc.gridSettings.cellSizeMeters.toFloat().coerceAtLeast(.01f)
        val mvp = cameraMvp()
        val candidates = ArrayList<PickCandidate>()
        doc.furniture.filter { it.visible }.forEach { item ->
            furnitureHit(item, cell, screenX, screenY, mvp)?.let(candidates::add)
        }
        doc.devices.filter { it.visible }.forEach { device ->
            val p = project((device.x * cell).toFloat(), device.z.toFloat(), (device.y * cell).toFloat(), mvp) ?: return@forEach
            val distance = hypot(screenX - p.x, screenY - p.y)
            if (distance <= 28f) candidates += PickCandidate(device.id, distance / 28f, p.depth)
        }
        doc.doors.forEach { door ->
            val wall = doc.walls.firstOrNull { it.id == door.hostWallId } ?: return@forEach
            val dx = wall.end.x - wall.start.x
            val dy = wall.end.y - wall.start.y
            val length = hypot(dx, dy).coerceAtLeast(.001)
            val t = (door.offsetMeters + door.width / 2.0) / (length * cell.toDouble())
            val x = (wall.start.x + dx * t) * cell
            val z = (wall.start.y + dy * t) * cell
            val p = project(x.toFloat(), (door.height * .52).toFloat(), z.toFloat(), mvp) ?: return@forEach
            val distance = hypot(screenX - p.x, screenY - p.y)
            if (distance <= 30f) candidates += PickCandidate(door.id, distance / 30f, p.depth)
        }
        doc.windows.forEach { window ->
            val wall = doc.walls.firstOrNull { it.id == window.hostWallId } ?: return@forEach
            val dx = wall.end.x - wall.start.x
            val dy = wall.end.y - wall.start.y
            val length = hypot(dx, dy).coerceAtLeast(.001)
            val t = (window.offsetMeters + window.width / 2.0) / (length * cell)
            val x = (wall.start.x + dx * t) * cell
            val z = (wall.start.y + dy * t) * cell
            val p = project(x.toFloat(), (window.sillHeight + window.height / 2.0).toFloat(), z.toFloat(), mvp) ?: return@forEach
            val distance = hypot(screenX - p.x, screenY - p.y)
            if (distance <= 34f) candidates += PickCandidate(window.id, distance / 34f, p.depth)
        }
        doc.walls.forEach { wall ->
            val start = project(wall.start.x.toFloat() * cell, (wall.height / 2.0).toFloat(), wall.start.y.toFloat() * cell, mvp) ?: return@forEach
            val end = project(wall.end.x.toFloat() * cell, (wall.height / 2.0).toFloat(), wall.end.y.toFloat() * cell, mvp) ?: return@forEach
            val distance = pointToScreenSegment(screenX, screenY, start.x, start.y, end.x, end.y)
            if (distance <= 14f) candidates += PickCandidate(wall.id, distance / 14f, (start.depth + end.depth) / 2f)
        }
        candidates.minWithOrNull(compareBy<PickCandidate> { it.score }.thenBy { it.depth })?.let { return it.id }

        val ground = screenToGround(screenX, screenY) ?: return null
        val gx = ground.x / cell
        val gy = ground.y / cell
        return doc.rooms.firstOrNull { room -> pointInPolygon(gx, gy, room.boundary) }?.id
    }

    private fun furnitureHit(
        item: Furniture,
        cell: Float,
        screenX: Float,
        screenY: Float,
        mvp: FloatArray
    ): PickCandidate? {
        val cx = item.x.toFloat() * cell + item.width.toFloat() / 2f
        val cz = item.y.toFloat() * cell + item.depth.toFloat() / 2f
        val angle = item.rotationDegrees * PI.toFloat() / 180f
        val ux = cos(angle); val uz = -sin(angle)
        val vx = sin(angle); val vz = cos(angle)
        val hw = item.width.toFloat() / 2f
        val hd = item.depth.toFloat() / 2f
        val projected = ArrayList<ProjectedPoint>(8)
        for (sx in listOf(-1f, 1f)) for (sz in listOf(-1f, 1f)) {
            val x = cx + sx * hw * ux + sz * hd * vx
            val z = cz + sx * hw * uz + sz * hd * vz
            project(x.toFloat(), .025f, z.toFloat(), mvp)?.let(projected::add)
            project(x.toFloat(), item.height.toFloat().coerceAtLeast(.25f), z.toFloat(), mvp)?.let(projected::add)
        }
        if (projected.size < 4) return null
        val minX = projected.minOf { it.x } - 13f
        val maxX = projected.maxOf { it.x } + 13f
        val minY = projected.minOf { it.y } - 13f
        val maxY = projected.maxOf { it.y } + 13f
        if (screenX !in minX..maxX || screenY !in minY..maxY) return null
        val center = project(cx, (item.height.toFloat() * .52f).coerceAtLeast(.15f), cz, mvp) ?: return null
        val rx = ((maxX - minX) / 2f).coerceAtLeast(16f)
        val ry = ((maxY - minY) / 2f).coerceAtLeast(16f)
        val score = hypot((screenX - center.x) / rx, (screenY - center.y) / ry)
        return PickCandidate(item.id, score, center.depth)
    }

    private fun pointToScreenSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val length2 = dx * dx + dy * dy
        if (length2 <= .001f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / length2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    private fun pointInPolygon(x: Double, y: Double, boundary: List<Point2>): Boolean {
        if (boundary.size < 3) return false
        var inside = false
        var j = boundary.lastIndex
        for (i in boundary.indices) {
            val a = boundary[i]
            val b = boundary[j]
            if ((a.y > y) != (b.y > y)) {
                val crossX = (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x
                if (x < crossX) inside = !inside
            }
            j = i
        }
        return inside
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        return GLES20.glCreateProgram().also { id ->
            GLES20.glAttachShader(id, vertexShader)
            GLES20.glAttachShader(id, fragmentShader)
            GLES20.glLinkProgram(id)
            val status = IntArray(1)
            GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) throw IllegalStateException("OpenGL link failed: ${GLES20.glGetProgramInfoLog(id)}")
            GLES20.glDeleteShader(vertexShader)
            GLES20.glDeleteShader(fragmentShader)
        }
    }

    private fun compileShader(type: Int, source: String): Int = GLES20.glCreateShader(type).also { id ->
        GLES20.glShaderSource(id, source)
        GLES20.glCompileShader(id)
        val status = IntArray(1)
        GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) throw IllegalStateException("OpenGL shader failed: ${GLES20.glGetShaderInfoLog(id)}")
    }

    companion object {
        private const val FLOATS_PER_VERTEX = 10
        private const val VERTEX_SHADER = """
            uniform mat4 uMvp;
            attribute vec3 aPosition;
            attribute vec3 aNormal;
            attribute vec4 aColor;
            varying vec3 vNormal;
            varying vec4 vColor;
            void main() {
                gl_Position = uMvp * vec4(aPosition, 1.0);
                vNormal = aNormal;
                vColor = aColor;
            }
        """
        private const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec3 vNormal;
            varying vec4 vColor;
            void main() {
                vec3 lightDirection = normalize(vec3(0.35, 0.82, 0.44));
                float diffuse = max(dot(normalize(vNormal), lightDirection), 0.0);
                float illumination = 0.48 + 0.52 * diffuse;
                gl_FragColor = vec4(vColor.rgb * illumination, vColor.a);
            }
        """
    }
}

private data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    fun cross(other: Vec3) = Vec3(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)
    fun dot(other: Vec3) = x * other.x + y * other.y + z * other.z
    fun normalized(): Vec3 {
        val length = sqrt(x * x + y * y + z * z).coerceAtLeast(0.00001f)
        return Vec3(x / length, y / length, z / length)
    }
}

private class SceneGeometry {
    private val data = ArrayList<Float>(120_000)

    fun triangle(a: Vec3, b: Vec3, c: Vec3, color: FloatArray) {
        val normal = (b - a).cross(c - a).normalized()
        put(a, normal, color); put(b, normal, color); put(c, normal, color)
    }

    private fun put(p: Vec3, n: Vec3, c: FloatArray) {
        data.add(p.x); data.add(p.y); data.add(p.z)
        data.add(n.x); data.add(n.y); data.add(n.z)
        data.add(c[0]); data.add(c[1]); data.add(c[2]); data.add(c.getOrElse(3) { 1f })
    }

    fun floor(x0: Float, x1: Float, z0: Float, z1: Float, y: Float, color: FloatArray) {
        val a = Vec3(x0, y, z0); val b = Vec3(x1, y, z0); val c = Vec3(x1, y, z1); val d = Vec3(x0, y, z1)
        triangle(a, c, b, color); triangle(a, d, c, color)
    }

    fun floorPolygon(points: List<Point2>, y: Float, color: FloatArray) {
        FloorTiling.triangulate(points).forEach { triangle2 ->
            triangle(
                Vec3(triangle2.a.x.toFloat(), y, triangle2.a.y.toFloat()),
                Vec3(triangle2.c.x.toFloat(), y, triangle2.c.y.toFloat()),
                Vec3(triangle2.b.x.toFloat(), y, triangle2.b.y.toFloat()),
                color
            )
        }
    }

    fun selection(cx: Float, cz: Float, width: Float, depth: Float, rotation: Float) {
        val marker = floatArrayOf(.96f, .55f, .12f, 1f)
        val edge = .022f
        val front = localPosition(cx, cz, 0f, -depth / 2f - .035f, rotation)
        val back = localPosition(cx, cz, 0f, depth / 2f + .035f, rotation)
        val left = localPosition(cx, cz, -width / 2f - .035f, 0f, rotation)
        val right = localPosition(cx, cz, width / 2f + .035f, 0f, rotation)
        box(front.first, .027f, front.second, width + .09f, .018f, edge, rotation, marker)
        box(back.first, .027f, back.second, width + .09f, .018f, edge, rotation, marker)
        box(left.first, .027f, left.second, edge, .018f, depth + .09f, rotation, marker)
        box(right.first, .027f, right.second, edge, .018f, depth + .09f, rotation, marker)
    }

    fun deviceSelection(x: Float, z: Float, height: Float) {
        val marker = floatArrayOf(.98f, .48f, .12f, 1f)
        box(x, height - .12f, z, .30f, .018f, .30f, 0f, marker)
    }

    fun box(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, rotation: Float, color: FloatArray) {
        val angle = rotation * PI.toFloat() / 180f
        val co = cos(angle); val si = sin(angle)
        fun v(x: Float, y: Float, z: Float): Vec3 = Vec3(cx + x * co + z * si, cy + y, cz - x * si + z * co)
        val x = sx / 2f; val y = sy / 2f; val z = sz / 2f
        val p000 = v(-x, -y, -z); val p100 = v(x, -y, -z); val p110 = v(x, y, -z); val p010 = v(-x, y, -z)
        val p001 = v(-x, -y, z); val p101 = v(x, -y, z); val p111 = v(x, y, z); val p011 = v(-x, y, z)
        quad(p000, p100, p110, p010, color)
        quad(p101, p001, p011, p111, color)
        quad(p001, p000, p010, p011, shade(color, 0.88f))
        quad(p100, p101, p111, p110, shade(color, 0.82f))
        quad(p010, p110, p111, p011, shade(color, 1.10f))
        quad(p001, p101, p100, p000, shade(color, 0.70f))
    }

    /** Rounded, subdivided cuboid mesh used for upholstered and padded furniture surfaces. */
    private fun roundedBox(
        cx: Float, cy: Float, cz: Float,
        width: Float, height: Float, depth: Float,
        rotation: Float, requestedRadius: Float, color: FloatArray
    ) {
        val hx = width.coerceAtLeast(.02f) / 2f
        val hy = height.coerceAtLeast(.02f) / 2f
        val hz = depth.coerceAtLeast(.02f) / 2f
        val radius = requestedRadius.coerceAtLeast(.001f).coerceAtMost(minOf(hx, hy, hz) * .48f)
        val co = cos(rotation * PI.toFloat() / 180f)
        val si = sin(rotation * PI.toFloat() / 180f)
        val steps = 5

        fun mapPoint(x: Float, y: Float, z: Float): Vec3 {
            val qx = x.coerceIn(-hx + radius, hx - radius)
            val qy = y.coerceIn(-hy + radius, hy - radius)
            val qz = z.coerceIn(-hz + radius, hz - radius)
            val dx = x - qx; val dy = y - qy; val dz = z - qz
            val length = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(.00001f)
            val px = qx + dx / length * radius
            val py = qy + dy / length * radius
            val pz = qz + dz / length * radius
            return Vec3(cx + px * co + pz * si, cy + py, cz - px * si + pz * co)
        }

        for (axis in 0..2) for (sign in listOf(-1f, 1f)) {
            val uHalf = if (axis == 0) hy else hx
            val vHalf = if (axis == 2) hy else hz
            fun point(u: Float, v: Float): Vec3 = when (axis) {
                0 -> mapPoint(sign * hx, u, v)
                1 -> mapPoint(u, sign * hy, v)
                else -> mapPoint(u, v, sign * hz)
            }
            val normalLocal = when (axis) {
                0 -> Vec3(sign, 0f, 0f)
                1 -> Vec3(0f, sign, 0f)
                else -> Vec3(0f, 0f, sign)
            }
            val normalWorld = Vec3(normalLocal.x * co + normalLocal.z * si, normalLocal.y,
                -normalLocal.x * si + normalLocal.z * co)
            for (i in 0 until steps) for (j in 0 until steps) {
                val u0 = -uHalf + 2f * uHalf * i / steps
                val u1 = -uHalf + 2f * uHalf * (i + 1) / steps
                val v0 = -vHalf + 2f * vHalf * j / steps
                val v1 = -vHalf + 2f * vHalf * (j + 1) / steps
                val a = point(u0, v0); val b = point(u1, v0)
                val c = point(u1, v1); val d = point(u0, v1)
                quadFacing(a, b, c, d, normalWorld, color)
            }
        }
    }

    private fun quadFacing(a: Vec3, b: Vec3, c: Vec3, d: Vec3, expected: Vec3, color: FloatArray) {
        val cross = (b - a).cross(c - a)
        if (cross.dot(expected) >= 0f) {
            triangle(a, b, c, color); triangle(a, c, d, color)
        } else {
            triangle(a, c, b, color); triangle(a, d, c, color)
        }
    }

    private fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, color: FloatArray) {
        triangle(a, b, c, color); triangle(a, c, d, color)
    }

    private fun shade(color: FloatArray, factor: Float) = floatArrayOf(
        (color[0] * factor).coerceAtMost(1f), (color[1] * factor).coerceAtMost(1f), (color[2] * factor).coerceAtMost(1f), color.getOrElse(3) { 1f }
    )

    private fun orientedBox(cx: Float, cy: Float, cz: Float, width: Float, height: Float, depth: Float, ux: Float, uz: Float, color: FloatArray) {
        val vx = -uz; val vz = ux
        fun p(u: Float, y: Float, v: Float): Vec3 = Vec3(cx + ux * u + vx * v, cy + y, cz + uz * u + vz * v)
        val u = width / 2f; val y = height / 2f; val v = depth / 2f
        val a = p(-u, -y, -v); val b = p(u, -y, -v); val c = p(u, y, -v); val d = p(-u, y, -v)
        val e = p(-u, -y, v); val f = p(u, -y, v); val g = p(u, y, v); val h = p(-u, y, v)
        quad(a, b, c, d, color); quad(f, e, h, g, color)
        quad(e, a, d, h, shade(color, .88f)); quad(b, f, g, c, shade(color, .82f))
        quad(d, c, g, h, shade(color, 1.08f)); quad(e, f, b, a, shade(color, .72f))
    }

    fun door(wall: Wall, cellScale: Float, offset: Double, width: Double, height: Double) {
        val sx = (wall.end.x - wall.start.x).toFloat() * cellScale
        val sz = (wall.end.y - wall.start.y).toFloat() * cellScale
        val length = sqrt(sx * sx + sz * sz).coerceAtLeast(.001f)
        val ux = sx / length; val uz = sz / length
        val cx = wall.start.x.toFloat() * cellScale + ux * (offset + width / 2.0).toFloat()
        val cz = wall.start.y.toFloat() * cellScale + uz * (offset + width / 2.0).toFloat()
        val thick = wall.thickness.toFloat() + .03f
        orientedBox(cx, height.toFloat() / 2f, cz, width.toFloat(), height.toFloat(), thick, ux, uz, floatArrayOf(.43f, .25f, .14f, 1f))
        orientedBox(cx - ux * width.toFloat() / 2f, height.toFloat() / 2f, cz - uz * width.toFloat() / 2f, .055f, height.toFloat(), thick * 1.45f, ux, uz, floatArrayOf(.78f, .68f, .53f, 1f))
        orientedBox(cx + ux * width.toFloat() / 2f, height.toFloat() / 2f, cz + uz * width.toFloat() / 2f, .055f, height.toFloat(), thick * 1.45f, ux, uz, floatArrayOf(.78f, .68f, .53f, 1f))
        orientedBox(cx, height.toFloat() + .025f, cz, width.toFloat() + .05f, .05f, thick * 1.45f, ux, uz, floatArrayOf(.78f, .68f, .53f, 1f))
        // Small brass handle.
        orientedBox(cx + ux * width.toFloat() * .32f, .98f, cz + uz * width.toFloat() * .32f, .035f, .12f, .035f, 1f, 0f, floatArrayOf(.82f, .67f, .30f, 1f))
    }

    fun window(wall: Wall, cellScale: Float, offset: Double, width: Double, height: Double, sill: Double) {
        val sx = (wall.end.x - wall.start.x).toFloat() * cellScale
        val sz = (wall.end.y - wall.start.y).toFloat() * cellScale
        val length = sqrt(sx * sx + sz * sz).coerceAtLeast(.001f)
        val ux = sx / length; val uz = sz / length
        val cx = wall.start.x.toFloat() * cellScale + ux * (offset + width / 2.0).toFloat()
        val cz = wall.start.y.toFloat() * cellScale + uz * (offset + width / 2.0).toFloat()
        val thick = wall.thickness.toFloat() + .025f
        orientedBox(cx, sill.toFloat() + height.toFloat() / 2f, cz, width.toFloat() - .08f, height.toFloat() - .08f, .018f, ux, uz, floatArrayOf(.34f, .64f, .77f, .62f))
        val frame = floatArrayOf(.88f, .86f, .78f, 1f)
        orientedBox(cx, sill.toFloat() - .035f, cz, width.toFloat() + .02f, .07f, thick, ux, uz, frame)
        orientedBox(cx, (sill + height).toFloat() + .035f, cz, width.toFloat() + .02f, .07f, thick, ux, uz, frame)
        orientedBox(cx - ux * width.toFloat() / 2f, sill.toFloat() + height.toFloat() / 2f, cz - uz * width.toFloat() / 2f, .07f, height.toFloat(), thick, ux, uz, frame)
        orientedBox(cx + ux * width.toFloat() / 2f, sill.toFloat() + height.toFloat() / 2f, cz + uz * width.toFloat() / 2f, .07f, height.toFloat(), thick, ux, uz, frame)
        orientedBox(cx, sill.toFloat() + height.toFloat() / 2f, cz, .035f, height.toFloat(), thick, ux, uz, frame)
    }

    private fun localPosition(cx: Float, cz: Float, localX: Float, localZ: Float, rotation: Float): Pair<Float, Float> {
        val angle = rotation * PI.toFloat() / 180f
        return (cx + localX * cos(angle) + localZ * sin(angle)) to
            (cz - localX * sin(angle) + localZ * cos(angle))
    }

    private fun roundedAt(
        cx: Float, cz: Float, localX: Float, y: Float, localZ: Float,
        width: Float, height: Float, depth: Float, rotation: Float,
        radius: Float, color: FloatArray
    ) {
        val (x, z) = localPosition(cx, cz, localX, localZ, rotation)
        roundedBox(x, y, z, width, height, depth, rotation, radius, color)
    }

    fun furniture(type: String, cx: Float, cz: Float, width: Float, depth: Float, height: Float, rotation: Float) {
        val wood = floatArrayOf(.42f, .27f, .17f, 1f)
        val lightWood = floatArrayOf(.68f, .48f, .31f, 1f)
        when (type.lowercase()) {
            "sofa" -> {
                val body = floatArrayOf(.36f, .43f, .51f, 1f)
                val upholstery = floatArrayOf(.55f, .62f, .70f, 1f)
                val cushion = floatArrayOf(.68f, .73f, .78f, 1f)
                val h = height.coerceAtLeast(.62f)
                val arm = (width * .105f).coerceIn(.12f, .22f)
                val seatWidth = (width - arm * 2.15f).coerceAtLeast(.35f)
                // Low upholstered plinth and four short feet.
                roundedBox(cx, .22f, cz, width * .91f, .30f, depth * .92f, rotation, .07f, body)
                for (sx in listOf(-1f, 1f)) for (sz in listOf(-1f, 1f)) {
                    roundedAt(cx, cz, sx * (width * .39f), .075f, sz * (depth * .37f), .09f, .15f, .09f, rotation, .025f, wood)
                }
                // Deep seat cushions, with individual seams and softly rounded corners.
                val count = if (width > 1.35f) 3 else 2
                val cushionWidth = seatWidth / count - .025f
                for (i in 0 until count) {
                    val localX = -seatWidth / 2f + cushionWidth / 2f + i * (cushionWidth + .025f)
                    roundedAt(cx, cz, localX, .405f, depth * .09f, cushionWidth, .17f, depth * .62f, rotation, .075f, upholstery)
                    roundedAt(cx, cz, localX, .493f, depth * .115f, cushionWidth * .95f, .018f, depth * .56f, rotation, .009f, cushion)
                }
                // Thick back rail, upright back cushions and padded arms.
                roundedAt(cx, cz, 0f, h * .62f, -depth * .37f, width * .88f, h * .72f, depth * .22f, rotation, .09f, body)
                for (i in 0 until count) {
                    val localX = -seatWidth / 2f + (i + .5f) * seatWidth / count
                    roundedAt(cx, cz, localX, h * .68f, -depth * .34f, cushionWidth * .96f, h * .48f, depth * .15f, rotation, .07f, upholstery)
                }
                for (sx in listOf(-1f, 1f)) {
                    roundedAt(cx, cz, sx * (width / 2f - arm / 2f), h * .51f, depth * .015f,
                        arm, h * .62f, depth * .91f, rotation, .075f, body)
                    roundedAt(cx, cz, sx * (width / 2f - arm / 2f), h * .84f, depth * .015f,
                        arm * .96f, .06f, depth * .78f, rotation, .025f, cushion)
                }
            }
            "bed" -> {
                val frame = floatArrayOf(.43f, .29f, .20f, 1f)
                val mattress = floatArrayOf(.88f, .86f, .81f, 1f)
                val linen = floatArrayOf(.72f, .79f, .85f, 1f)
                val h = height.coerceAtLeast(.68f)
                roundedBox(cx, .19f, cz, width * .98f, .28f, depth * .98f, rotation, .055f, frame)
                for (sx in listOf(-1f, 1f)) for (sz in listOf(-1f, 1f)) {
                    roundedAt(cx, cz, sx * (width * .43f), .09f, sz * (depth * .43f), .075f, .17f, .075f, rotation, .02f, wood)
                }
                // Mattress and duvet are separate volumes, not a single rectangular block.
                roundedBox(cx, .365f, cz, width * .94f, .22f, depth * .92f, rotation, .09f, mattress)
                roundedAt(cx, cz, 0f, .485f, depth * .04f, width * .88f, .045f, depth * .73f, rotation, .07f, linen)
                // Two pillows at the head of the bed.
                for (sx in listOf(-1f, 1f)) {
                    roundedAt(cx, cz, sx * width * .22f, .53f, -depth * .31f,
                        width * .38f, .105f, depth * .21f, rotation, .055f, floatArrayOf(.94f, .93f, .89f, 1f))
                }
                // Folded blanket at the foot and padded headboard.
                roundedAt(cx, cz, 0f, .515f, depth * .28f, width * .90f, .055f, depth * .25f, rotation, .025f, floatArrayOf(.48f, .58f, .67f, 1f))
                roundedAt(cx, cz, 0f, h * .48f, -depth * .48f, width * 1.02f, h * .96f, .11f, rotation, .055f, frame)
            }
            "table" -> {
                val leg = .065f.coerceAtMost(width * .08f).coerceAtLeast(.035f)
                for (sx in listOf(-1f, 1f)) for (sz in listOf(-1f, 1f)) {
                    roundedAt(cx, cz, sx * (width / 2f - leg), height * .38f, sz * (depth / 2f - leg),
                        leg, height * .76f, leg, rotation, .018f, wood)
                }
                roundedBox(cx, height * .79f, cz, width, .095f, depth, rotation, .035f, lightWood)
            }
            "chair" -> {
                val frame = wood
                roundedAt(cx, cz, 0f, .45f, depth * .04f, width * .88f, .12f, depth * .86f, rotation, .035f, frame)
                roundedAt(cx, cz, 0f, .525f, depth * .04f, width * .82f, .08f, depth * .80f, rotation, .04f, floatArrayOf(.64f, .55f, .45f, 1f))
                for (sx in listOf(-1f, 1f)) for (sz in listOf(-1f, 1f)) {
                    roundedAt(cx, cz, sx * width * .38f, .22f, sz * depth * .36f, .055f, .44f, .055f, rotation, .015f, frame)
                }
                roundedAt(cx, cz, 0f, .83f, -depth * .40f, width * .90f, .66f, .10f, rotation, .045f, frame)
                roundedAt(cx, cz, 0f, .84f, -depth * .34f, width * .76f, .48f, .045f, rotation, .035f, floatArrayOf(.61f, .55f, .47f, 1f))
            }
            "wardrobe" -> {
                roundedBox(cx, height / 2f, cz, width, height, depth, rotation, .035f, floatArrayOf(.61f, .45f, .32f, 1f))
                val frontZ = depth / 2f + .012f
                for (sx in listOf(-1f, 1f)) {
                    roundedAt(cx, cz, sx * width * .245f, height * .51f, frontZ,
                        width * .475f, height * .93f, .018f, rotation, .015f, lightWood)
                    roundedAt(cx, cz, sx * width * .12f, height * .50f, frontZ + .018f,
                        .018f, .08f, .025f, rotation, .008f, floatArrayOf(.82f, .70f, .49f, 1f))
                }
            }
            "cabinet" -> {
                roundedBox(cx, height / 2f, cz, width, height, depth, rotation, .035f, floatArrayOf(.75f, .73f, .67f, 1f))
                roundedBox(cx, height + .025f, cz, width + .035f, .05f, depth + .035f, rotation, .018f, floatArrayOf(.39f, .34f, .28f, 1f))
                val doorWidth = width * .46f
                for (sx in listOf(-1f, 1f)) {
                    roundedAt(cx, cz, sx * width * .25f, height * .51f, depth / 2f + .014f,
                        doorWidth, height * .90f, .018f, rotation, .012f, floatArrayOf(.88f, .86f, .80f, 1f))
                    roundedAt(cx, cz, sx * width * .06f, height * .52f, depth / 2f + .03f,
                        .018f, .09f, .018f, rotation, .007f, wood)
                }
            }
            "shelf" -> {
                for (sx in listOf(-1f, 1f)) {
                    roundedAt(cx, cz, sx * width * .46f, height / 2f, 0f, .055f, height, depth, rotation, .015f, wood)
                }
                for (i in 0..4) {
                    roundedBox(cx, height * (i + .5f) / 5f, cz, width, .045f, depth, rotation, .012f, lightWood)
                }
            }
            else -> roundedBox(cx, height / 2f, cz, width, height, depth, rotation, .035f, floatArrayOf(.58f, .50f, .40f, 1f))
        }
    }

    fun device(type: String, x: Float, z: Float, height: Float, on: Boolean, brightness: Float, argb: Long, rotation: Float = 0f) {
        when (type.lowercase()) {
            "ceiling_light", "light", "lamp" -> {
                box(x, height + .09f, z, .045f, .18f, .045f, 0f, floatArrayOf(.43f, .44f, .46f, 1f))
                val color = if (on) {
                    val r = ((argb shr 16) and 0xFF).toFloat() / 255f
                    val g = ((argb shr 8) and 0xFF).toFloat() / 255f
                    val b = (argb and 0xFF).toFloat() / 255f
                    floatArrayOf((r * .45f + .55f) * brightness, (g * .45f + .48f) * brightness, (b * .45f + .30f) * brightness, 1f)
                } else floatArrayOf(.53f, .55f, .58f, 1f)
                sphere(x, height, z, .16f, color)
            }
            "switch" -> {
                val plate = floatArrayOf(.91f, .90f, .86f, 1f)
                val rocker = if (on) floatArrayOf(.24f, .63f, .46f, 1f) else floatArrayOf(.48f, .49f, .50f, 1f)
                roundedBox(x, height, z, .14f, .21f, .035f, rotation, .018f, plate)
                roundedBox(x, height, z + .020f, .064f, .105f, .012f, rotation, .012f, rocker)
                val screwColor = floatArrayOf(.43f, .43f, .42f, 1f)
                val screwA = localPosition(x, z, 0f, -.078f, rotation)
                val screwB = localPosition(x, z, 0f, .078f, rotation)
                sphere(screwA.first, height, screwA.second, .006f, screwColor)
                sphere(screwB.first, height, screwB.second, .006f, screwColor)
            }
            "socket", "outlet", "power_outlet", "پریز" -> {
                roundedBox(x, height, z, .15f, .19f, .035f, rotation, .018f, floatArrayOf(.93f, .92f, .88f, 1f))
                val face = localPosition(x, z, 0f, .020f, rotation)
                val dark = floatArrayOf(.25f, .27f, .29f, 1f)
                sphere(face.first - .025f, height, face.second, .009f, dark)
                sphere(face.first + .025f, height, face.second, .009f, dark)
                roundedBox(face.first, height - .035f, face.second, .055f, .018f, .009f, rotation, .006f, floatArrayOf(.62f, .62f, .60f, 1f))
            }
            "motion_sensor", "sensor" -> {
                roundedBox(x, height, z, .13f, .10f, .045f, rotation, .025f, floatArrayOf(.91f, .92f, .90f, 1f))
                sphere(x, height, z + .028f, .043f, if (on) floatArrayOf(.25f, .82f, .56f, 1f) else floatArrayOf(.69f, .76f, .79f, 1f))
                sphere(x, height, z + .065f, .012f, floatArrayOf(.24f, .29f, .32f, 1f))
            }
            else -> {
                roundedBox(x, height, z, .16f, .10f, .12f, rotation, .018f, floatArrayOf(.35f, .65f, .70f, 1f))
                sphere(x, height + .08f, z, .055f, if (on) floatArrayOf(.25f, .82f, .54f, 1f) else floatArrayOf(.38f, .42f, .46f, 1f))
            }
        }
    }

    private fun sphere(cx: Float, cy: Float, cz: Float, radius: Float, color: FloatArray) {
        val rings = 10
        val segments = 14
        for (i in 0 until rings) {
            val p0 = -PI / 2.0 + PI * i / rings
            val p1 = -PI / 2.0 + PI * (i + 1) / rings
            for (j in 0 until segments) {
                val t0 = 2.0 * PI * j / segments
                val t1 = 2.0 * PI * (j + 1) / segments
                fun point(p: Double, t: Double) = Vec3(cx + radius * (cos(p) * cos(t)).toFloat(), cy + radius * sin(p).toFloat(), cz + radius * (cos(p) * sin(t)).toFloat())
                val a = point(p0, t0); val b = point(p1, t0); val c = point(p1, t1); val d = point(p0, t1)
                triangle(a, b, c, color); triangle(a, c, d, color)
            }
        }
    }

    fun finish(): FloatArray = data.toFloatArray()
}
