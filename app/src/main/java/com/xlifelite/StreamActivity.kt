package com.xlifelite

import android.graphics.Bitmap
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonDefaults
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.sheet.CouiSheetButton
import com.itos.coui.slider.Slider
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiPresets
import com.itos.coui.theme.CouiTheme
import com.xlifelite.core.BebirdProtocol
import com.xlifelite.core.StreamController
import com.xlifelite.ui.AppIcon
import com.xlifelite.ui.CameraPreview
import com.xlifelite.ui.LoadingRing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class StreamActivity : ComponentActivity() {

    companion object {
        const val EXTRA_HOST = "extra_host"
    }

    internal var volumePhotoAction: (() -> Unit)? = null
    internal var backgroundStopAction: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 采耳时画面需要长时间保持亮起，不申请 WakeLock。
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val host = intent.getStringExtra(EXTRA_HOST) ?: "192.168.4.1"

        setContent {
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
            CouiTheme(
                darkTheme = true,
                colorScheme = CouiPresets.Dark,
            ) {
                StreamPage(host = host, onBack = { finish() })
            }
        }
    }

    override fun onStop() {
        // 退到后台时主动结束录像，避免编码器在不可见状态继续运行。
        backgroundStopAction?.invoke()
        super.onStop()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event?.repeatCount == 0 &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            volumePhotoAction?.let {
                it()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumePhotoAction != null &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}

@Composable
private fun StreamPage(
    host: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(host) { StreamController(context, host) }

    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.stop() }
    }

    val battery by controller.battery
    val connected by controller.connected
    val status by controller.status
    val fps by controller.fps
    val recording by controller.recording
    val recordingSeconds by controller.recordingSeconds
    val autoRotate by controller.autoRotate
    val displayRotation by controller.displayRotation
    val frozen by controller.previewFrozen
    val deviceBrightness by controller.brightness

    // 只订阅“有没有画面”的布尔结果，避免每帧 Bitmap 都重组整页（尤其是打开面板时）。
    val hasFrame by remember(controller) {
        derivedStateOf { controller.bitmap.value != null }
    }

    var mirror by remember { mutableStateOf(false) }
    var brightness by remember { mutableFloatStateOf(70f) }
    var effect by remember { mutableIntStateOf(0) }

    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    var showGrid by remember { mutableStateOf(false) }
    var timerSeconds by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(0) }
    var locked by remember { mutableStateOf(false) }
    var lowBatteryWarned by remember { mutableStateOf(false) }

    val disinfection by controller.disinfection
    val tweezerReply by controller.tweezerReply
    val ebrushReplies by controller.ebrushReplies
    val labBusy by controller.labBusy

    val sheetVisible = remember { mutableStateOf(false) }
    val labVisible = remember { mutableStateOf(false) }
    var motorValue by remember { mutableFloatStateOf(controller.motorSpeed.value.toFloat()) }
    var ebrushJson by remember { mutableStateOf("{}") }
    var labDanger by remember { mutableStateOf<LabDanger?>(null) }

    // pointerInput(Unit) 的协程只启动一次，手势回调必须读取最新值，否则缩放/平移会从旧值反复开始。
    val gestureZoom by rememberUpdatedState(zoom)
    val gesturePan by rememberUpdatedState(pan)
    val gestureSize by rememberUpdatedState(previewSize)

    val haptics = LocalHapticFeedback.current
    val takePhotoNow: () -> Unit = {
        countdown = 0
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            val saved = controller.capturePhoto()
            Toast.makeText(
                context,
                if (saved != null) "照片已保存" else "拍照失败，请稍候重试",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    val activity = context as? StreamActivity
    DisposableEffect(activity, controller, locked) {
        activity?.volumePhotoAction = { if (!locked) takePhotoNow() }
        activity?.backgroundStopAction = {
            if (controller.recording.value) controller.toggleRecording()
        }
        onDispose {
            activity?.volumePhotoAction = null
            activity?.backgroundStopAction = null
        }
    }

    LaunchedEffect(deviceBrightness) {
        deviceBrightness?.let { brightness = it.toFloat() }
    }

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            if (countdown == 1) {
                countdown = 0
                takePhotoNow()
            } else {
                countdown -= 1
            }
        }
    }

    LaunchedEffect(battery?.percent, battery?.charging) {
        val percent = battery?.percent ?: return@LaunchedEffect
        val charging = battery?.charging == true
        if (percent <= 20 && !charging && !lowBatteryWarned) {
            lowBatteryWarned = true
            Toast.makeText(
                context,
                "设备电量低（$percent%），请及时充电",
                Toast.LENGTH_LONG,
            ).show()
        } else if (percent > 25) {
            lowBatteryWarned = false
        }
    }

    BackHandler(enabled = locked) { locked = false }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        PreviewLayer(
            bitmapState = controller.bitmap,
            rotation = displayRotation,
            mirror = mirror,
            zoom = zoom,
            pan = pan,
            showGrid = showGrid,
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { previewSize = it }
                .pointerInput(Unit) {
                    detectTransformGestures { _, panChange, zoomChange, _ ->
                        val newZoom = (gestureZoom * zoomChange).coerceIn(1f, 4f)
                        val maxX = gestureSize.width * (newZoom - 1f) / 2f
                        val maxY = gestureSize.height * (newZoom - 1f) / 2f
                        pan = Offset(
                            (gesturePan.x + panChange.x).coerceIn(-maxX, maxX),
                            (gesturePan.y + panChange.y).coerceIn(-maxY, maxY),
                        )
                        zoom = newZoom
                        if (newZoom <= 1.01f) {
                            zoom = 1f
                            pan = Offset.Zero
                        }
                    }
                },
        )

        if (!hasFrame) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LoadingRing(
                    color = CouiTheme.colorScheme.accent,
                    modifier = Modifier.size(34.dp),
                    strokeWidth = 3.dp,
                )
                Text(
                    text = status,
                    kind = CouiTextKind.ItemTitle,
                    color = Color.White,
                )
                Text(
                    text = "请在系统 Wi-Fi 中连接采耳仪热点，连接后会自动出画面。",
                    kind = CouiTextKind.ItemSummary,
                    color = Color.White.copy(alpha = 0.62f),
                )
                Spacer(Modifier.height(6.dp))
                Button(
                    text = "返回",
                    onClick = onBack,
                    style = CouiButtonStyle.Secondary,
                    dark = true,
                )
            }
        }

        if (countdown > 0) {
            Text(
                modifier = Modifier.align(Alignment.Center),
                text = "$countdown",
                kind = CouiTextKind.HomeTitle,
                color = Color.White,
            )
        }

        TopOverlay(
            status = status,
            connected = connected,
            frozen = frozen,
            fps = fps,
            battery = battery,
            locked = locked,
            onBack = onBack,
            onToggleLock = {
                locked = !locked
                if (locked) countdown = 0
            },
        )

        BottomOverlay(
            modifier = Modifier.align(Alignment.BottomCenter),
            recording = recording,
            recordingSeconds = recordingSeconds,
            frozen = frozen,
            fps = fps,
            rotation = displayRotation,
            brightness = brightness,
            hasFrame = hasFrame,
            onFreeze = { controller.toggleFreeze() },
            onPhoto = {
                when {
                    countdown > 0 -> countdown = 0
                    timerSeconds > 0 -> countdown = timerSeconds
                    else -> takePhotoNow()
                }
            },
            onRecord = { controller.toggleRecording() },
            onOpenSheet = { sheetVisible.value = true },
            onBrightnessChange = { brightness = it },
            onBrightnessCommit = { controller.setBrightness(brightness.roundToInt()) },
        )

        if (locked) {
            LockOverlay(onUnlock = { locked = false })
        }
    }

    ControlSheet(
        visible = sheetVisible,
        controller = controller,
        frozen = frozen,
        recording = recording,
        hasFrame = hasFrame,
        showGrid = showGrid,
        onShowGridChange = { showGrid = it },
        mirror = mirror,
        onMirrorChange = { mirror = it },
        zoom = zoom,
        onZoomChange = {
            zoom = it
            pan = Offset.Zero
        },
        effect = effect,
        onEffectChange = {
            effect = it
            controller.setEffect(it)
        },
        timerSeconds = timerSeconds,
        onTimerChange = {
            timerSeconds = it
            countdown = 0
        },
        autoRotate = autoRotate,
        onToggleAutoRotate = { controller.toggleAutoRotate() },
        host = host,
        battery = battery,
        rotation = displayRotation,
        onOpenLab = {
            sheetVisible.value = false
            motorValue = controller.motorSpeed.value.toFloat()
            labVisible.value = true
        },
    )

    LabSheet(
        visible = labVisible,
        controller = controller,
        disinfection = disinfection,
        labBusy = labBusy,
        motorValue = motorValue,
        onMotorValueChange = { motorValue = it },
        tweezerReply = tweezerReply,
        ebrushJson = ebrushJson,
        onEBrushJsonChange = { ebrushJson = it },
        ebrushReplies = ebrushReplies,
        onDanger = {
            labVisible.value = false
            labDanger = it
        },
    )

    labDanger?.let { danger ->
        Dialog(
            onDismissRequest = { labDanger = null },
            title = danger.title,
            message = danger.message,
            confirmAction = CouiDialogAction(
                text = danger.confirmText,
                style = CouiButtonStyle.Primary,
                onClick = {
                    val action = danger.action
                    labDanger = null
                    action()
                },
            ),
            dismissAction = CouiDialogAction(
                text = "取消",
                onClick = { labDanger = null },
            ),
        ) {}
    }
}

