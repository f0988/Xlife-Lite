package com.xlifelite

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
                    text = if (scanning) "正在扫描附近设备…" else "扫描附近设备",
                    onClick = { scanTick++ },
                    enabled = !scanning,
                    style = CouiButtonStyle.Primary,
                )
            }

            item {
                Group(
                    title = "设备",
                ) {
                    Text(
                        text = "设备列表",
                        kind = CouiTextKind.GroupTitle,
                    )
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
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                        },
                    ) {
                        Text(text = "打开 Wi-Fi 设置", kind = CouiTextKind.ItemTitle)
                    }
                    Divider()
                    Item(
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
                onClick = {
                    val ip = manualIp.trim()
                    if (isValidIpv4(ip)) {
                        showManualDialog = false
                        onOpenStream(ip)
                    } else {
                        manualError = "IP 格式不正确，请输入例如 192.168.4.1"
                    }
                },
                enabled = true,
                style = CouiButtonStyle.Primary,
                colors = com.itos.coui.button.CouiButtonColors(
                    0xFFFFFFFF, 0xFFFFFFFF, 0xFFB0B0B0, 0xFFB0B0B0
                ),
            ),
            dismissAction = CouiDialogAction(
                text = "取消",
                onClick = { showManualDialog = false },
                enabled = true,
                style = CouiButtonStyle.Primary,
                colors = com.itos.coui.button.CouiButtonColors(
                    0xFFFFFFFF, 0xFFFFFFFF, 0xFFB0B0B0, 0xFFB0B0B0
                ),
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

private fun isValidIpv4(value: String): Boolean {
    val parts = value.split(".")
    if (parts.size != 4) return false
    return parts.all { part ->
        val number = part.toIntOrNull() ?: return@all false
        number in 0..255 && part.isNotEmpty()
    }
}
