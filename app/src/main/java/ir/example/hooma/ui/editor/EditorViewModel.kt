package ir.example.hooma.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import ir.example.hooma.data.HomeRepository
import ir.example.hooma.domain.editor.EditorHistory
import ir.example.hooma.domain.geometry.FurniturePlacement
import ir.example.hooma.domain.geometry.RoomDetector
import ir.example.hooma.domain.model.Door
import ir.example.hooma.domain.model.Furniture
import ir.example.hooma.domain.model.HomeDocument
import ir.example.hooma.domain.model.Point2
import ir.example.hooma.domain.model.SmartDevice
import ir.example.hooma.domain.model.SmartHomeCircuit
import ir.example.hooma.domain.model.Wall
import ir.example.hooma.domain.model.WindowOpening
import ir.example.hooma.domain.model.createDemoHome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import kotlin.math.hypot

private const val DEFAULT_CELL_METERS = 0.25

enum class EditorTool { SELECT, WALL, FURNITURE, DOOR, WINDOW, LIGHT, SWITCH, SENSOR, ERASER }
enum class WorkspaceMode { PLAN_2D, MODEL_3D }

data class EditorUiState(
    val document: HomeDocument = createDemoHome(),
    val tool: EditorTool = EditorTool.SELECT,
    val workspace: WorkspaceMode = WorkspaceMode.PLAN_2D,
    val wallStart: Point2? = null,
    val selectedId: String? = null,
    val furniturePreset: String = "sofa",
    val message: String? = "نمونه خانه آماده است؛ برای شروع یک ابزار انتخاب کنید."
)