@Composable
private fun PreviewLayer(
    bitmapState: State<Bitmap?>,
    rotation: Int,
    mirror: Boolean,
    zoom: Float,
    pan: Offset,
    showGrid: Boolean,
    modifier: Modifier = Modifier,
) {
    val bitmap by bitmapState
    CameraPreview(
        bitmap = bitmap,
        rotation = rotation,
        mirror = mirror,
        zoom = zoom,
        pan = pan,
        showGrid = showGrid,
        modifier = modifier,
    )
}

@Composable
private fun TopOverlay(
    status: String,
    connected: Boolean,
    frozen: Boolean,
    fps: Int,
    battery: BebirdProtocol.BatteryInfo?,
    locked: Boolean,
    onBack: () -> Unit,
    onToggleLock: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent),
                ),
            )
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            text = "返回",
            onClick = onBack,
            style = CouiButtonStyle.Secondary,
            dark = true,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "Xlife 采耳仪",
                kind = CouiTextKind.ItemTitle,
                color = Color.White,
                maxLines = 1,
            )
            Text(
                text = when {
                    frozen -> "画面已冻结 · 角度已锁定"
                    connected -> "已连接 · $fps FPS"
                    else -> status
                },
                kind = CouiTextKind.ItemSummary,
                color = if (frozen) {
                    CouiTheme.colorScheme.accent
                } else {
                    Color.White.copy(alpha = 0.62f)
                },
                maxLines = 1,
            )
        }
        AppIcon(
            imageVector = if (battery?.charging == true) {
                Icons.Rounded.BatteryChargingFull
            } else {
                Icons.Rounded.BatteryFull
            },
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = Color.White.copy(alpha = 0.82f),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = battery?.percent?.let { "$it%" } ?: "--",
            kind = CouiTextKind.ItemSummary,
            color = Color.White.copy(alpha = 0.82f),
        )
        Spacer(Modifier.width(8.dp))
        Button(
            text = if (locked) "解锁" else "锁定",
            onClick = onToggleLock,
            style = CouiButtonStyle.Secondary,
            dark = true,
        )
    }
}

