package ir.example.hooma.domain.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class GridSettings(
    val columns: Int = 24,
    val rows: Int = 24,
    val cellSizeMeters: Double = 0.25,
    val snapToGrid: Boolean = true,
    val showGrid: Boolean = true,
    val floorTileSizeMeters: Double = 0.40,
    val snapFurnitureToWalls: Boolean = true,
    val keepFurnitureInsideRooms: Boolean = true,
    val preventFurnitureOverlap: Boolean = true
)

@Serializable
data class Point2(val x: Double, val y: Double)

@Serializable
data class Wall(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "دیوار",
    val start: Point2,
    val end: Point2,
    val thickness: Double = 0.12,
    val height: Double = 2.8
) {
    val lengthMeters: Double
        get() = kotlin.math.hypot(end.x - start.x, end.y - start.y)
}

@Serializable
data class Door(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "در",
    val hostWallId: String,
    val offsetMeters: Double,
    val width: Double = 0.9,
    val height: Double = 2.1,
    val opensInward: Boolean = true
)

@Serializable
data class WindowOpening(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "پنجره",
    val hostWallId: String,
    val offsetMeters: Double,
    val width: Double = 1.2,
    val height: Double = 1.2,
    val sillHeight: Double = 0.9
)

@Serializable
data class Room(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "اتاق جدید",
    val boundary: List<Point2>,
    val areaSquareMeters: Double,
    val connectedWallIds: List<String>,
    val floorColorArgb: Long = 0xFFE9E2D6
)

@Serializable
data class Furniture(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: String,
    val category: String,
    val x: Double,
    val y: Double,
    val width: Double,
    val depth: Double,
    val height: Double,
    val rotationDegrees: Double = 0.0,
    val roomId: String? = null,
    val visible: Boolean = true,
    val modelRef: String? = null
)

@Serializable
data class SmartDevice(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: String,
    val x: Double,
    val y: Double,
    val z: Double = 1.2,
    val roomId: String? = null,
    val isOn: Boolean = false,
    val brightness: Float = 1f,
    val colorArgb: Long = 0xFFFFFFFF,
    val temperatureCelsius: Int = 24,
    val openingPercent: Int = 0,
    val visible: Boolean = true,
    /** IDs of lights controlled by this switch. */
    val linkedDeviceIds: List<String> = emptyList(),
    /** IDs of switches activated by this motion sensor. Ignored for other device types. */
    val linkedSwitchIds: List<String> = emptyList()
)

@Serializable
data class HomeDocument(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "خانه من",
    val schemaVersion: Int = 1,
    val gridSettings: GridSettings = GridSettings(),
    val walls: List<Wall> = emptyList(),
    val doors: List<Door> = emptyList(),
    val windows: List<WindowOpening> = emptyList(),
    val rooms: List<Room> = emptyList(),
    val furniture: List<Furniture> = emptyList(),
    val devices: List<SmartDevice> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
