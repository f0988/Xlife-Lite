package com.xlifelite

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Footer
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.layout.Scaffold
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiPresets
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBar
import com.xlifelite.core.BebirdDevice
import com.xlifelite.core.Discovery
import com.xlifelite.ui.AppIcon
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            CouiTheme(
                darkTheme = dark,
                colorScheme = if (dark) CouiPresets.Dark else CouiPresets.Light,
            ) {
                MainPage(
                    onOpenStream = { ip ->
                        startActivity(
                            Intent(this, StreamActivity::class.java)
                                .putExtra(StreamActivity.EXTRA_HOST, ip),
                        )
                    },
                    onOpenGallery = {
                        startActivity(Intent(this, GalleryActivity::class.java))
                    },
                )
            }
        }
    }
}

/** 首页连接状态。 */
private sealed interface LinkState {
    data object Idle : LinkState
    data object NoWifi : LinkState
    data object Searching : LinkState
    data object NotFound : LinkState
    data class Found(val devices: List<BebirdDevice>, val autoIp: String?) : LinkState
}

@Composable
private fun MainPage(
    onOpenStream: (String) -> Unit,
    onOpenGallery: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val prefs = remember(context) {
        context.getSharedPreferences("xlife_lite", Context.MODE_PRIVATE)
    }

    var autoEnter by remember { mutableStateOf(prefs.getBoolean(KEY_AUTO_ENTER, true)) }
    var state by remember { mutableStateOf<LinkState>(LinkState.Idle) }
    var scanTick by remember { mutableIntStateOf(0) }
    var autoOpened by rememberSaveable { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var manualIp by remember { mutableStateOf("192.168.4.1") }
    var manualError by remember { mutableStateOf<String?>(null) }

    val openWifiSettings = {
        runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
        Unit
    }

    // 手动点击也置位，避免自动进入的延迟协程随后再启动一次画面页。
    val openStream: (String) -> Unit = { ip ->
        autoOpened = true
        onOpenStream(ip)
    }

    LaunchedEffect(scanTick) {
        state = LinkState.Searching
        val result = runCatching { Discovery.scan(context) }.getOrNull()
        state = when {
            result == null || result.link == null -> LinkState.NoWifi
            result.devices.isEmpty() -> LinkState.NotFound
            else -> LinkState.Found(result.devices, result.autoConnectIp)
        }
    }

    // 找到设备后自动进入一次；中途被重新扫描打断也不会丢，因为这里只在真正跳转时才置位。
    LaunchedEffect(state) {
        val found = state as? LinkState.Found ?: return@LaunchedEffect
        if (!autoEnter || autoOpened) return@LaunchedEffect
        val ip = found.autoIp ?: found.devices.firstOrNull()?.ip ?: return@LaunchedEffect
        delay(450)
        if (!autoOpened) {
            openStream(ip)
        }
    }

    // 从系统 Wi-Fi 设置返回时自动重扫一次；已有设备时不打扰当前页面。
    val currentState by rememberUpdatedState(state)
    DisposableEffect(activity) {
        val observer = object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                val value = currentState
                if (value is LinkState.NoWifi || value is LinkState.NotFound) {
                    scanTick++
                }
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }

    // 用户在通知栏直接切换 Wi-Fi 时也能立刻重新识别，不必退出应用。
    DisposableEffect(context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scanTick++
            }

            override fun onLost(network: Network) {
                scanTick++
            }
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        runCatching { manager?.registerNetworkCallback(request, callback) }
        onDispose { runCatching { manager?.unregisterNetworkCallback(callback) } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(text = "Xlife Lite", kind = CouiTextKind.TopBar)
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            item {
                ConnectionGroup(
                    state = state,
                    autoEnter = autoEnter,
                    onAutoEnterChange = {
                        autoEnter = it
                        prefs.edit().putBoolean(KEY_AUTO_ENTER, it).apply()
                    },
                    onScan = { scanTick++ },
                )
            }

            item {
                when (val value = state) {
                    is LinkState.NoWifi -> Button(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(top = 8.dp),
                        text = "打开 Wi-Fi 设置",
                        onClick = { openWifiSettings() },
                        style = CouiButtonStyle.Primary,
                    )

                    is LinkState.Found -> Button(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(top = 8.dp),
                        text = "进入实时画面",
                        onClick = {
                            val ip = value.autoIp ?: value.devices.firstOrNull()?.ip
                            if (ip != null) openStream(ip)
                        },
                        style = CouiButtonStyle.Primary,
                    )

                    else -> Spacer(Modifier.height(0.dp))
                }
            }

            val found = state as? LinkState.Found
            if (found != null && found.devices.isNotEmpty()) {
                item {
                    DeviceGroup(
                        devices = found.devices,
                        onConnect = openStream,
                    )
                }
            }

            item {
                Group(title = "本地文件") {
                    Item(
                        icon = {
                            AppIcon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        title = { Text(text = "本地相册", kind = CouiTextKind.ItemTitle) },
                        summary = { Text(text = "查看拍照与录像", kind = CouiTextKind.ItemSummary) },
                        trailing = {
                            AppIcon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = CouiTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        onClick = onOpenGallery,
                    )
                    Divider(startIndent = 56.dp)
                    Item(
                        icon = {
                            AppIcon(
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        title = { Text(text = "打开 Wi-Fi 设置", kind = CouiTextKind.ItemTitle) },
                        summary = { Text(text = "连接或切换采耳仪热点", kind = CouiTextKind.ItemSummary) },
                        trailing = {
                            AppIcon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = CouiTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        onClick = { openWifiSettings() },
                    )
                }
            }

            item {
                Group(
                    title = "高级",
                    footer = "正常使用时不需要填写地址：手机连上采耳仪热点后，应用会自动识别设备。",
                ) {
                    Item(
                        icon = {
                            AppIcon(
                                imageVector = Icons.Rounded.Link,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        title = { Text(text = "手动指定设备地址", kind = CouiTextKind.ItemTitle) },
                        summary = { Text(text = "仅在自动连接失败时使用", kind = CouiTextKind.ItemSummary) },
                        trailing = {
                            AppIcon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = CouiTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        onClick = {
                            manualError = null
                            showManualDialog = true
                        },
                    )
                }
            }

            item {
                Footer(
                    text = "Xlife Lite 是第三方本地替代客户端，不包含原厂账号、云相册、推送与固件升级。所有画面与文件只保存在本机。",
                )
            }
        }
    }

    Dialog(
        visible = showManualDialog,
        onDismissRequest = { showManualDialog = false },
        title = "手动连接",
        message = "输入采耳仪的局域网地址，多数设备是 192.168.4.1。自动识别成功时不需要使用这里。",
        confirmAction = CouiDialogAction(
            text = "连接",
            onClick = {
                val ip = manualIp.trim()
                if (isValidIpv4(ip)) {
                    showManualDialog = false
                    openStream(ip)
                } else {
                    manualError = "地址格式不正确，请输入例如 192.168.4.1"
                }
            },
            style = CouiButtonStyle.Primary,
        ),
        dismissAction = CouiDialogAction(
            text = "取消",
            onClick = { showManualDialog = false },
        ),
    ) {
        TextField(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            value = manualIp,
            onValueChange = {
                manualIp = it
                manualError = null
            },
            title = "设备地址",
            placeholder = "192.168.4.1",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        manualError?.let { message ->
            Text(
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .padding(top = 8.dp),
                text = message,
                kind = CouiTextKind.ItemSummary,
                color = Color(0xFFE5484D),
            )
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun ConnectionGroup(
    state: LinkState,
    autoEnter: Boolean,
    onAutoEnterChange: (Boolean) -> Unit,
    onScan: () -> Unit,
) {
    val searching = state is LinkState.Searching
    val statusText = when (state) {
        LinkState.Idle -> "准备就绪"
        LinkState.NoWifi -> "未连接 Wi-Fi"
        LinkState.Searching -> "正在自动查找设备…"
        is LinkState.Found -> "已找到 ${state.devices.size} 台设备"
        LinkState.NotFound -> "未找到设备"
    }
    val valueText = when (state) {
        is LinkState.Found -> "已就绪"
        LinkState.NoWifi -> "去连接"
        LinkState.NotFound -> "可重试"
        else -> ""
    }
    val footer = when (state) {
        LinkState.NoWifi -> "先在系统 Wi-Fi 中连接采耳仪热点（名称通常含 Xlife / Bebird），回到应用会自动识别。"
        LinkState.NotFound -> "当前 Wi-Fi 下没有找到设备。确认连的是采耳仪热点而不是家里的 Wi-Fi，并保持设备开机。"
        is LinkState.Found -> "自动识别成功，不需要手动输入地址。"
        else -> "连接设备热点后，应用会自动找到设备并进入实时画面。"
    }

    Group(title = "连接", footer = footer) {
        Item(
            icon = {
                AppIcon(
                    imageVector = Icons.Rounded.Wifi,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            },
            title = { Text(text = "设备 Wi-Fi", kind = CouiTextKind.ItemTitle) },
            summary = { Text(text = statusText, kind = CouiTextKind.ItemSummary) },
            trailing = { Text(text = valueText, kind = CouiTextKind.ItemValue) },
        )
        Divider(startIndent = 56.dp)
        Item(
            title = { Text(text = "自动进入画面", kind = CouiTextKind.ItemTitle) },
            summary = { Text(text = "连上设备热点后直接打开实时画面", kind = CouiTextKind.ItemSummary) },
            trailing = {
                Switch(
                    checked = autoEnter,
                    onCheckedChange = onAutoEnterChange,
                )
            },
        )
        Divider()
        Item(
            title = { Text(text = "重新搜索", kind = CouiTextKind.ItemTitle) },
            summary = { Text(text = "手动触发一次设备扫描", kind = CouiTextKind.ItemSummary) },
            trailing = {
                Button(
                    text = if (searching) "搜索中" else "搜索",
                    onClick = onScan,
                    enabled = !searching,
                )
            },
        )
    }
}

@Composable
private fun DeviceGroup(
    devices: List<BebirdDevice>,
    onConnect: (String) -> Unit,
) {
    Group(title = "发现的设备") {
        devices.forEachIndexed { index, device ->
            Item(
                icon = {
                    AppIcon(
                        imageVector = Icons.Rounded.Videocam,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                },
                title = { Text(text = device.name, kind = CouiTextKind.ItemTitle) },
                summary = { Text(text = device.summary, kind = CouiTextKind.ItemSummary) },
                trailing = {
                    Button(
                        text = "连接",
                        onClick = { onConnect(device.ip) },
                        style = CouiButtonStyle.Primary,
                    )
                },
            )
            if (index != devices.lastIndex) {
                Divider(startIndent = 56.dp)
            }
        }
    }
}

private const val KEY_AUTO_ENTER = "auto_enter"

private fun isValidIpv4(value: String): Boolean {
    val parts = value.split(".")
    if (parts.size != 4) return false
    return parts.all { part ->
        val number = part.toIntOrNull() ?: return@all false
        number in 0..255 && part.isNotEmpty()
    }
}