@Composable
private fun BottomOverlay(
    modifier: Modifier = Modifier,
    recording: Boolean,
    recordingSeconds: Int,
    frozen: Boolean,
    fps: Int,
    rotation: Int,
    brightness: Float,
    hasFrame: Boolean,
    onFreeze: () -> Unit,
    onPhoto: () -> Unit,
    onRecord: () -> Unit,
    onOpenSheet: () -> Unit,
    onBrightnessChange: (Float) -> Unit,
    onBrightnessCommit: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f)),
                ),
            )
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = when {
                        recording -> "录像中 · ${formatDuration(recordingSeconds)}"
                        frozen -> "画面已冻结"
                        else -> "实时画面"
                    },
                    kind = CouiTextKind.ItemTitle,
                    color = when {
                        recording -> Color(0xFFFF6469)
                        frozen -> CouiTheme.colorScheme.accent
                        else -> Color.White
                    },
                    maxLines = 1,
                )
                Text(
                    text = "角度 $rotation° · $fps FPS",
                    kind = CouiTextKind.ItemSummary,
                    color = Color.White.copy(alpha = 0.52f),
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                modifier = Modifier.weight(1f),
                text = if (frozen) "解冻" else "冻结",
                onClick = onFreeze,
                enabled = hasFrame && !recording,
                style = if (frozen) CouiButtonStyle.Primary else CouiButtonStyle.Secondary,
                dark = true,
            )
            Button(
                modifier = Modifier.weight(1f),
                text = "拍照",
                onClick = onPhoto,
                enabled = hasFrame,
                style = CouiButtonStyle.Primary,
                dark = true,
            )
            Button(
                modifier = Modifier.weight(1f),
                text = if (recording) "停止" else "录像",
                onClick = onRecord,
                enabled = hasFrame && !frozen,
                style = if (recording) CouiButtonStyle.Primary else CouiButtonStyle.Secondary,
                dark = true,
                colors = if (recording) {
                    CouiButtonDefaults.primaryColors(Color(0xFFFF4D4F))
                } else {
                    CouiButtonDefaults.secondaryColors(true)
                },
            )
            Button(
                modifier = Modifier.weight(1f),
                text = "控制",
                onClick = onOpenSheet,
                style = CouiButtonStyle.Secondary,
                dark = true,
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(
                imageVector = Icons.Rounded.LightMode,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = Color.White.copy(alpha = 0.7f),
            )
            Spacer(Modifier.width(8.dp))
            Slider(
                modifier = Modifier.weight(1f),
                value = (brightness / 100f).coerceIn(0f, 1f),
                onValueChange = { onBrightnessChange((it * 100f).coerceIn(0f, 100f)) },
                onValueChangeFinished = onBrightnessCommit,
                dark = true,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${brightness.roundToInt()}%",
                kind = CouiTextKind.ItemSummary,
                color = Color.White.copy(alpha = 0.72f),
            )
        }
    }
}

