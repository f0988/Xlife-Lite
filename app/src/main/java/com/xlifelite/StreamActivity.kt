package com.xlifelite

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.draw.alpha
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
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.Dialog
import com.xlifelite.ui.AppIcon as Icon
import com.itos.coui.slider.Slider
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiPresets
import com.itos.coui.theme.CouiTheme
import com.xlifelite.core.StreamController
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

    val bitmap by controller.bitmap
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
    val motorSpeed by controller.motorSpeed
    val tweezerReply by controller.tweezerReply
    val ebrushReplies by controller.ebrushReplies
    val labBusy by controller.labBusy

    var showLab by remember { mutableStateOf(false) }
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
        CameraPreview(
            bitmap = bitmap,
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

        if (bitmap == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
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
                    text = "请确认手机已连接设备发出的 Wi-Fi",
                    kind = CouiTextKind.ItemSummary,
                    color = Color.White.copy(alpha = 0.55f),
                )
            }
        }

        if (countdown > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(104.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "$countdown",
                    kind = CouiTextKind.HomeTitle,
                    color = Color.White,
                )
            }
        }

        // 顶部信息层
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.74f), Color.Transparent),
                    ),
                )
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(
                icon = Icons.Rounded.ArrowBack,
                description = "返回",
                onClick = onBack,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = host,
                    kind = CouiTextKind.ItemTitle,
                    color = Color.White,
                )
                Text(
                    text = when {
                        frozen -> "画面已冻结 · 角度已锁定"
                        connected -> "已连接 · ${fps} FPS"
                        else -> status
                    },
                    kind = CouiTextKind.ItemSummary,
                    color = if (frozen) {
                        CouiTheme.colorScheme.accent
                    } else {
                        Color.White.copy(alpha = 0.6f)
                    },
                    maxLines = 1,
                )
            }
            BatteryPill(
                percent = battery?.percent,
                charging = battery?.charging == true,
            )
            Spacer(Modifier.width(8.dp))
            CircleIconButton(
                icon = if (locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                description = if (locked) "解锁" else "锁定屏幕",
                onClick = {
                    locked = !locked
                    if (locked) countdown = 0
                },
            )
        }

        // 底部控制层
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                .background(Color(0xF214171A))
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
                        text = "角度 ${displayRotation}° · ${fps} FPS",
                        kind = CouiTextKind.ItemSummary,
                        color = Color.White.copy(alpha = 0.52f),
                        maxLines = 1,
                    )
                }
                EffectChips(
                    selected = effect,
                    onSelect = {
                        effect = it
                        controller.setEffect(it)
                    },
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ToolChip(
                    icon = if (frozen) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    label = if (frozen) "解冻" else "冻结",
                    active = frozen,
                    enabled = bitmap != null && !recording,
                    onClick = { controller.toggleFreeze() },
                )
                ToolChip(
                    icon = Icons.Rounded.ZoomIn,
                    label = zoomLabel(zoom),
                    active = zoom > 1.05f,
                    enabled = bitmap != null,
                    onClick = {
                        zoom = when {
                            zoom < 1.5f -> 2f
                            zoom < 2.5f -> 3f
                            else -> 1f
                        }
                        pan = Offset.Zero
                    },
                )
                ToolChip(
                    icon = Icons.Rounded.GridOn,
                    label = "网格",
                    active = showGrid,
                    onClick = { showGrid = !showGrid },
                )
                ToolChip(
                    icon = Icons.Rounded.Timer,
                    label = if (timerSeconds == 0) "定时" else "${timerSeconds}s",
                    active = timerSeconds > 0,
                    onClick = {
                        timerSeconds = when (timerSeconds) {
                            0 -> 3
                            3 -> 5
                            else -> 0
                        }
                        countdown = 0
                    },
                )
                ToolChip(
                    icon = Icons.Rounded.Science,
                    label = "实验室",
                    enabled = connected,
                    onClick = {
                        motorValue = controller.motorSpeed.value.toFloat()
                        showLab = true
                    },
                )
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                RecordButton(
                    recording = recording,
                    enabled = bitmap != null && !frozen,
                    onClick = { controller.toggleRecording() },
                )

                RoundAction(
                    icon = Icons.Rounded.CameraAlt,
                    label = "拍照",
                    enabled = bitmap != null,
                    onClick = {
                        when {
                            countdown > 0 -> countdown = 0
                            timerSeconds > 0 -> countdown = timerSeconds
                            else -> takePhotoNow()
                        }
                    },
                )

                Spacer(Modifier.weight(1f))

                RoundAction(
                    icon = Icons.Rounded.RotateRight,
                    label = "旋转",
                    enabled = !frozen,
                    onClick = { controller.rotateManual() },
                )
                RoundAction(
                    icon = Icons.Rounded.Flip,
                    label = "镜像",
                    active = mirror,
                    onClick = { mirror = !mirror },
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Switch(
                        checked = autoRotate,
                        onCheckedChange = { controller.toggleAutoRotate() },
                        dark = true,
                        enabled = !frozen,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "自动",
                        kind = CouiTextKind.ItemSummary,
                        color = Color.White.copy(alpha = 0.55f),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    modifier = Modifier.size(20.dp),
                    imageVector = Icons.Rounded.LightMode,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.7f),
                )
                Spacer(Modifier.width(10.dp))
                Slider(
                    modifier = Modifier.weight(1f),
                    value = (brightness / 100f).coerceIn(0f, 1f),
                    onValueChange = { brightness = (it * 100f).coerceIn(0f, 100f) },
                    onValueChangeFinished = {
                        controller.setBrightness(brightness.roundToInt())
                    },
                    dark = true,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "${brightness.roundToInt()}%",
                    kind = CouiTextKind.ItemSummary,
                    color = Color.White.copy(alpha = 0.72f),
                )
            }
        }

        // 全屏防误触遮罩：采耳时手掌容易碰到屏幕。
        if (locked) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f))
                    .clickable(role = Role.Button) { locked = false },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        modifier = Modifier.size(28.dp),
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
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
    }

    if (showLab) {
        Dialog(
            onDismissRequest = { showLab = false },
            title = "实验室",
            message = "原 App 未公开的设备维护命令，仅部分型号支持。操作会直接发送到设备，请确认型号后再使用。",
            confirmAction = CouiDialogAction(
                text = "关闭",
                style = CouiButtonStyle.Primary,
                onClick = { showLab = false },
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                LabRow("消毒", "66 55 · 部分型号支持") {
                    Switch(
                        checked = disinfection,
                        onCheckedChange = { controller.setDisinfection(it) },
                        enabled = !labBusy,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LabRow("马达速度", "66 45 · 当前 ${motorValue.roundToInt()}%") {
                        ToolChip(
                            icon = Icons.Rounded.Send,
                            label = "应用",
                            enabled = !labBusy,
                            onClick = { controller.setMotorSpeed(motorValue.roundToInt()) },
                        )
                    }
                    Slider(
                        value = (motorValue / 100f).coerceIn(0f, 1f),
                        onValueChange = { motorValue = (it * 100f).coerceIn(0f, 100f) },
                        dark = true,
                    )
                }

                LabRow(
                    "镊子",
                    tweezerReply?.let { "回包 $it" } ?: "66 40 · 触发或查询状态",
                ) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("0", "1", "2").forEach { value ->
                            ToolChip(
                                icon = Icons.Rounded.Send,
                                label = value,
                                enabled = !labBusy,
                                onClick = { controller.triggerTweezers(value.toInt()) },
                            )
                        }
                        ToolChip(
                            icon = Icons.Rounded.Science,
                            label = "查询",
                            enabled = !labBusy,
                            onClick = { controller.queryTweezers() },
                        )
                    }
                }

                LabRow("LED 测试", "66 3F · 语义未公开，逐项尝试") {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            "关" to (0 to 0),
                            "A" to (1 to 0),
                            "B" to (0 to 1),
                            "全开" to (1 to 1),
                        ).forEach { (label, pair) ->
                            ToolChip(
                                icon = Icons.Rounded.LightMode,
                                label = label,
                                enabled = !labBusy,
                                onClick = { controller.triggerLed(pair.first, pair.second) },
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabRow("EBrush 数据", "66 46 · 发送 JSON 并收集回包") {
                        ToolChip(
                            icon = Icons.Rounded.Send,
                            label = "发送",
                            enabled = !labBusy && ebrushJson.isNotBlank(),
                            onClick = { controller.sendEBrush(ebrushJson) },
                        )
                    }
                    TextField(
                        value = ebrushJson,
                        onValueChange = { ebrushJson = it },
                        placeholder = "{\"cmd\":\"...\"}",
                        minLines = 2,
                        maxLines = 4,
                    )
                    if (ebrushReplies.isNotEmpty()) {
                        Text(
                            text = ebrushReplies.joinToString("\n").take(800),
                            kind = CouiTextKind.ItemSummary,
                            maxLines = 8,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(text = "危险操作", kind = CouiTextKind.GroupTitle)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ToolChip(
                            icon = Icons.Rounded.RotateRight,
                            label = "重启",
                            onClick = {
                                showLab = false
                                labDanger = LabDanger(
                                    title = "重启设备？",
                                    message = "设备会立即断开，需要重新连接 Wi-Fi 并重新进入预览。",
                                    confirmText = "重启",
                                    action = { controller.rebootDevice() },
                                )
                            },
                        )
                        ToolChip(
                            icon = Icons.Rounded.Refresh,
                            label = "恢复默认",
                            onClick = {
                                showLab = false
                                labDanger = LabDanger(
                                    title = "恢复出厂设置？",
                                    message = "可能清除设备端配置。除非确认设备异常，否则不要执行。",
                                    confirmText = "恢复",
                                    action = { controller.resetDevice() },
                                )
                            },
                        )
                        ToolChip(
                            icon = Icons.Rounded.WifiTethering,
                            label = "启动 AP",
                            onClick = {
                                showLab = false
                                labDanger = LabDanger(
                                    title = "启动设备 AP？",
                                    message = "设备会尝试开启自己的 Wi-Fi 热点，当前连接可能中断。",
                                    confirmText = "启动",
                                    action = { controller.startDeviceAp() },
                                )
                            },
                        )
                        ToolChip(
                            icon = Icons.Rounded.PowerSettingsNew,
                            label = "可靠性",
                            enabled = !labBusy,
                            onClick = { controller.triggerReliability(1) },
                        )
                    }
                }
            }
        }
    }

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
private fun LabRow(
    title: String,
    subtitle: String? = null,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, kind = CouiTextKind.ItemTitle)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    kind = CouiTextKind.ItemSummary,
                    color = CouiTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

private data class LabDanger(
    val title: String,
    val message: String,
    val confirmText: String,
    val action: () -> Unit,
)

@Composable
private fun BatteryPill(percent: Int?, charging: Boolean) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            modifier = Modifier.size(16.dp),
            imageVector = if (charging) {
                Icons.Rounded.BatteryChargingFull
            } else {
                Icons.Rounded.BatteryFull
            },
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.86f),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = percent?.let { "$it%" } ?: "--",
            kind = CouiTextKind.ItemSummary,
            color = Color.White.copy(alpha = 0.86f),
        )
    }
}

