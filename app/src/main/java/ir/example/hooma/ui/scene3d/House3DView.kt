package ir.example.hooma.ui.scene3d

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import ir.example.hooma.domain.geometry.MeshBuilder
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
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** An actual OpenGL ES 2.0 perspective viewport. One finger orbits; two fingers pan and pinch. */
class House3DView(context: Context) : GLSurfaceView(context) {
    private val scene = HouseRenderer()
    private var lastX = 0f
    private var lastY = 0f
    private var lastDistance = 0f
    private var lastMidX = 0f
    private var lastMidY = 0f

    init {
        setEGLContextClientVersion(2)
        setRenderer(scene)
        renderMode = RENDERMODE_CONTINUOUSLY
        preserveEGLContextOnPause = true
        isFocusable = true
    }

    fun submit(document: HomeDocument) {
        scene.submit(document)
        requestRender()
    }

    fun resetCamera() {
        scene.resetCamera()
        requestRender()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                if (event.pointerCount >= 2) {
                    lastDistance = pointerDistance(event)
                    lastMidX = (event.getX(0) + event.getX(1)) / 2f
                    lastMidY = (event.getY(0) + event.getY(1)) / 2f
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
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
                    scene.orbit(dx, dy, height.coerceAtLeast(1))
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
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount >= 2) {
                    val remaining = if (event.actionIndex == 0) 1 else 0
                    lastX = event.getX(remaining)
                    lastY = event.getY(remaining)
                }
                lastDistance = 0f
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                performClick()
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
    val pitch: Float = 38f,
    val distance: Float = 10.5f,
    val targetX: Float = 2.75f,
    val targetY: Float = 0f,
    val targetZ: Float = 2.65f
)

private class HouseRenderer : GLSurfaceView.Renderer {
    @Volatile private var document: HomeDocument? = null
    @Volatile private var camera = CameraState()
    private var builtDocument: HomeDocument? = null
    private var vertices: FloatArray = floatArrayOf()
    private var vertexBuffer: FloatBuffer? = null
    private var program = 0
    private var aPosition = 0
    private var aNormal = 0
    private var aColor = 0
    private var uMvp = 0
    private var width = 1
    private var height = 1
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)

    fun submit(value: HomeDocument) { document = value }

    fun resetCamera() {
        val doc = document
        if (doc == null) camera = CameraState()
        else {
            val scale = doc.gridSettings.cellSizeMeters.toFloat()
            camera = CameraState(targetX = doc.gridSettings.columns * scale / 2f, targetZ = doc.gridSettings.rows * scale / 2f)
        }
    }

    fun orbit(dx: Float, dy: Float, viewportHeight: Int) {
        val old = camera
        camera = old.copy(
            yaw = (old.yaw + dx * 0.42f) % 360f,
            pitch = (old.pitch - dy * 0.34f).coerceIn(7f, 88f)
        )
    }