@HiltViewModel
class EditorViewModel @Inject constructor(
    private val repository: HomeRepository,
    private val json: Json
) : ViewModel() {
    private val history = EditorHistory(150)
    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { repository.observeProjects().first().firstOrNull()?.let { repository.load(it.id) } }
                .getOrNull()?.let { saved ->
                    _state.value = _state.value.copy(document = withDetectedRooms(saved), message = "آخرین پروژه ذخیره‌شده بارگذاری شد.")
                }
        }
    }

    fun setTool(tool: EditorTool) {
        _state.value = _state.value.copy(tool = tool, wallStart = null)
    }

    fun setWorkspace(mode: WorkspaceMode) {
        _state.value = _state.value.copy(workspace = mode, wallStart = null)
    }

    fun selectById(id: String?) {
        _state.value = _state.value.copy(
            selectedId = id,
            message = if (id == null) "انتخاب پاک شد." else "مورد سه‌بعدی انتخاب شد؛ از «ویرایش» برای تغییر مشخصات استفاده کن."
        )
    }

    /** One history snapshot per complete drag gesture, not one snapshot per move event. */
    fun beginFurnitureDrag(id: String) {
        val doc = _state.value.document
        if (doc.furniture.none { it.id == id }) return
        history.record(doc)
        _state.value = _state.value.copy(selectedId = id, message = "مبلمان را جابه‌جا کن؛ برای چسباندن به دیوار، آن را نزدیک دیوار بکش.")
    }

    fun moveFurnitureFrom3D(id: String, centerXMetres: Double, centerZMetres: Double) {
        val current = _state.value
        val moved = FurniturePlacement.moveToCenter(current.document, id, centerXMetres, centerZMetres)
        if (moved == null) {
            if (current.message != "این جابه‌جایی با محدوده اتاق، دیوار یا مبلمان دیگر تداخل دارد.") {
                _state.value = current.copy(message = "این جابه‌جایی با محدوده اتاق، دیوار یا مبلمان دیگر تداخل دارد.")
            }
            return
        }
        val old = current.document.furniture.firstOrNull { it.id == id } ?: return
        if (kotlin.math.abs(old.x - moved.x) < 0.0001 && kotlin.math.abs(old.y - moved.y) < 0.0001) return
        var updatedDocument = current.document.copy(
            furniture = current.document.furniture.map { if (it.id == id) moved else it },
            updatedAt = System.currentTimeMillis()
        )
        // Moving an object in a room simulates motion for sensors assigned to that room.
        val roomId = moved.roomId
        if (roomId != null) {
            val roomSensors = updatedDocument.devices.filter { device ->
                (device.type.equals("motion_sensor", true) || device.type.equals("sensor", true)) && device.roomId == roomId
            }
            roomSensors.forEach { sensor ->
                updatedDocument = SmartHomeCircuit.triggerMotion(updatedDocument, sensor.id) ?: updatedDocument
            }
        }
        _state.value = current.copy(document = updatedDocument, selectedId = id)
    }

    fun endFurnitureDrag() {
        _state.value = _state.value.copy(message = "موقعیت مبلمان ذخیره شد؛ برای لغو جابه‌جایی از Undo استفاده کن.")
    }

    fun setFurniturePreset(type: String) {
        _state.value = _state.value.copy(furniturePreset = type, tool = EditorTool.FURNITURE)
    }

    fun canvasTap(point: Point2) {
        val current = _state.value
        when (current.tool) {
            EditorTool.WALL -> addWallPoint(point, current)
            EditorTool.FURNITURE -> addFurniture(point)
            EditorTool.DOOR -> addOpening(point, isDoor = true)
            EditorTool.WINDOW -> addOpening(point, isDoor = false)
            EditorTool.LIGHT -> addDevice(point, "ceiling_light", "چراغ سقفی", 2.65)
            EditorTool.SWITCH -> addDevice(point, "switch", "کلید هوشمند", 1.1)
            EditorTool.SENSOR -> addDevice(point, "motion_sensor", "سنسور حرکت", 2.2)
            EditorTool.ERASER -> eraseNearest(point)
            EditorTool.SELECT -> selectNearest(point)
        }
    }

    private fun addWallPoint(point: Point2, current: EditorUiState) {
        val start = current.wallStart
        if (start == null) {
            _state.value = current.copy(wallStart = point, message = "نقطه شروع دیوار انتخاب شد")
            return
        }
        if (hypot(start.x - point.x, start.y - point.y) < 0.05) {
            _state.value = current.copy(wallStart = null, message = "طول دیوار نمی‌تواند صفر باشد")
            return
        }
        val before = current.document
        history.record(before)
        val wall = Wall(start = start, end = point)
        _state.value = current.copy(
            document = before.copy(walls = before.walls + wall, updatedAt = System.currentTimeMillis()),
            wallStart = null,
            selectedId = wall.id,
            message = "دیوار اضافه شد"
        )
        detectRooms()
    }

    private fun addFurniture(point: Point2) {
        val before = _state.value.document
        val preset = furnitureSpecs[_state.value.furniturePreset] ?: furnitureSpecs.getValue("sofa")
        history.record(before)
        val item = Furniture(
            name = preset.name, type = preset.type, category = preset.category,
            x = point.x, y = point.y, width = preset.width, depth = preset.depth,
            height = preset.height, roomId = findRoomAt(before, point)?.id
        )
        _state.value = _state.value.copy(
            document = before.copy(furniture = before.furniture + item, updatedAt = System.currentTimeMillis()),
            selectedId = item.id,
            message = "${item.name} اضافه شد؛ برای تغییر اندازه آن، مورد را انتخاب و ویرایش کنید."
        )
    }

    private data class FurnitureSpec(val name: String, val type: String, val category: String, val width: Double, val depth: Double, val height: Double)
    private val furnitureSpecs = mapOf(
        "sofa" to FurnitureSpec("مبل", "sofa", "living", 1.9, 0.85, 0.82),
        "bed" to FurnitureSpec("تخت خواب", "bed", "bedroom", 2.0, 1.6, 0.55),
        "table" to FurnitureSpec("میز", "table", "living", 1.2, 0.75, 0.75),
        "chair" to FurnitureSpec("صندلی", "chair", "living", 0.48, 0.48, 0.9),
        "wardrobe" to FurnitureSpec("کمد", "wardrobe", "bedroom", 1.2, 0.6, 2.1),
        "cabinet" to FurnitureSpec("کابینت", "cabinet", "kitchen", 1.4, 0.62, 0.9),
        "shelf" to FurnitureSpec("قفسه", "shelf", "living", 0.9, 0.35, 1.8)
    )

    private fun addOpening(point: Point2, isDoor: Boolean) {
        val doc = _state.value.document
        val cell = doc.gridSettings.cellSizeMeters.takeIf { it > 0.0 } ?: DEFAULT_CELL_METERS
        val wall = doc.walls.minByOrNull { distanceToSegment(point, it.start, it.end) }
            ?.takeIf { distanceToSegment(point, it.start, it.end) < 1.2 }
        if (wall == null) {
            _state.value = _state.value.copy(message = "برای افزودن در یا پنجره، نزدیک یک دیوار لمس کنید.")
            return
        }
        val dx = wall.end.x - wall.start.x
        val dy = wall.end.y - wall.start.y
        val lengthCells = hypot(dx, dy)
        val lengthMeters = lengthCells * cell
        val width = if (isDoor) 0.9 else 1.2
        if (lengthMeters < width + 0.15) {
            _state.value = _state.value.copy(message = "این دیوار برای این بازشو کوتاه است.")
            return
        }
        val t = (((point.x - wall.start.x) * dx + (point.y - wall.start.y) * dy) / (lengthCells * lengthCells)).coerceIn(0.0, 1.0)
        val offset = (t * lengthMeters - width / 2.0).coerceIn(0.0, lengthMeters - width)
        history.record(doc)
        val updated = if (isDoor) {
            val door = Door(hostWallId = wall.id, offsetMeters = offset, width = width)
            doc.copy(doors = doc.doors + door)
        } else {
            val window = WindowOpening(hostWallId = wall.id, offsetMeters = offset, width = width, height = 1.15, sillHeight = 0.9)
            doc.copy(windows = doc.windows + window)
        }
        val selected = if (isDoor) updated.doors.last().id else updated.windows.last().id
        _state.value = _state.value.copy(document = updated, selectedId = selected, message = if (isDoor) "در اضافه شد." else "پنجره اضافه شد.")
    }

    private fun addDevice(point: Point2, type: String, name: String, z: Double) {
        val before = _state.value.document
        history.record(before)
        val device = SmartDevice(name = name, type = type, x = point.x, y = point.y, z = z,
            isOn = type == "ceiling_light", roomId = findRoomAt(before, point)?.id)
        _state.value = _state.value.copy(
            document = before.copy(devices = before.devices + device, updatedAt = System.currentTimeMillis()),
            selectedId = device.id,
            message = "$name اضافه شد."
        )
    }

    private fun eraseNearest(point: Point2) {
        val doc = _state.value.document
        val scale = doc.gridSettings.cellSizeMeters.coerceAtLeast(0.01)
        val furniture = doc.furniture.minByOrNull { distanceToFurniture(point, it, scale) }
            ?.takeIf { distanceToFurniture(point, it, scale) < 0.45 }
        val device = doc.devices.minByOrNull { hypot(it.x - point.x, it.y - point.y) }
            ?.takeIf { hypot(it.x - point.x, it.y - point.y) < 0.9 }
        val door = doc.doors.minByOrNull { openingDistance(doc, it.hostWallId, it.offsetMeters, it.width, point) }
            ?.takeIf { openingDistance(doc, it.hostWallId, it.offsetMeters, it.width, point) < 0.8 }
        val window = doc.windows.minByOrNull { openingDistance(doc, it.hostWallId, it.offsetMeters, it.width, point) }
            ?.takeIf { openingDistance(doc, it.hostWallId, it.offsetMeters, it.width, point) < 0.8 }
        val wall = doc.walls.minByOrNull { distanceToSegment(point, it.start, it.end) }
            ?.takeIf { distanceToSegment(point, it.start, it.end) < 0.45 }
        if (furniture == null && device == null && door == null && window == null && wall == null) return
        history.record(doc)
        val updated = when {
            furniture != null -> doc.copy(furniture = doc.furniture.filterNot { it.id == furniture.id })
            device != null -> doc.copy(devices = doc.devices.filterNot { it.id == device.id })
            door != null -> doc.copy(doors = doc.doors.filterNot { it.id == door.id })
            window != null -> doc.copy(windows = doc.windows.filterNot { it.id == window.id })
            else -> {
                val wallId = wall!!.id
                doc.copy(walls = doc.walls.filterNot { it.id == wallId }, doors = doc.doors.filterNot { it.hostWallId == wallId }, windows = doc.windows.filterNot { it.hostWallId == wallId })
            }
        }
        _state.value = _state.value.copy(document = updated, selectedId = null, message = "حذف انجام شد")
        detectRooms()
    }

    private fun selectNearest(point: Point2) {
        val doc = _state.value.document
        val scale = doc.gridSettings.cellSizeMeters.coerceAtLeast(0.01)
        val furniture = doc.furniture.minByOrNull { distanceToFurniture(point, it, scale) }
            ?.takeIf { distanceToFurniture(point, it, scale) < 0.45 }
        val device = doc.devices.minByOrNull { hypot(it.x - point.x, it.y - point.y) }
            ?.takeIf { hypot(it.x - point.x, it.y - point.y) < 0.9 }
        val door = doc.doors.minByOrNull { openingDistance(doc, it.hostWallId, it.offsetMeters, it.width, point) }
            ?.takeIf { openingDistance(doc, it.hostWallId, it.offsetMeters, it.width, point) < 0.8 }
        val window = doc.windows.minByOrNull { openingDistance(doc, it.hostWallId, it.offsetMeters, it.width, point) }
            ?.takeIf { openingDistance(doc, it.hostWallId, it.offsetMeters, it.width, point) < 0.8 }
        val wall = doc.walls.minByOrNull { distanceToSegment(point, it.start, it.end) }
            ?.takeIf { distanceToSegment(point, it.start, it.end) < 0.45 }
        val room = findRoomAt(doc, point)
        val chosen = furniture?.id ?: device?.id ?: door?.id ?: window?.id ?: wall?.id ?: room?.id
        _state.value = _state.value.copy(selectedId = chosen, message = if (chosen == null) "موردی در این نقطه پیدا نشد." else "مورد انتخاب شد؛ از «ویرایش» برای تغییر مشخصات استفاده کنید.")
    }

    fun updateSelectedProperties(
        name: String,
        width: Double,
        depth: Double,
        height: Double,
        rotation: Double,
        linkedDeviceIds: List<String> = emptyList(),
        linkedSwitchIds: List<String> = emptyList()
    ) {
        val id = _state.value.selectedId ?: return
        val doc = _state.value.document
        history.record(doc)
        val updated = doc.copy(
            walls = doc.walls.map { if (it.id == id) it.copy(name = name.ifBlank { it.name }, height = height.coerceIn(0.5, 6.0)) else it },
            furniture = doc.furniture.map { if (it.id == id) it.copy(name = name.ifBlank { it.name }, width = width.coerceIn(0.1, 10.0), depth = depth.coerceIn(0.1, 10.0), height = height.coerceIn(0.1, 5.0), rotationDegrees = rotation % 360.0) else it },
            devices = doc.devices.map { device ->
                if (device.id == id) device.copy(name = name.ifBlank { device.name }) else device
            },
            rooms = doc.rooms.map { if (it.id == id) it.copy(name = name.ifBlank { it.name }) else it },
            doors = doc.doors.map { if (it.id == id) it.copy(name = name.ifBlank { it.name }, width = width.coerceIn(0.5, 2.0), height = height.coerceIn(1.0, 3.0)) else it },
            windows = doc.windows.map { if (it.id == id) it.copy(name = name.ifBlank { it.name }, width = width.coerceIn(0.4, 4.0), height = height.coerceIn(0.3, 3.0)) else it },
            updatedAt = System.currentTimeMillis()
        )
        val selectedDevice = doc.devices.firstOrNull { it.id == id }
        val finalDocument = when {
            selectedDevice?.type.equals("switch", ignoreCase = true) -> SmartHomeCircuit.connect(updated, id, linkedDeviceIds) ?: updated
            selectedDevice?.type.equals("motion_sensor", ignoreCase = true) || selectedDevice?.type.equals("sensor", ignoreCase = true) ->
                SmartHomeCircuit.connectSensor(updated, id, linkedSwitchIds) ?: updated
            else -> updated
        }
        _state.value = _state.value.copy(document = finalDocument, message = "مشخصات به‌روزرسانی شد.")
    }

    fun updateSelectedLight(brightness: Float, colorArgb: Long) {
        val id = _state.value.selectedId ?: return
        val doc = _state.value.document
        if (doc.devices.none { it.id == id }) return
        history.record(doc)
        _state.value = _state.value.copy(document = doc.copy(
            devices = doc.devices.map { if (it.id == id) it.copy(brightness = brightness.coerceIn(0f, 1f), colorArgb = colorArgb) else it },
            updatedAt = System.currentTimeMillis()
        ), message = "تنظیمات چراغ به‌روزرسانی شد.")
    }

    fun reportMessage(message: String) {
        _state.value = _state.value.copy(message = message)
    }

    fun updateSelectedSensorLinks(switchIds: List<String>) {
        val id = _state.value.selectedId ?: return
        val doc = _state.value.document
        val updated = SmartHomeCircuit.connectSensor(doc, id, switchIds) ?: return
        history.record(doc)
        _state.value = _state.value.copy(document = updated, message = "اتصال سنسور به کلیدها ذخیره شد.")
    }

    fun updateSelectedSwitchLinks(linkedIds: List<String>) {
        val id = _state.value.selectedId ?: return
        val doc = _state.value.document
        val updated = SmartHomeCircuit.connect(doc, id, linkedIds) ?: return
        history.record(doc)
        _state.value = _state.value.copy(
            document = updated,
            message = if (linkedIds.isEmpty()) "اتصال چراغ‌ها حذف شد." else "اتصال کلید و چراغ‌ها ذخیره شد."
        )
    }

    fun toggleSelectedDevice() {
        _state.value.selectedId?.let(::toggleDeviceById)
    }

    fun triggerSelectedMotionSensor() {
        val id = _state.value.selectedId ?: return
        val doc = _state.value.document
        val updated = SmartHomeCircuit.triggerMotion(doc, id) ?: return
        history.record(doc)
        _state.value = _state.value.copy(
            document = updated,
            message = if (updated.devices == doc.devices) "این سنسور هنوز به هیچ کلیدی متصل نیست." else "حرکت شبیه‌سازی شد؛ کلیدها و چراغ‌های متصل فعال شدند."
        )
    }

    fun toggleDeviceById(id: String) {
        val doc = _state.value.document
        val device = doc.devices.firstOrNull { it.id == id } ?: return
        val updated = SmartHomeCircuit.toggle(doc, id) ?: return
        history.record(doc)
        val newState = !device.isOn
        _state.value = _state.value.copy(
            document = updated,
            message = if (device.type.equals("switch", true)) {
                if (newState) "کلید فعال شد و چراغ‌های متصل روشن شدند." else "کلید خاموش شد و چراغ‌های متصل خاموش شدند."
            } else if (newState) "دستگاه روشن شد." else "دستگاه خاموش شد."
        )
    }

    private fun isLight(type: String): Boolean = SmartHomeCircuit.isLight(type)

    fun deleteSelected() {
        val id = _state.value.selectedId ?: return
        val doc = _state.value.document
        if (doc.walls.none { it.id == id } && doc.furniture.none { it.id == id } && doc.devices.none { it.id == id } && doc.rooms.none { it.id == id } && doc.doors.none { it.id == id } && doc.windows.none { it.id == id }) return
        history.record(doc)
        val wall = doc.walls.firstOrNull { it.id == id }
        _state.value = _state.value.copy(document = doc.copy(
            walls = doc.walls.filterNot { it.id == id },
            furniture = doc.furniture.filterNot { it.id == id },
            devices = doc.devices.filterNot { it.id == id },
            rooms = doc.rooms.filterNot { it.id == id },
            doors = doc.doors.filterNot { it.id == id || (wall != null && it.hostWallId == wall.id) },
            windows = doc.windows.filterNot { it.id == id || (wall != null && it.hostWallId == wall.id) }
        ), selectedId = null, message = "مورد انتخاب‌شده حذف شد.")
    }

    fun renameProject(name: String) {
        val doc = _state.value.document
        if (name.isBlank()) return
        history.record(doc)
        _state.value = _state.value.copy(document = doc.copy(name = name.trim(), updatedAt = System.currentTimeMillis()), message = "نام پروژه تغییر کرد.")
    }

    private fun withDetectedRooms(doc: HomeDocument): HomeDocument {
        val detected = RoomDetector.detect(doc)
        val usedOldIds = mutableSetOf<String>()
        val rooms = detected.mapIndexed { index, room ->
            val centerX = room.boundary.map { it.x }.average()
            val centerY = room.boundary.map { it.y }.average()
            val old = doc.rooms.asSequence().filterNot { it.id in usedOldIds }.minByOrNull { candidate ->
                val oldX = candidate.boundary.map { it.x }.average()
                val oldY = candidate.boundary.map { it.y }.average()
                kotlin.math.hypot(oldX - centerX, oldY - centerY) + kotlin.math.abs(candidate.areaSquareMeters - room.areaSquareMeters) * 0.2
            }?.takeIf { candidate ->
                kotlin.math.abs(candidate.areaSquareMeters - room.areaSquareMeters) <= maxOf(0.05, room.areaSquareMeters * 0.25)
            }
            if (old != null) {
                usedOldIds += old.id
                room.copy(id = old.id, name = old.name)
            } else room.copy(name = "اتاق ${index + 1}")
        }
        return doc.copy(rooms = rooms, updatedAt = System.currentTimeMillis())
    }

    fun detectRooms() {
        val doc = _state.value.document
        val updated = withDetectedRooms(doc)
        _state.value = _state.value.copy(
            document = updated,
            message = if (updated.rooms.isEmpty()) "هیچ فضای بسته‌ای پیدا نشد؛ دیوارها باید یک مرز کاملاً بسته بسازند." else "${updated.rooms.size} فضای بسته به‌عنوان اتاق شناسایی شد."
        )
    }

    fun undo() {
        val doc = _state.value.document
        val previous = history.undo(doc) ?: return
        _state.value = _state.value.copy(document = previous, wallStart = null, selectedId = null, message = "آخرین تغییر بازگردانی شد.")
    }

    fun redo() {
        val doc = _state.value.document
        val next = history.redo(doc) ?: return
        _state.value = _state.value.copy(document = next, wallStart = null, selectedId = null, message = "تغییر دوباره اعمال شد.")
    }

    fun save() {
        val doc = _state.value.document
        viewModelScope.launch {
            runCatching { repository.save(doc) }
                .onSuccess { _state.value = _state.value.copy(message = "پروژه در حافظه دستگاه ذخیره شد.") }
                .onFailure { _state.value = _state.value.copy(message = "ذخیره‌سازی ناموفق بود: ${it.message}") }
        }
    }

    fun exportJson(): String = json.encodeToString(HomeDocument.serializer(), _state.value.document)

    fun importJson(raw: String) {
        try {
            val imported = json.decodeFromString(HomeDocument.serializer(), raw)
            history.record(_state.value.document)
            _state.value = _state.value.copy(document = withDetectedRooms(imported), selectedId = null, wallStart = null, message = "فایل خانه وارد شد و فضاهای بسته دوباره شناسایی شدند.")
        } catch (error: SerializationException) {
            _state.value = _state.value.copy(message = "ساختار JSON معتبر نیست: ${error.message}")
        } catch (error: IllegalArgumentException) {
            _state.value = _state.value.copy(message = "فایل انتخاب‌شده قابل خواندن نیست.")
        }
    }

    fun loadLast(id: String) {
        viewModelScope.launch { repository.load(id)?.let { _state.value = _state.value.copy(document = withDetectedRooms(it), message = "پروژه بارگذاری شد و اتاق‌ها به‌روزرسانی شدند.") } }
    }

    private fun distanceToFurniture(point: Point2, item: Furniture, cellMeters: Double): Double {
        val centerX = item.x + item.width / cellMeters / 2.0
        val centerY = item.y + item.depth / cellMeters / 2.0
        val dx = point.x - centerX
        val dy = point.y - centerY
        val angle = Math.toRadians(item.rotationDegrees)
        val localX = dx * kotlin.math.cos(angle) + dy * kotlin.math.sin(angle)
        val localY = -dx * kotlin.math.sin(angle) + dy * kotlin.math.cos(angle)
        val outsideX = (kotlin.math.abs(localX) - item.width / cellMeters / 2.0).coerceAtLeast(0.0)
        val outsideY = (kotlin.math.abs(localY) - item.depth / cellMeters / 2.0).coerceAtLeast(0.0)
        return hypot(outsideX, outsideY)
    }

    private fun openingDistance(doc: HomeDocument, wallId: String, offsetMeters: Double, widthMeters: Double, point: Point2): Double {
        val wall = doc.walls.firstOrNull { it.id == wallId } ?: return Double.MAX_VALUE
        val cell = doc.gridSettings.cellSizeMeters.coerceAtLeast(0.01)
        val dx = wall.end.x - wall.start.x
        val dy = wall.end.y - wall.start.y
        val length = hypot(dx, dy).coerceAtLeast(0.0001)
        val startAlongCells = offsetMeters / cell
        val endAlongCells = (offsetMeters + widthMeters) / cell
        val start = Point2(wall.start.x + dx / length * startAlongCells, wall.start.y + dy / length * startAlongCells)
        val end = Point2(wall.start.x + dx / length * endAlongCells, wall.start.y + dy / length * endAlongCells)
        return distanceToSegment(point, start, end)
    }

    private fun findRoomAt(doc: HomeDocument, point: Point2) = doc.rooms.firstOrNull { room ->
        val b = room.boundary
        if (b.size < 3) false else {
            var inside = false
            var j = b.lastIndex
            for (i in b.indices) {
                val a = b[i]; val c = b[j]
                if (((a.y > point.y) != (c.y > point.y)) && (point.x < (c.x - a.x) * (point.y - a.y) / ((c.y - a.y).takeIf { it != 0.0 } ?: 1e-9) + a.x)) inside = !inside
                j = i
            }
            inside
        }
    }

    private fun distanceToSegment(p: Point2, a: Point2, b: Point2): Double {
        val dx = b.x - a.x; val dy = b.y - a.y
        val length2 = dx * dx + dy * dy
        if (length2 == 0.0) return hypot(p.x - a.x, p.y - a.y)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / length2).coerceIn(0.0, 1.0)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }
}