@Composable
private fun LockOverlay(onUnlock: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .clickable(role = Role.Button, onClick = onUnlock),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppIcon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = Color.White,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "已锁定",
                kind = CouiTextKind.ItemTitle,
                color = Color.White,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "点击任意位置解锁",
                kind = CouiTextKind.ItemSummary,
                color = Color.White.copy(alpha = 0.68f),
            )
        }
    }
}

@Composable
private fun ControlSheet(
    visible: MutableState<Boolean>,
    controller: StreamController,
    frozen: Boolean,
    recording: Boolean,
    hasFrame: Boolean,
    showGrid: Boolean,
    onShowGridChange: (Boolean) -> Unit,
    mirror: Boolean,
    onMirrorChange: (Boolean) -> Unit,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    effect: Int,
    onEffectChange: (Int) -> Unit,
    timerSeconds: Int,
    onTimerChange: (Int) -> Unit,
    autoRotate: Boolean,
    onToggleAutoRotate: () -> Unit,
    host: String,
    battery: BebirdProtocol.BatteryInfo?,
    rotation: Int,
    onOpenLab: () -> Unit,
) {
    BottomSheet(
        visible = visible,
        titleContent = { Text(text = "控制", kind = CouiTextKind.SheetTitle) },
        leadingButton = CouiSheetButton(onClick = { visible.value = false }, label = "关闭"),
        trailingButton = CouiSheetButton(onClick = { visible.value = false }, label = "完成"),
    ) {
        Group(title = "画面") {
            Item(
                title = { Text(text = "冻结画面", kind = CouiTextKind.ItemTitle) },
                summary = {
                    Text(
                        text = if (frozen) "已冻结，角度一起锁定" else "定格当前帧，方便细看",
                        kind = CouiTextKind.ItemSummary,
                    )
                },
                trailing = {
                    Switch(
                        checked = frozen,
                        onCheckedChange = { controller.toggleFreeze() },
                        enabled = hasFrame && !recording,
                    )
                },
            )
            Divider()
            Item(
                title = { Text(text = "九宫格", kind = CouiTextKind.ItemTitle) },
                summary = { Text(text = "辅助构图与居中", kind = CouiTextKind.ItemSummary) },
                trailing = {
                    Switch(
                        checked = showGrid,
                        onCheckedChange = onShowGridChange,
                    )
                },
            )
            Divider()
            Item(
                title = { Text(text = "水平镜像", kind = CouiTextKind.ItemTitle) },
                summary = { Text(text = "左右翻转画面", kind = CouiTextKind.ItemSummary) },
                trailing = {
                    Switch(
                        checked = mirror,
                        onCheckedChange = onMirrorChange,
                    )
                },
            )
            Divider()
            Item(
                title = { Text(text = "自动旋转", kind = CouiTextKind.ItemTitle) },
                summary = { Text(text = "按探头角度自动转正", kind = CouiTextKind.ItemSummary) },
                trailing = {
                    Switch(
                        checked = autoRotate,
                        onCheckedChange = { onToggleAutoRotate() },
                        enabled = !frozen,
                    )
                },
            )
            Divider()
            Item(
                title = { Text(text = "旋转 90°", kind = CouiTextKind.ItemTitle) },
                summary = { Text(text = "手动旋转，会关闭自动旋转", kind = CouiTextKind.ItemSummary) },
                trailing = {
                    Button(
                        text = "旋转",
                        onClick = { controller.rotateManual() },
                        enabled = !frozen,
                    )
                },
            )
        }

        Group(title = "变焦") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        modifier = Modifier.weight(1f),
                        text = "缩放 ${zoomLabel(zoom)}",
                        kind = CouiTextKind.ItemTitle,
                    )
                    Button(
                        text = "复位",
                        onClick = { onZoomChange(1f) },
                        enabled = zoom > 1.01f,
                    )
                }
                Slider(
                    modifier = Modifier.fillMaxWidth(),
                    value = ((zoom - 1f) / 3f).coerceIn(0f, 1f),
                    onValueChange = { onZoomChange(1f + it * 3f) },
                    dark = true,
                )
                Text(
                    text = "预览上也可以双指缩放和拖动",
                    kind = CouiTextKind.ItemSummary,
                )
            }
            Divider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(1f, 2f, 3f).forEach { level ->
                    Button(
                        modifier = Modifier.weight(1f),
                        text = "${level.roundToInt()}x",
                        onClick = { onZoomChange(level) },
                        style = if (abs(zoom - level) < 0.05f) {
                            CouiButtonStyle.Primary
                        } else {
                            CouiButtonStyle.Secondary
                        },
                    )
                }
            }
        }

        Group(title = "图像效果") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EFFECT_LABELS.forEachIndexed { index, label ->
                    Button(
                        modifier = Modifier.weight(1f),
                        text = label,
                        onClick = { onEffectChange(index) },
                        style = if (effect == index) {
                            CouiButtonStyle.Primary
                        } else {
                            CouiButtonStyle.Secondary
                        },
                    )
                }
            }
        }

        Group(title = "定时拍照") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(0 to "关闭", 3 to "3 秒", 5 to "5 秒").forEach { (seconds, label) ->
                    Button(
                        modifier = Modifier.weight(1f),
                        text = label,
                        onClick = { onTimerChange(seconds) },
                        style = if (timerSeconds == seconds) {
                            CouiButtonStyle.Primary
                        } else {
                            CouiButtonStyle.Secondary
                        },
                    )
                }
            }
        }

        Group(
            title = "实验室",
            footer = "原 App 未公开的设备维护命令，仅部分型号支持。",
        ) {
            Item(
                title = { Text(text = "设备维护与测试", kind = CouiTextKind.ItemTitle) },
                summary = { Text(text = "消毒、马达、镊子、LED、EBrush、重启", kind = CouiTextKind.ItemSummary) },
                trailing = {
                    Button(
                        text = "打开",
                        onClick = onOpenLab,
                        enabled = controller.connected.value,
                    )
                },
            )
        }

        Group(title = "设备") {
            Item(
                title = { Text(text = "设备地址", kind = CouiTextKind.ItemTitle) },
                trailing = { Text(text = host, kind = CouiTextKind.ItemValue) },
            )
            Divider()
            Item(
                title = { Text(text = "电量", kind = CouiTextKind.ItemTitle) },
                trailing = {
                    Text(
                        text = battery?.let {
                            "${it.percent}%${if (it.charging) " · 充电" else ""}"
                        } ?: "--",
                        kind = CouiTextKind.ItemValue,
                    )
                },
            )
            Divider()
            Item(
                title = { Text(text = "画面角度", kind = CouiTextKind.ItemTitle) },
                trailing = { Text(text = "$rotation°", kind = CouiTextKind.ItemValue) },
            )
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun LabSheet(
    visible: MutableState<Boolean>,
    controller: StreamController,
    disinfection: Boolean,
    labBusy: Boolean,
    motorValue: Float,
    onMotorValueChange: (Float) -> Unit,
    tweezerReply: Int?,
    ebrushJson: String,
    onEBrushJsonChange: (String) -> Unit,
    ebrushReplies: List<String>,
    onDanger: (LabDanger) -> Unit,
) {
    BottomSheet(
        visible = visible,
        titleContent = { Text(text = "实验室", kind = CouiTextKind.SheetTitle) },
        leadingButton = CouiSheetButton(onClick = { visible.value = false }, label = "关闭"),
        trailingButton = CouiSheetButton(onClick = { visible.value = false }, label = "完成"),
    ) {
        Group(title = "设备功能", footer = "命令直接发往设备，参数语义以固件为准。") {
            Item(
                title = { Text(text = "消毒", kind = CouiTextKind.ItemTitle) },
                summary = { Text(text = "66 55 · 带消毒模块的型号", kind = CouiTextKind.ItemSummary) },
                trailing = {
                    Switch(
                        checked = disinfection,
                        onCheckedChange = { controller.setDisinfection(it) },
                        enabled = !labBusy,
                    )
                },
            )
            Divider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        modifier = Modifier.weight(1f),
                        text = "马达速度",
                        kind = CouiTextKind.ItemTitle,
                    )
                    Button(
                        text = "应用",
                        onClick = { controller.setMotorSpeed(motorValue.roundToInt()) },
                        enabled = !labBusy,
                    )
                }
                Slider(
                    modifier = Modifier.fillMaxWidth(),
                    value = (motorValue / 100f).coerceIn(0f, 1f),
                    onValueChange = { onMotorValueChange((it * 100f).coerceIn(0f, 100f)) },
                    dark = true,
                )
                Text(
                    text = "66 45 · 当前 ${motorValue.roundToInt()}%",
                    kind = CouiTextKind.ItemSummary,
                )
            }
        }

        Group(title = "镊子") {
            Column(Modifier.padding(16.dp)) {
                Text(text = "触发或查询状态", kind = CouiTextKind.ItemTitle)
                Text(
                    text = tweezerReply?.let { "回包 $it" } ?: "66 40 · 部分型号支持",
                    kind = CouiTextKind.ItemSummary,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 1, 2).forEach { value ->
                        Button(
                            modifier = Modifier.weight(1f),
                            text = "$value",
                            onClick = { controller.triggerTweezers(value) },
                            enabled = !labBusy,
                        )
                    }
                    Button(
                        modifier = Modifier.weight(1f),
                        text = "查询",
                        onClick = { controller.queryTweezers() },
                        enabled = !labBusy,
                        style = CouiButtonStyle.Primary,
                    )
                }
            }
        }

        Group(title = "LED 测试") {
            Column(Modifier.padding(16.dp)) {
                Text(text = "66 3F · 语义未公开，逐项尝试", kind = CouiTextKind.ItemSummary)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LED_PRESETS.forEach { preset ->
                        Button(
                            modifier = Modifier.weight(1f),
                            text = preset.label,
                            onClick = { controller.triggerLed(preset.first, preset.second) },
                            enabled = !labBusy,
                        )
                    }
                }
            }
        }

        Group(title = "EBrush 数据") {
            Column(Modifier.padding(16.dp)) {
                Text(text = "66 46 · 发送 JSON 并收集回包", kind = CouiTextKind.ItemSummary)
                Spacer(Modifier.height(8.dp))
                TextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = ebrushJson,
                    onValueChange = onEBrushJsonChange,
                    placeholder = "{\"cmd\":\"...\"}",
                    minLines = 2,
                    maxLines = 4,
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    text = "发送",
                    onClick = { controller.sendEBrush(ebrushJson) },
                    enabled = !labBusy && ebrushJson.isNotBlank(),
                    style = CouiButtonStyle.Primary,
                )
                if (ebrushReplies.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = ebrushReplies.joinToString("\n").take(800),
                        kind = CouiTextKind.ItemSummary,
                        maxLines = 8,
                    )
                }
            }
        }

        Group(
            title = "危险操作",
            footer = "重启、恢复默认、启动 AP 都会中断当前连接，请确认型号后再使用。",
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        text = "重启",
                        onClick = {
                            onDanger(
                                LabDanger(
                                    title = "重启设备？",
                                    message = "设备会立即断开，需要重新连接 Wi-Fi 并重新进入预览。",
                                    confirmText = "重启",
                                    action = { controller.rebootDevice() },
                                ),
                            )
                        },
                    )
                    Button(
                        modifier = Modifier.weight(1f),
                        text = "恢复默认",
                        onClick = {
                            onDanger(
                                LabDanger(
                                    title = "恢复出厂设置？",
                                    message = "可能清除设备端配置。除非确认设备异常，否则不要执行。",
                                    confirmText = "恢复",
                                    action = { controller.resetDevice() },
                                ),
                            )
                        },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        text = "启动 AP",
                        onClick = {
                            onDanger(
                                LabDanger(
                                    title = "启动设备 AP？",
                                    message = "设备会尝试开启自己的 Wi-Fi 热点，当前连接可能中断。",
                                    confirmText = "启动",
                                    action = { controller.startDeviceAp() },
                                ),
                            )
                        },
                    )
                    Button(
                        modifier = Modifier.weight(1f),
                        text = "可靠性",
                        onClick = { controller.triggerReliability(1) },
                        enabled = !labBusy,
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

private data class LedPreset(val label: String, val first: Int, val second: Int)

private val LED_PRESETS = listOf(
    LedPreset("关", 0, 0),
    LedPreset("A", 1, 0),
    LedPreset("B", 0, 1),
    LedPreset("全开", 1, 1),
)

private val EFFECT_LABELS = listOf("原图", "暖色", "冷色", "黑白")

private data class LabDanger(
    val title: String,
    val message: String,
    val confirmText: String,
    val action: () -> Unit,
)

private fun zoomLabel(zoom: Float): String {
    val value = zoom.coerceIn(1f, 9f)
    return if (abs(value - value.roundToInt()) < 0.05f) {
        "${value.roundToInt()}x"
    } else {
        String.format(Locale.US, "%.1fx", value)
    }
}

private fun formatDuration(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d", safe / 60, safe % 60)
}
