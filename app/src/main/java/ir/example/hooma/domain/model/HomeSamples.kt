package ir.example.hooma.domain.model

/** A populated demonstration plan so the 2D and 3D workspaces are useful on first launch. */
fun createDemoHome(): HomeDocument {
    val walls = listOf(
        Wall(id = "wall-north", name = "دیوار شمالی", start = Point2(3.0, 3.0), end = Point2(19.0, 3.0)),
        Wall(id = "wall-east", name = "دیوار شرقی", start = Point2(19.0, 3.0), end = Point2(19.0, 18.0)),
        Wall(id = "wall-south", name = "دیوار جنوبی", start = Point2(19.0, 18.0), end = Point2(3.0, 18.0)),
        Wall(id = "wall-west", name = "دیوار غربی", start = Point2(3.0, 18.0), end = Point2(3.0, 3.0)),
        Wall(id = "wall-partition-1", name = "جداکننده اتاق", start = Point2(11.0, 3.0), end = Point2(11.0, 11.0)),
        Wall(id = "wall-partition-2", name = "جداکننده داخلی", start = Point2(11.0, 11.0), end = Point2(19.0, 11.0)),
        Wall(id = "wall-partition-3", name = "دیوار پذیرایی و ورودی", start = Point2(3.0, 11.0), end = Point2(11.0, 11.0)),
        Wall(id = "wall-partition-4", name = "جداکننده آشپزخانه و ورودی", start = Point2(11.0, 11.0), end = Point2(11.0, 18.0))
    )
    val rooms = listOf(
        Room(id = "room-living", name = "پذیرایی", boundary = listOf(Point2(3.0, 3.0), Point2(11.0, 3.0), Point2(11.0, 11.0), Point2(3.0, 11.0)), areaSquareMeters = 4.0, connectedWallIds = listOf("wall-north", "wall-west", "wall-partition-1", "wall-partition-3")),
        Room(id = "room-bedroom", name = "اتاق خواب", boundary = listOf(Point2(11.0, 3.0), Point2(19.0, 3.0), Point2(19.0, 11.0), Point2(11.0, 11.0)), areaSquareMeters = 4.0, connectedWallIds = listOf("wall-north", "wall-east", "wall-partition-1", "wall-partition-2")),
        Room(id = "room-kitchen", name = "آشپزخانه", boundary = listOf(Point2(11.0, 11.0), Point2(19.0, 11.0), Point2(19.0, 18.0), Point2(11.0, 18.0)), areaSquareMeters = 3.5, connectedWallIds = listOf("wall-east", "wall-south", "wall-partition-2", "wall-partition-4")),
        Room(id = "room-hall", name = "ورودی", boundary = listOf(Point2(3.0, 11.0), Point2(11.0, 11.0), Point2(11.0, 18.0), Point2(3.0, 18.0)), areaSquareMeters = 3.5, connectedWallIds = listOf("wall-west", "wall-south", "wall-partition-1", "wall-partition-3", "wall-partition-4"))
    )
    return HomeDocument(
        name = "خانه نمونه HOOMA",
        walls = walls,
        doors = listOf(
            Door(id = "door-front", name = "در ورودی", hostWallId = "wall-south", offsetMeters = 1.15, width = 0.95, height = 2.1),
            Door(id = "door-bedroom", name = "در اتاق خواب", hostWallId = "wall-partition-1", offsetMeters = 1.15, width = 0.85, height = 2.05),
            Door(id = "door-kitchen", name = "در آشپزخانه", hostWallId = "wall-partition-2", offsetMeters = 0.45, width = 0.85, height = 2.05),
            Door(id = "door-hall", name = "در پذیرایی", hostWallId = "wall-partition-3", offsetMeters = 0.65, width = 0.85, height = 2.05),
            Door(id = "door-hall-kitchen", name = "در آشپزخانه به ورودی", hostWallId = "wall-partition-4", offsetMeters = 0.45, width = 0.85, height = 2.05)
        ),
        windows = listOf(
            WindowOpening(id = "window-living", name = "پنجره پذیرایی", hostWallId = "wall-north", offsetMeters = 0.75, width = 1.6, height = 1.25, sillHeight = 0.85),
            WindowOpening(id = "window-bedroom", name = "پنجره اتاق", hostWallId = "wall-east", offsetMeters = 1.25, width = 1.4, height = 1.2, sillHeight = 0.9)
        ),
        rooms = rooms,
        furniture = listOf(
            Furniture(id = "f-sofa", name = "مبل سه‌نفره", type = "sofa", category = "living", x = 4.0, y = 5.0, width = 1.6, depth = 0.85, height = 0.85, rotationDegrees = 0.0, roomId = "room-living"),
            Furniture(id = "f-table", name = "میز جلو مبلی", type = "table", category = "living", x = 6.4, y = 6.2, width = 1.0, depth = 0.6, height = 0.42, roomId = "room-living"),
            Furniture(id = "f-bed", name = "تخت دونفره", type = "bed", category = "bedroom", x = 12.2, y = 5.0, width = 1.45, depth = 1.25, height = 0.55, roomId = "room-bedroom"),
            Furniture(id = "f-wardrobe", name = "کمد لباس", type = "wardrobe", category = "bedroom", x = 16.5, y = 3.8, width = 0.55, depth = 1.2, height = 2.1, roomId = "room-bedroom"),
            Furniture(id = "f-kitchen", name = "جزیره آشپزخانه", type = "cabinet", category = "kitchen", x = 13.2, y = 13.2, width = 1.25, depth = 0.65, height = 0.92, roomId = "room-kitchen")
        ),
        devices = listOf(
            SmartDevice(id = "light-living", name = "چراغ سقفی پذیرایی", type = "ceiling_light", x = 7.0, y = 7.0, z = 2.65, roomId = "room-living", isOn = true, brightness = 0.9f, colorArgb = 0xFFFFE6A6),
            SmartDevice(id = "light-bedroom", name = "چراغ اتاق خواب", type = "ceiling_light", x = 15.0, y = 7.0, z = 2.65, roomId = "room-bedroom", isOn = false),
            SmartDevice(id = "light-kitchen", name = "چراغ آشپزخانه", type = "ceiling_light", x = 15.0, y = 14.5, z = 2.65, roomId = "room-kitchen", isOn = true, colorArgb = 0xFFFFF3D0),
            SmartDevice(id = "switch-living", name = "کلید پذیرایی", type = "switch", x = 3.8, y = 10.2, z = 1.1, roomId = "room-living", isOn = true),
            SmartDevice(id = "sensor-hall", name = "سنسور حرکت ورودی", type = "motion_sensor", x = 5.0, y = 14.0, z = 2.2, roomId = "room-hall")
        )
    )
}
