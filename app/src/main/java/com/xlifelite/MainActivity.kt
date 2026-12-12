package com.xlifelite

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.Dialog
import com.xlifelite.ui.AppIcon as Icon
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Footer
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.layout.Scaffold
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiPresets
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBar
import com.xlifelite.core.BebirdDevice
import com.xlifelite.core.Discovery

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

@Composable
private fun MainPage(
    onOpenStream: (String) -> Unit,
    onOpenGallery: () -> Unit,
) {
    val context = LocalContext.current

    var devices by remember { mutableStateOf<List<BebirdDevice>>(emptyList()) }
    var scanning by remember { mutableStateOf(true) }
    var scanTick by remember { mutableIntStateOf(0) }
    var showManualDialog by remember { mutableStateOf(false) }
    var manualIp by remember { mutableStateOf("192.168.4.1") }
    var manualError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(scanTick) {
        scanning = true
        devices = runCatching { Discovery.scan() }.getOrDefault(emptyList())
        scanning = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Xlife Lite",
                        kind = CouiTextKind.TopBar,
                    )
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
            contentPadding = PaddingValues(bottom = 40.dp),
        ) {
            item {
                HeroCard()
            }

            item {
                Button(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(top = 16.dp),
                    onClick = { scanTick++ },
                    enabled = !scanning,
                    style = CouiButtonStyle.Primary,
                ) {
                    if (scanning) {
                        MiniSpinner(color = CouiTheme.contentColor)
                    } else {
                        Icon(
                            modifier = Modifier.size(20.dp),
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (scanning) "正在扫描附近设备…" else "扫描附近设备",
                        kind = CouiTextKind.Button,
                    )
                }
            }

            item {
                Group(
                    title = "设备",
                    footer = when {
                        scanning -> "正在向 Wi-Fi 局域网广播发现请求，请稍候。"
                        devices.isEmpty() ->
                            "没有发现设备。请先在系统设置中连接设备发出的 Wi-Fi，然后再扫描；也可以手动输入设备 IP。"
                        else -> "点击设备即可进入实时画面。设备通常位于 192.168.4.1。"
                    },
                ) {
                    if (devices.isEmpty()) {
                        Item(
                            icon = {
                                Icon(
                                    modifier = Modifier.size(24.dp),
                                    imageVector = if (scanning) {
                                        Icons.Rounded.Search
                                    } else {
                                        Icons.Rounded.ErrorOutline
                                    },
                                    contentDescription = null,
                                )
                            },
                            summary = {
                                Text(
                                    text = if (scanning) "正在广播 66 39 01 01" else "未扫描到在线设备",
                                    kind = CouiTextKind.ItemSummary,
                                )
                            },
                        ) {
                            Text(
                                text = if (scanning) "搜索中…" else "暂无设备",
                                kind = CouiTextKind.ItemTitle,
                            )
                        }
                    } else {
                        devices.forEachIndexed { index, device ->
                            Item(
                                icon = {
                                    Icon(
                                        modifier = Modifier.size(24.dp),
                                        imageVector = Icons.Rounded.CameraAlt,
                                        contentDescription = null,
                                    )
                                },
                                summary = {
                                    Text(
                                        text = "${device.ip} · ${device.summary}",
                                        kind = CouiTextKind.ItemSummary,
                                        maxLines = 2,
                                    )
                                },
                                trailing = {
                                    Icon(
                                        modifier = Modifier.size(20.dp),
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                    )
                                },
                                onClick = { onOpenStream(device.ip) },
                            ) {
                                Text(
                                    text = device.name,
                                    kind = CouiTextKind.ItemTitle,
                                )
                            }
                            if (index != devices.lastIndex) {
                                Divider()
                            }
                        }
                    }
                }
            }

            item {
                Group(title = "连接") {
                    Item(
                        icon = {
                            Icon(
                                modifier = Modifier.size(24.dp),
                                imageVector = Icons.Rounded.Link,
                                contentDescription = null,
                            )
                        },
                        summary = {
                            Text(
                                text = "设备未出现在列表中时使用",
                                kind = CouiTextKind.ItemSummary,
                            )
                        },
                        trailing = {
                            Icon(
                                modifier = Modifier.size(20.dp),
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            manualError = null
                            showManualDialog = true
                        },
                    ) {
                        Text(text = "手动输入 IP", kind = CouiTextKind.ItemTitle)
                    }
                    Divider()
                    Item(
                        icon = {
                            Icon(
                                modifier = Modifier.size(24.dp),
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                            )
                        },
                        summary = {
                            Text(
                                text = "先连接名为 Xlife / Bebird 的热点",
                                kind = CouiTextKind.ItemSummary,
                            )
                        },
                        trailing = {
                            Icon(
                                modifier = Modifier.size(20.dp),
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                        },
                    ) {
                        Text(text = "打开 Wi-Fi 设置", kind = CouiTextKind.ItemTitle)
                    }
                    Divider()
                    Item(
                        icon = {
                            Icon(
                                modifier = Modifier.size(24.dp),
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = null,
                            )
                        },
                        summary = {
                            Text(
                                text = "查看已保存的照片与录像",
                                kind = CouiTextKind.ItemSummary,
                            )
                        },
                        trailing = {
                            Icon(
                                modifier = Modifier.size(20.dp),
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                            )
                        },
                        onClick = onOpenGallery,
                    ) {
                        Text(text = "本地相册", kind = CouiTextKind.ItemTitle)
                    }
                }
            }

            item {
                Group(title = "关于") {
                    Item(
                        icon = {
                            Icon(
                                modifier = Modifier.size(24.dp),
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                            )
                        },
                        summary = {
                            Text(
                                text = "重新扫描会用新的 UDP socket 广播，不会影响已连接设备。",
                                kind = CouiTextKind.ItemSummary,
                            )
                        },
                    ) {
                        Text(text = "设备发现", kind = CouiTextKind.ItemTitle)
                    }
                }
            }

            item {
                Footer(
                    text = "Xlife Lite 是第三方本地替代客户端，不包含原厂账号、云相册、推送与固件升级。所有画面与文件只保存在本机。",
                )
            }
        }
    }

    if (showManualDialog) {
        Dialog(
            onDismissRequest = { showManualDialog = false },
            title = "手动连接",
            message = "输入设备在局域网中的 IPv4 地址，通常是 192.168.4.1。",
            confirmAction = CouiDialogAction(
                text = "连接",
                style = CouiButtonStyle.Primary,
                onClick = {
                    val ip = manualIp.trim()
                    if (isValidIpv4(ip)) {
                        showManualDialog = false
                        onOpenStream(ip)
                    } else {
                        manualError = "IP 格式不正确，请输入例如 192.168.4.1"
                    }
                },
            ),
            dismissAction = CouiDialogAction(
                text = "取消",
                onClick = { showManualDialog = false },
            ),
        ) {
            TextField(
                modifier = Modifier.fillMaxWidth(),
                value = manualIp,
                onValueChange = {
                    manualIp = it
                    manualError = null
                },
                title = "设备 IP",
                placeholder = "192.168.4.1",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            if (manualError != null) {
                Text(
                    modifier = Modifier.padding(top = 8.dp),
                    text = manualError!!,
                    kind = CouiTextKind.ItemSummary,
                    color = Color(0xFFE5484D),
                )
            }
        }
    }

}

@Composable
private fun HeroCard() {
    val accent = CouiTheme.colorScheme.accent
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.95f),
                        accent.copy(alpha = 0.62f),
                        Color(0xFF0E2A2E),
                    ),
                ),
            )
            .padding(22.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        modifier = Modifier.size(26.dp),
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = null,
                        tint = Color.White,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Xlife Lite",
                    kind = CouiTextKind.HomeTitle,
                    color = Color.White,
                )
            }
            Text(
                text = "Bebird 可视采耳仪 · 局域网直连",
                kind = CouiTextKind.ItemTitle,
                color = Color.White.copy(alpha = 0.9f),
            )
            Text(
                text = "无需账号，不上传云端，画面只留在本机。",
                kind = CouiTextKind.ItemSummary,
                color = Color.White.copy(alpha = 0.72f),
            )
        }
    }
}

@Composable
private fun MiniSpinner(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = 2.2.dp.toPx()
        drawArc(
            color = color,
            startAngle = -90f,
            sweepAngle = 280f,
            useCenter = false,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}

private fun isValidIpv4(value: String): Boolean {
    val parts = value.split(".")
    if (parts.size != 4) return false
    return parts.all { part ->
        val number = part.toIntOrNull() ?: return@all false
        number in 0..255 && part.isNotEmpty()
    }
}
