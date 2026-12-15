package ir.example.hooma.ui.editor

import android.graphics.Paint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import ir.example.hooma.domain.geometry.Camera2D
import ir.example.hooma.domain.geometry.CoordinateTransform
import ir.example.hooma.domain.model.Door
import ir.example.hooma.domain.model.HomeDocument
import ir.example.hooma.domain.model.Point2
import ir.example.hooma.domain.model.Wall
import ir.example.hooma.domain.model.WindowOpening
import ir.example.hooma.ui.esp32.ESP32ControlDialog
import ir.example.hooma.ui.scene3d.House3DView
import kotlin.math.hypot

@Composable
fun EditorRoute(viewModel: EditorViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showEsp32Dialog by remember {
        mutableStateOf(false)
    }
    var showEditDialog by remember { mutableStateOf(false) }
    var showFurnitureDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.selectedId, state.message) {
        if (state.tool == EditorTool.FURNITURE && state.selectedId != null && state.message?.contains("اضافه شد") == true) {
            showEditDialog = true
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(viewModel.exportJson()) }
                    ?: error("امکان نوشتن فایل وجود ندارد")
            }.onSuccess { viewModel.reportMessage("فایل JSON با موفقیت خروجی گرفته شد.") }
                .onFailure { viewModel.reportMessage("خروجی JSON ناموفق بود: ${it.message}") }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } }
                .onSuccess { raw -> if (raw != null) viewModel.importJson(raw) else viewModel.reportMessage("فایل ورودی قابل خواندن نیست.") }
                .onFailure { viewModel.reportMessage("ورود فایل ناموفق بود: ${it.message}") }
        }
    }

    EditorScreen(
        state = state,
        onTool = viewModel::setTool,
        onWorkspace = viewModel::setWorkspace,
        onCanvasTap = viewModel::canvasTap,
        on3DEntitySelected = { id ->
            viewModel.selectById(id)
            val tapped = id?.let { selectedId -> state.document.devices.firstOrNull { it.id == selectedId } }
            if (id != null && tapped?.type.equals("switch", ignoreCase = true)) {
                viewModel.toggleDeviceById(id)
            }
        },
        on3DFurnitureDragStart = viewModel::beginFurnitureDrag,
        on3DFurnitureMoved = viewModel::moveFurnitureFrom3D,
        on3DFurnitureDragEnd = viewModel::endFurnitureDrag,
        onUndo = viewModel::undo,
        onRedo = viewModel::redo,
        onSave = viewModel::save,
        onDetect = viewModel::detectRooms,
        onEdit = { showEditDialog = true },
        onDelete = viewModel::deleteSelected,
        onExport = { exportLauncher.launch("${state.document.name.replace(' ', '_')}.json") },
        onImport = { importLauncher.launch(arrayOf("application/json", "text/*")) },
        onAddFurniture = { showFurnitureDialog = true },
        onRenameProject = { showRenameDialog = true },
        onBluetoothClick = {
            showEsp32Dialog = true
        },
    )
    if (showEsp32Dialog) {
        ESP32ControlDialog(
            onDismiss = {
                showEsp32Dialog = false
            }
        )
    }
    if (showEditDialog && state.selectedId != null) {
        val selected = selectedEntity(state.document, state.selectedId!!)
        if (selected != null) {
            EditSelectionDialog(
                entity = selected,
                availableLights = state.document.devices.filter { it.type.equals("ceiling_light", true) || it.type.equals("light", true) || it.type.equals("lamp", true) }.map { it.id to it.name },
                availableSwitches = state.document.devices.filter { it.type.equals("switch", true) }.map { it.id to it.name },
                onDismiss = { showEditDialog = false },
                onSave = { name, width, depth, height, rotation, linkedIds, linkedSwitchIds ->
                    viewModel.updateSelectedProperties(name, width, depth, height, rotation, linkedIds, linkedSwitchIds)
                    showEditDialog = false
                },
                onToggleDevice = viewModel::toggleSelectedDevice,
                onTestMotion = viewModel::triggerSelectedMotionSensor,
                onLightChange = viewModel::updateSelectedLight
            )
        } else showEditDialog = false
    }
    if (showFurnitureDialog) {
        FurnitureCatalogDialog(
            onDismiss = { showFurnitureDialog = false },
            onChoose = { type -> viewModel.setFurniturePreset(type); showFurnitureDialog = false }
        )
    }
    if (showRenameDialog) {
        RenameProjectDialog(state.document.name, onDismiss = { showRenameDialog = false }, onSave = {
            viewModel.renameProject(it); showRenameDialog = false
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorScreen(
    state: EditorUiState,
    onTool: (EditorTool) -> Unit,
    onWorkspace: (WorkspaceMode) -> Unit,
    onCanvasTap: (Point2) -> Unit,
    on3DEntitySelected: (String?) -> Unit,
    on3DFurnitureDragStart: (String) -> Unit,
    on3DFurnitureMoved: (String, Double, Double) -> Unit,
    on3DFurnitureDragEnd: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onDetect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onAddFurniture: () -> Unit,
    onRenameProject: () -> Unit,
    onBluetoothClick: () -> Unit
) {
    var camera by remember { mutableStateOf(Camera2D(panX = 24f, panY = 24f, zoom = .55f)) }
    var fileMenuExpanded by remember { mutableStateOf(false) }
    val cellPx = 31f
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.clickable(onClick = onRenameProject)) {
                        Text("HOOMA", fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                        Text(state.document.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.padding(start = 12.dp), tint = MaterialTheme.colorScheme.primary)
                },
                actions = {
                    IconButton(onClick = onBluetoothClick) {
                        Icon(
                            imageVector = Icons.Default.Bluetooth,
                            contentDescription = "کنترل ESP32"
                        )
                    }
                    IconButton(onClick = onUndo) { Icon(Icons.Default.Undo, contentDescription = "بازگردانی") }
                    IconButton(onClick = onRedo) { Icon(Icons.Default.Redo, contentDescription = "دوباره") }
                    IconButton(onClick = onSave) { Icon(Icons.Default.Save, contentDescription = "ذخیره") }
                    Box {
                        IconButton(onClick = { fileMenuExpanded = true }) { Icon(Icons.Default.MoreVert, contentDescription = "بیشتر") }
                        DropdownMenu(expanded = fileMenuExpanded, onDismissRequest = { fileMenuExpanded = false }) {
                            DropdownMenuItem(text = { Text("خروجی JSON") }, onClick = { fileMenuExpanded = false; onExport() })
                            DropdownMenuItem(text = { Text("ورود JSON") }, onClick = { fileMenuExpanded = false; onImport() })
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 7.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 5.dp)) {
                        items(EditorTool.entries) { tool ->
                            FilterChip(
                                selected = state.tool == tool,
                                onClick = { onTool(tool) },
                                label = { Text(toolLabel(tool)) },
                                leadingIcon = if (tool == EditorTool.LIGHT) ({ Icon(Icons.Default.Lightbulb, null, Modifier.size(16.dp)) }) else null
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDetect) { Text("تشخیص اتاق") }
                        TextButton(onClick = onAddFurniture) { Icon(Icons.Default.Add, null, Modifier.size(17.dp)); Text("مبلمان") }
                        Spacer(Modifier.weight(1f))
                        TextButton(enabled = state.selectedId != null, onClick = onEdit) { Icon(Icons.Default.Edit, null, Modifier.size(16.dp)); Text("ویرایش") }
                        IconButton(enabled = state.selectedId != null, onClick = onDelete) { Icon(Icons.Default.Delete, "حذف مورد") }
                    }
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("${state.document.walls.size} دیوار  ·  ${state.document.rooms.size} فضا", style = MaterialTheme.typography.labelMedium)
                    Text("${state.document.furniture.size} مبلمان  ·  ${state.document.devices.size} دستگاه", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(selected = state.workspace == WorkspaceMode.PLAN_2D, onClick = { onWorkspace(WorkspaceMode.PLAN_2D) }, shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)) { Text("نقشه ۲D") }
                    SegmentedButton(selected = state.workspace == WorkspaceMode.MODEL_3D, onClick = { onWorkspace(WorkspaceMode.MODEL_3D) }, shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)) { Text("نمای سه‌بعدی") }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .45f), RoundedCornerShape(20.dp))) {
                if (state.workspace == WorkspaceMode.PLAN_2D) {
                    PlanCanvas(
                        state = state,
                        camera = camera,
                        cellPx = cellPx,
                        onCamera = { camera = it },
                        onCanvasTap = onCanvasTap,
                        modifier = Modifier.fillMaxSize()
                    )
                    Column(Modifier.align(Alignment.TopEnd).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalIconButton(onClick = { camera = camera.copy(zoom = (camera.zoom * 1.2f).coerceAtMost(4f)) }) { Icon(Icons.Default.Add, "بزرگ‌نمایی") }
                        FilledTonalIconButton(onClick = { camera = camera.copy(zoom = (camera.zoom / 1.2f).coerceAtLeast(.35f)) }) { Text("−", fontSize = 20.sp) }
                        FilledTonalButton(onClick = { camera = Camera2D(panX = 24f, panY = 24f, zoom = .55f) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)) { Text("مرکز") }
                    }
                } else {
                    val context = LocalContext.current
                    val lifecycleOwner = LocalLifecycleOwner.current
                    var sceneView by remember { mutableStateOf<House3DView?>(null) }
                    DisposableEffect(lifecycleOwner, sceneView) {
                        val observer = LifecycleEventObserver { _, event ->
                            when (event) {
                                Lifecycle.Event.ON_RESUME -> sceneView?.onResume()
                                Lifecycle.Event.ON_PAUSE -> sceneView?.onPause()
                                else -> Unit
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose {
                            lifecycleOwner.lifecycle.removeObserver(observer)
                            sceneView?.onPause()
                        }
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { House3DView(context).also { view ->
                            sceneView = view
                            view.onEntitySelected = on3DEntitySelected
                            view.onFurnitureDragStart = on3DFurnitureDragStart
                            view.onFurnitureMoved = on3DFurnitureMoved
                            view.onFurnitureDragEnd = on3DFurnitureDragEnd
                            view.submit(state.document, state.selectedId)
                        } },
                        update = { view ->
                            sceneView = view
                            view.onEntitySelected = on3DEntitySelected
                            view.onFurnitureDragStart = on3DFurnitureDragStart
                            view.onFurnitureMoved = on3DFurnitureMoved
                            view.onFurnitureDragEnd = on3DFurnitureDragEnd
                            view.submit(state.document, state.selectedId)
                        }
                    )
                    Surface(Modifier.align(Alignment.TopStart).padding(10.dp), color = Color(0xCC172D39), contentColor = Color.White, shape = RoundedCornerShape(12.dp)) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text("نمای واقعی سه‌بعدی", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text("کشیدن فضای خالی: چرخش آزاد  ·  دو انگشت: زوم و حرکت  ·  کشیدن مبلمان: جابه‌جایی", style = MaterialTheme.typography.labelSmall)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilledTonalIconButton(onClick = { sceneView?.zoomBy(.82f) }) {
                                    Icon(Icons.Default.Add, contentDescription = "بزرگ‌نمایی سه‌بعدی")
                                }
                                FilledTonalIconButton(onClick = { sceneView?.zoomBy(1.22f) }) {
                                    Icon(Icons.Default. Remove, contentDescription = "کوچک‌نمایی سه‌بعدی")
                                }
                                TextButton(onClick = { sceneView?.resetCamera() }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                                    Text("نمای کامل", color = Color.White)
                                }
                                TextButton(onClick = { sceneView?.setStandardView(ir.example.hooma.ui.scene3d.StandardView.ISOMETRIC) }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                                    Text("ایزومتریک", color = Color.White)
                                }
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                listOf(
                                    "بالا" to ir.example.hooma.ui.scene3d.StandardView.TOP,
                                    "پایین" to ir.example.hooma.ui.scene3d.StandardView.BOTTOM,
                                    "جلو" to ir.example.hooma.ui.scene3d.StandardView.FRONT,
                                    "عقب" to ir.example.hooma.ui.scene3d.StandardView.BACK,
                                    "چپ" to ir.example.hooma.ui.scene3d.StandardView.LEFT,
                                    "راست" to ir.example.hooma.ui.scene3d.StandardView.RIGHT
                                ).forEach { (label, view) ->
                                    TextButton(
                                        onClick = { sceneView?.setStandardView(view) },
                                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)
                                    ) { Text(label, color = Color.White, fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                }
                if (state.message != null) {
                    Surface(Modifier.align(Alignment.BottomCenter).padding(8.dp), color = Color(0xE8172D39), contentColor = Color.White, shape = RoundedCornerShape(14.dp)) {
                        Text(state.message, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Text(
                when (state.tool) {
                    EditorTool.WALL -> "دیوار: نقطهٔ شروع و پایان را لمس کن."
                    EditorTool.FURNITURE -> "مبلمان: محل قرارگیری را لمس کن؛ اندازه و زاویه از بخش ویرایش قابل تغییر است."
                    EditorTool.DOOR -> "در: نزدیک دیوار موردنظر لمس کن تا بازشو ایجاد شود."
                    EditorTool.WINDOW -> "پنجره: محل نصب روی دیوار را لمس کن."
                    EditorTool.LIGHT -> "چراغ: محل نصب چراغ سقفی را روی پلان مشخص کن."
                    EditorTool.SWITCH -> "کلید: محل نصب کلید هوشمند را مشخص کن."
                    EditorTool.SENSOR -> "سنسور: محل نصب حسگر را مشخص کن."
                    EditorTool.ERASER -> "پاک‌کن: روی موردی که می‌خواهی حذف کنی لمس کن."
                    EditorTool.SELECT -> "انتخاب: مبلمان، دستگاه، دیوار یا فضای اتاق را لمس کن."
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PlanCanvas(
    state: EditorUiState,
    camera: Camera2D,
    cellPx: Float,
    onCamera: (Camera2D) -> Unit,
    onCanvasTap: (Point2) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestCamera by rememberUpdatedState(camera)
    Canvas(modifier.pointerInput(state.tool, state.document.gridSettings) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val initial = down.position
            var moved = false
            var previous = mapOf(down.id to down.position)
            var active = true
            while (active) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) {
                    active = false
                } else if (pressed.size >= 2) {
                    moved = true
                    val first = pressed[0]; val second = pressed[1]
                    val oldA = previous[first.id] ?: first.position
                    val oldB = previous[second.id] ?: second.position
                    val oldDx = oldA.x - oldB.x; val oldDy = oldA.y - oldB.y
                    val newDx = first.position.x - second.position.x; val newDy = first.position.y - second.position.y
                    val oldDistance = kotlin.math.sqrt(oldDx * oldDx + oldDy * oldDy).coerceAtLeast(1f)
                    val newDistance = kotlin.math.sqrt(newDx * newDx + newDy * newDy).coerceAtLeast(1f)
                    val oldCenter = Offset((oldA.x + oldB.x) / 2f, (oldA.y + oldB.y) / 2f)
                    val newCenter = Offset((first.position.x + second.position.x) / 2f, (first.position.y + second.position.y) / 2f)
                    val current = latestCamera
                    val zoom = (current.zoom * newDistance / oldDistance).coerceIn(.35f, 4f)
                    val worldX = (oldCenter.x - current.panX) / (cellPx * current.zoom)
                    val worldY = (oldCenter.y - current.panY) / (cellPx * current.zoom)
                    onCamera(Camera2D(newCenter.x - worldX * cellPx * zoom, newCenter.y - worldY * cellPx * zoom, zoom))
                    pressed.forEach { it.consume() }
                    previous = pressed.associate { it.id to it.position }
                } else {
                    val change = pressed.first()
                    val old = previous[change.id] ?: change.position
                    val delta = change.position - old
                    if (kotlin.math.abs(change.position.x - initial.x) + kotlin.math.abs(change.position.y - initial.y) > 9f) moved = true
                    if (moved) {
                        val current = latestCamera
                        onCamera(current.copy(panX = current.panX + delta.x, panY = current.panY + delta.y))
                        change.consume()
                    }
                    previous = mapOf(change.id to change.position)
                }
            }
            if (!moved) {
                val world = CoordinateTransform.screenToWorld(initial, latestCamera, cellPx)
                val snapped = if (state.document.gridSettings.snapToGrid) CoordinateTransform.snap(world) else world
                onCanvasTap(snapped)
            }
        }
    }) {
        val spacing = cellPx * camera.zoom
        if (state.document.gridSettings.showGrid && spacing >= 5f) {
            var x = camera.panX % spacing
            while (x < size.width) {
                drawLine(Color(0xFFE2DED6), Offset(x, 0f), Offset(x, size.height), 1f)
                x += spacing
            }
            var y = camera.panY % spacing
            while (y < size.height) {
                drawLine(Color(0xFFE2DED6), Offset(0f, y), Offset(size.width, y), 1f)
                y += spacing
            }
        }
        state.document.rooms.forEachIndexed { index, room ->
            val points = room.boundary.map { CoordinateTransform.worldToScreen(it, camera, cellPx) }
            if (points.size >= 3) {
                val path = Path().apply { moveTo(points.first().x, points.first().y); points.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                val fills = listOf(Color(0x333C927D), Color(0x334E83B1), Color(0x33C59663), Color(0x337F78B8))
                drawPath(path, fills[index % fills.size])
                val centerX = points.map { it.x }.average().toFloat()
                val centerY = points.map { it.y }.average().toFloat()
                drawContext.canvas.nativeCanvas.drawText(room.name, centerX, centerY, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.rgb(72, 81, 87); textSize = 13f * camera.zoom.coerceAtLeast(.7f); textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                })
            }
        }
        state.document.walls.forEach { wall ->
            val a = CoordinateTransform.worldToScreen(wall.start, camera, cellPx)
            val b = CoordinateTransform.worldToScreen(wall.end, camera, cellPx)
            drawLine(if (state.selectedId == wall.id) Color(0xFFE47A36) else Color(0xFF293C4A), a, b, strokeWidth = 7f * camera.zoom.coerceAtLeast(.5f), cap = StrokeCap.Square)
        }
        // Draw door/window openings over wall strokes, with distinct readable symbols.
        val scale = state.document.gridSettings.cellSizeMeters.toFloat().coerceAtLeast(.01f)
        state.document.doors.forEach { door -> drawOpening(door, null, state.document.walls, scale, camera, cellPx, Color(0xFFF3F0E9), Color(0xFF9A633B)) }
        state.document.windows.forEach { window -> drawOpening(null, window, state.document.walls, scale, camera, cellPx, Color(0xFFF3F0E9), Color(0xFF4F9DBB)) }
        state.document.furniture.filter { it.visible }.forEach { item ->
            val topLeft = CoordinateTransform.worldToScreen(Point2(item.x, item.y), camera, cellPx)
            val w = (item.width / scale).toFloat() * cellPx * camera.zoom
            val h = (item.depth / scale).toFloat() * cellPx * camera.zoom
            val center = Offset(topLeft.x + w / 2f, topLeft.y + h / 2f)
            rotate(item.rotationDegrees.toFloat(), center) {
                drawRoundRect(if (state.selectedId == item.id) Color(0xFFE7A15C) else furnitureColor(item.type), Offset(topLeft.x, topLeft.y), Size(w, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * camera.zoom))
                drawRoundRect(Color(0xFF58493F), Offset(topLeft.x, topLeft.y), Size(w, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f * camera.zoom), style = androidx.compose.ui.graphics.drawscope.Stroke(1.7f * camera.zoom))
                if (item.type == "sofa") drawLine(Color(0x99FFFFFF), Offset(topLeft.x + 4f, topLeft.y + h * .65f), Offset(topLeft.x + w - 4f, topLeft.y + h * .65f), 2f * camera.zoom)
            }
        }
        state.document.devices.filter { it.visible }.forEach { device ->
            val p = CoordinateTransform.worldToScreen(Point2(device.x, device.y), camera, cellPx)
            val color = when (device.type) {
                "ceiling_light" -> if (device.isOn) Color(0xFFFFC857) else Color(0xFF7D8790)
                "switch" -> Color(0xFF5C9B89)
                else -> Color(0xFF599DB7)
            }
            drawCircle(color.copy(alpha = if (device.isOn) .28f else .14f), 13f * camera.zoom, p)
            drawCircle(color, 6f * camera.zoom, p)
            if (state.selectedId == device.id) drawCircle(Color(0xFFDF7138), 11f * camera.zoom, p, style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
        }
        state.wallStart?.let { drawCircle(Color(0xFFE05B45), 7f, CoordinateTransform.worldToScreen(it, camera, cellPx)) }
    }
}

private fun DrawScope.drawOpening(
    door: Door?, window: WindowOpening?, walls: List<Wall>, scale: Float, camera: Camera2D, cellPx: Float,
    background: Color, accent: Color
) {
    val wallId = door?.hostWallId ?: window?.hostWallId ?: return
    val wall = walls.firstOrNull { it.id == wallId } ?: return
    val offset = door?.offsetMeters ?: window!!.offsetMeters
    val width = door?.width ?: window!!.width
    val length = hypot(wall.end.x - wall.start.x, wall.end.y - wall.start.y)
    if (length <= 0.0001) return
    val ux = (wall.end.x - wall.start.x) / length
    val uy = (wall.end.y - wall.start.y) / length
    val start = Point2(wall.start.x + ux * offset / scale.toDouble(), wall.start.y + uy * offset / scale.toDouble())
    val end = Point2(start.x + ux * width / scale.toDouble(), start.y + uy * width / scale.toDouble())
    val a = CoordinateTransform.worldToScreen(start, camera, cellPx)
    val b = CoordinateTransform.worldToScreen(end, camera, cellPx)
    drawContextCanvasLine(background, a, b, 11f * camera.zoom.coerceAtLeast(.5f))
    drawContextCanvasLine(accent, a, b, 2.8f * camera.zoom.coerceAtLeast(.5f))
}

// DrawScope is not passed to the helper so drawing is handled by the scoped extension below.
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawContextCanvasLine(color: Color, a: Offset, b: Offset, width: Float) {
    drawLine(color, a, b, width, cap = StrokeCap.Round)
}

private fun furnitureColor(type: String) = when (type) {
    "sofa" -> Color(0xFF9AAAB8)
    "bed" -> Color(0xFFC7B2A0)
    "table", "chair" -> Color(0xFFB88C68)
    "wardrobe" -> Color(0xFF9E8065)
    "cabinet" -> Color(0xFFB7B6AC)
    else -> Color(0xFFB79C7B)
}

private fun toolLabel(tool: EditorTool) = when (tool) {
    EditorTool.SELECT -> "انتخاب"
    EditorTool.WALL -> "دیوار"
    EditorTool.FURNITURE -> "مبلمان"
    EditorTool.DOOR -> "در"
    EditorTool.WINDOW -> "پنجره"
    EditorTool.LIGHT -> "چراغ"
    EditorTool.SWITCH -> "کلید"
    EditorTool.SENSOR -> "سنسور"
    EditorTool.ERASER -> "پاک‌کن"
}

private data class SelectedEntity(
    val id: String, val kind: String, val name: String,
    val width: Double = 1.0, val depth: Double = 1.0, val height: Double = 1.0,
    val rotation: Double = 0.0, val isOn: Boolean = false,
    val deviceType: String? = null, val brightness: Float = 1f, val colorArgb: Long = 0xFFFFFFFF,
    val linkedDeviceIds: List<String> = emptyList(), val linkedSwitchIds: List<String> = emptyList()
)

private fun selectedEntity(doc: HomeDocument, id: String): SelectedEntity? = when {
    doc.furniture.any { it.id == id } -> doc.furniture.first { it.id == id }.let { SelectedEntity(id, "furniture", it.name, it.width, it.depth, it.height, it.rotationDegrees) }
    doc.walls.any { it.id == id } -> doc.walls.first { it.id == id }.let { SelectedEntity(id, "wall", it.name, height = it.height) }
    doc.rooms.any { it.id == id } -> doc.rooms.first { it.id == id }.let { SelectedEntity(id, "room", it.name) }
    doc.devices.any { it.id == id } -> doc.devices.first { it.id == id }.let { SelectedEntity(id, "device", it.name, isOn = it.isOn, deviceType = it.type, brightness = it.brightness, colorArgb = it.colorArgb, linkedDeviceIds = it.linkedDeviceIds, linkedSwitchIds = it.linkedSwitchIds) }
    doc.doors.any { it.id == id } -> doc.doors.first { it.id == id }.let { SelectedEntity(id, "door", it.name, width = it.width, height = it.height) }
    doc.windows.any { it.id == id } -> doc.windows.first { it.id == id }.let { SelectedEntity(id, "window", it.name, width = it.width, height = it.height) }
    else -> null
}

@Composable
private fun EditSelectionDialog(
    entity: SelectedEntity,
    availableLights: List<Pair<String, String>>,
    availableSwitches: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onSave: (String, Double, Double, Double, Double, List<String>, List<String>) -> Unit,
    onToggleDevice: () -> Unit,
    onTestMotion: () -> Unit,
    onLightChange: (Float, Long) -> Unit
) {
    var name by remember(entity.id) { mutableStateOf(entity.name) }
    var width by remember(entity.id) { mutableStateOf(entity.width.toString()) }
    var depth by remember(entity.id) { mutableStateOf(entity.depth.toString()) }
    var height by remember(entity.id) { mutableStateOf(entity.height.toString()) }
    var rotation by remember(entity.id) { mutableStateOf(entity.rotation.toString()) }
    var brightness by remember(entity.id) { mutableFloatStateOf(entity.brightness) }
    var lightColor by remember(entity.id) { mutableLongStateOf(entity.colorArgb) }
    var linkedIds by remember(entity.id) { mutableStateOf(entity.linkedDeviceIds.toSet()) }
    var linkedSwitchIds by remember(entity.id) { mutableStateOf(entity.linkedSwitchIds.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (entity.kind == "furniture") "اسم این ${entity.name} چیه؟" else "ویرایش ${entity.name}") },
        text = {
            Column(modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("نام") }, singleLine = true)
                if (entity.kind == "furniture" || entity.kind == "door" || entity.kind == "window") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField("عرض (متر)", width, { width = it }, Modifier.weight(1f))
                        if (entity.kind == "furniture") NumberField("عمق (متر)", depth, { depth = it }, Modifier.weight(1f))
                    }
                    NumberField(if (entity.kind == "furniture") "ارتفاع (متر)" else "ارتفاع بازشو (متر)", height, { height = it })
                }
                if (entity.kind == "furniture") NumberField("زاویه چرخش (درجه)", rotation, { rotation = it })
                if (entity.kind == "wall") NumberField("ارتفاع دیوار (متر)", height, { height = it })
                if (entity.kind == "device") {
                    val isMotionSensor = entity.deviceType.equals("motion_sensor", true) || entity.deviceType.equals("sensor", true)
                    FilledTonalButton(onClick = if (isMotionSensor) onTestMotion else onToggleDevice, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Lightbulb, null); Spacer(Modifier.width(8.dp))
                        Text(if (isMotionSensor) "آزمایش سنسور حرکت" else if (entity.isOn) "خاموش کردن دستگاه" else "روشن کردن دستگاه")
                    }
                    if (entity.deviceType.equals("switch", ignoreCase = true)) {
                        Text("چراغ‌هایی که این کلید کنترل می‌کند", style = MaterialTheme.typography.labelMedium)
                        if (availableLights.isEmpty()) Text("هنوز چراغی در خانه وجود ندارد.", style = MaterialTheme.typography.bodySmall)
                        if (availableLights.isNotEmpty()) {
                            Column(Modifier.fillMaxWidth().heightIn(max = 150.dp).verticalScroll(rememberScrollState())) {
                                availableLights.forEach { (lightId, lightName) ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = lightId in linkedIds, onCheckedChange = { checked ->
                                            linkedIds = if (checked) linkedIds + lightId else linkedIds - lightId
                                        })
                                        Text(lightName, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }
                    }
                    if (entity.deviceType.equals("motion_sensor", true) || entity.deviceType.equals("sensor", true)) {
                        Text("کلیدهایی که با تشخیص حرکت فعال می‌شوند", style = MaterialTheme.typography.labelMedium)
                        if (availableSwitches.isEmpty()) Text("هنوز کلیدی در خانه وجود ندارد.", style = MaterialTheme.typography.bodySmall)
                        else Column(Modifier.fillMaxWidth().heightIn(max = 150.dp).verticalScroll(rememberScrollState())) {
                            availableSwitches.forEach { (switchId, switchName) ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = switchId in linkedSwitchIds, onCheckedChange = { checked ->
                                        linkedSwitchIds = if (checked) linkedSwitchIds + switchId else linkedSwitchIds - switchId
                                    })
                                    Text(switchName, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                    if (entity.deviceType == "ceiling_light" || entity.deviceType == "light" || entity.deviceType == "lamp") {
                        Text("شدت روشنایی: ${(brightness * 100).toInt()}٪", style = MaterialTheme.typography.labelMedium)
                        Slider(value = brightness, onValueChange = { brightness = it }, valueRange = 0.05f..1f)
                        Text("رنگ نور", style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf(0xFFFFD68A to "گرم", 0xFFFFFFFF to "سفید", 0xFFB6D7FF to "سرد").forEach { (color, label) ->
                                FilterChip(selected = lightColor == color, onClick = { lightColor = color }, label = { Text(label) })
                            }
                        }
                        TextButton(onClick = { onLightChange(brightness, lightColor) }) { Text("اعمال تنظیمات نور") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, width.toDoubleOrNull() ?: entity.width, depth.toDoubleOrNull() ?: entity.depth, height.toDoubleOrNull() ?: entity.height, rotation.toDoubleOrNull() ?: entity.rotation, linkedIds.toList(), linkedSwitchIds.toList()) }) { Text("ذخیره تغییرات") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } }
    )
}

@Composable
private fun NumberField(label: String, value: String, onValue: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(value, onValue, modifier = modifier, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

@Composable
private fun FurnitureCatalogDialog(onDismiss: () -> Unit, onChoose: (String) -> Unit) {
    val items = listOf("sofa" to "مبل", "bed" to "تخت خواب", "table" to "میز", "chair" to "صندلی", "wardrobe" to "کمد لباس", "cabinet" to "کابینت", "shelf" to "قفسه")
    AlertDialog(onDismissRequest = onDismiss, title = { Text("کتابخانه مبلمان") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { (id, label) -> OutlinedButton(onClick = { onChoose(id) }, modifier = Modifier.fillMaxWidth()) { Text(label) } }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("بستن") } })
}

@Composable
private fun RenameProjectDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("نام پروژه") }, text = { OutlinedTextField(name, { name = it }, label = { Text("نام خانه") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onSave(name) }) { Text("ذخیره") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } })
}