    fun pinch(scale: Float) {
        val old = camera
        camera = old.copy(distance = (old.distance * scale).coerceIn(2.4f, 45f))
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
        Matrix.perspectiveM(projection, 0, 42f, width.toFloat() / height, 0.05f, 100f)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val doc = document ?: return
        if (builtDocument !== doc) rebuild(doc)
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

    private fun rebuild(doc: HomeDocument) {
        val builder = SceneGeometry()
        val scale = doc.gridSettings.cellSizeMeters.toFloat().coerceAtLeast(0.01f)
        val maxX = doc.gridSettings.columns * scale
        val maxZ = doc.gridSettings.rows * scale
        builder.floor(0f, maxX, 0f, maxZ, 0f, floatArrayOf(0.79f, 0.78f, 0.73f, 1f))
        val roomColors = listOf(
            floatArrayOf(0.88f, 0.83f, 0.74f, 1f), floatArrayOf(0.79f, 0.83f, 0.78f, 1f),
            floatArrayOf(0.83f, 0.84f, 0.86f, 1f), floatArrayOf(0.87f, 0.81f, 0.76f, 1f)
        )
        doc.rooms.forEachIndexed { index, room ->
            val points = room.boundary
            if (points.size >= 3) {
                val transformed = points.map { Vec3((it.x * scale).toFloat(), 0.012f, (it.y * scale).toFloat()) }
                for (i in 1 until transformed.lastIndex) builder.triangle(transformed[0], transformed[i + 1], transformed[i], roomColors[index % roomColors.size])
            }
        }
        // Subtle 1-meter construction guides on the base plane.
        for (x in 0..doc.gridSettings.columns step 4) {
            val wx = x * scale
            builder.box(wx, 0.018f, maxZ / 2f, 0.008f, 0.003f, maxZ, 0f, floatArrayOf(0.68f, 0.68f, 0.64f, 0.55f))
        }
        for (z in 0..doc.gridSettings.rows step 4) {
            val wz = z * scale
            builder.box(maxX / 2f, 0.018f, wz, maxX, 0.003f, 0.008f, 0f, floatArrayOf(0.68f, 0.68f, 0.64f, 0.55f))
        }

        // The wall mesh already contains real geometric gaps for doors and windows.
        MeshBuilder.buildWallMeshes(doc).forEach { mesh ->
            val p = mesh.positions
            val indices = mesh.indices
            for (i in indices.indices step 3) {
                val a = vertex(p, indices[i])
                val b = vertex(p, indices[i + 1])
                val c = vertex(p, indices[i + 2])
                builder.triangle(a, b, c, floatArrayOf(0.82f, 0.79f, 0.72f, 1f))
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
            builder.furniture(item.type, cx, cz, item.width.toFloat(), item.depth.toFloat(), item.height.toFloat(), item.rotationDegrees.toFloat())
        }
        doc.devices.filter { it.visible }.forEach { device ->
            val x = (device.x * scale).toFloat()
            val z = (device.y * scale).toFloat()
            builder.device(device.type, x, z, device.z.toFloat(), device.isOn, device.brightness, device.colorArgb)
        }

        vertices = builder.finish()
        val byteBuffer = ByteBuffer.allocateDirect(vertices.size * 4).order(ByteOrder.nativeOrder())
        vertexBuffer = byteBuffer.asFloatBuffer().apply { put(vertices); position(0) }
        builtDocument = doc
        // Keep the camera target centered on the measured plan after import/replacement.
        if (camera.distance == 10.5f && camera.targetX == 2.75f && camera.targetZ == 2.65f) {
            camera = camera.copy(targetX = maxX / 2f, targetZ = maxZ / 2f)
        }
    }

    private fun vertex(array: FloatArray, index: Int): Vec3 {
        val offset = index * 3
        return Vec3(array[offset], array[offset + 1], array[offset + 2])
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

    fun furniture(type: String, cx: Float, cz: Float, width: Float, depth: Float, height: Float, rotation: Float) {
        val wood = floatArrayOf(.56f, .36f, .23f, 1f)
        when (type.lowercase()) {
            "sofa" -> {
                box(cx, .18f, cz, width, .36f, depth, rotation, floatArrayOf(.55f, .60f, .66f, 1f))
                box(cx, .48f, cz - depth * .40f, width, .58f, depth * .20f, rotation, floatArrayOf(.43f, .49f, .56f, 1f))
                box(cx - width * .46f, .35f, cz, .12f, .38f, depth, rotation, floatArrayOf(.48f, .53f, .59f, 1f))
                box(cx + width * .46f, .35f, cz, .12f, .38f, depth, rotation, floatArrayOf(.48f, .53f, .59f, 1f))
            }
            "bed" -> {
                box(cx, .26f, cz, width, .5f, depth, rotation, wood)
                box(cx, .47f, cz, width * .94f, .16f, depth * .92f, rotation, floatArrayOf(.88f, .86f, .80f, 1f))
                box(cx, .62f, cz - depth * .42f, width, .78f, .12f, rotation, wood)
                box(cx, .58f, cz + depth * .22f, width * .42f, .12f, depth * .30f, rotation, floatArrayOf(.72f, .78f, .83f, 1f))
            }
            "table" -> {
                box(cx, height * .78f, cz, width, .10f, depth, rotation, wood)
                val leg = .07f
                for (sx in listOf(-1f, 1f)) for (sz in listOf(-1f, 1f)) {
                    val a = rotation * PI.toFloat() / 180f
                    val lx = sx * (width / 2f - leg); val lz = sz * (depth / 2f - leg)
                    val rx = cx + lx * cos(a) + lz * sin(a); val rz = cz - lx * sin(a) + lz * cos(a)
                    box(rx, height * .38f, rz, leg, height * .76f, leg, 0f, wood)
                }
            }
            "chair" -> {
                box(cx, .48f, cz, width, .12f, depth, rotation, wood)
                box(cx, .88f, cz - depth * .42f, width, .72f, .09f, rotation, wood)
                for (sx in listOf(-1f, 1f)) for (sz in listOf(-1f, 1f)) box(cx + sx * width * .40f, .23f, cz + sz * depth * .40f, .06f, .46f, .06f, rotation, wood)
            }
            "wardrobe" -> box(cx, height / 2f, cz, width, height, depth, rotation, floatArrayOf(.68f, .53f, .40f, 1f))
            "cabinet" -> {
                box(cx, height / 2f, cz, width, height, depth, rotation, floatArrayOf(.83f, .82f, .77f, 1f))
                box(cx, height + .025f, cz, width + .04f, .05f, depth + .04f, rotation, floatArrayOf(.43f, .38f, .32f, 1f))
            }
            "shelf" -> {
                box(cx, height / 2f, cz, width, height, depth, rotation, floatArrayOf(.54f, .39f, .27f, 1f))
                for (i in 1..3) box(cx, height * i / 4f, cz, width * 1.03f, .035f, depth * 1.08f, rotation, floatArrayOf(.76f, .63f, .47f, 1f))
            }
            else -> box(cx, height / 2f, cz, width, height, depth, rotation, floatArrayOf(.64f, .55f, .45f, 1f))
        }
    }

    fun device(type: String, x: Float, z: Float, height: Float, on: Boolean, brightness: Float, argb: Long) {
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
                box(x, height, z, .13f, .20f, .045f, 0f, floatArrayOf(.89f, .88f, .84f, 1f))
                box(x, height, z + .028f, .045f, .09f, .012f, 0f, if (on) floatArrayOf(.23f, .62f, .43f, 1f) else floatArrayOf(.48f, .49f, .5f, 1f))
            }
            else -> {
                box(x, height, z, .16f, .10f, .12f, 0f, floatArrayOf(.35f, .65f, .70f, 1f))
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