@Composable
private fun CircleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.35f))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            modifier = Modifier.size(22.dp),
            imageVector = icon,
            contentDescription = description,
            tint = Color.White,
        )
    }
}

@Composable
private fun RoundAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val accent = CouiTheme.colorScheme.accent
    Column(
        modifier = Modifier.alpha(if (enabled) 1f else 0.35f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (active) accent else Color.White.copy(alpha = 0.09f))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                modifier = Modifier.size(23.dp),
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            kind = CouiTextKind.ItemSummary,
            color = Color.White.copy(alpha = 0.55f),
        )
    }
}

@Composable
private fun RecordButton(
    recording: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(68.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(CircleShape)
            .border(2.dp, Color.White.copy(alpha = 0.8f), CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .then(
                    if (recording) {
                        Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(7.dp))
                    } else {
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                    },
                )
                .background(Color(0xFFFF4D4F)),
        )
    }
}

@Composable
private fun EffectChips(
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val accent = CouiTheme.colorScheme.accent
    val options = listOf("原图" to 0, "暖色" to 1, "冷色" to 2, "黑白" to 3)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (label, value) ->
            val isSelected = selected == value
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (isSelected) accent else Color.White.copy(alpha = 0.08f))
                    .clickable(role = Role.Button) { onSelect(value) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = label,
                    kind = CouiTextKind.ItemSummary,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun ToolChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val accent = CouiTheme.colorScheme.accent
    Row(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.36f)
            .clip(CircleShape)
            .background(
                if (active) accent.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.07f),
            )
            .border(
                width = 1.dp,
                color = if (active) accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.08f),
                shape = CircleShape,
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            modifier = Modifier.size(16.dp),
            imageVector = icon,
            contentDescription = null,
            tint = if (active) accent else Color.White.copy(alpha = 0.72f),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            kind = CouiTextKind.ItemSummary,
            color = if (active) accent else Color.White.copy(alpha = 0.86f),
            maxLines = 1,
        )
    }
}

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
