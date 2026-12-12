package com.xlifelite.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Bebird 设备发现与自动定位。
 *
 * 设备开机后作为 Wi-Fi AP 出现，手机连上后设备就是网关（常见 192.168.4.1）。
 * 这里不再依赖“用户输入 IP”：
 *
 * 1. 读取当前 Wi-Fi 的本机地址、前缀和网关；
 * 2. 把 UDP socket **绑定到 Wi-Fi 网卡地址**再发广播，避免广播从移动数据网卡出去；
 * 3. 同时向网关、定向广播、255.255.255.255 和 192.168.4.1 发送 `66 39 01 01`；
 * 4. 若设备不回应发现包，直接向候选地址的 58080 发送 `20 36` 做视频握手兜底。
 */
object Discovery {

    const val COMMAND_PORT = 58090
    const val VIDEO_PORT = 58080

    private val START_CONF = byteArrayOf(0x66, 0x39, 0x01, 0x01)
    private val START_VIDEO = byteArrayOf(0x20, 0x36)
    private val STOP_VIDEO = byteArrayOf(0x20, 0x37)

    /** 当前 Wi-Fi 的 IPv4 链路信息。 */
    data class WifiLink(
        val local: Inet4Address,
        val prefixLength: Int,
        val gateway: Inet4Address?,
        val localIp: String,
        val gatewayIp: String?,
    )

    data class ScanResult(
        val link: WifiLink?,
        val devices: List<BebirdDevice>,
        /** 建议自动进入的设备地址；为空表示没找到。 */
        val autoConnectIp: String?,
    )

    /**
     * 扫描当前 Wi-Fi 下的设备。
     *
     * 全程在 IO 线程执行；没有连接 Wi-Fi 时返回 `link == null`，界面据此提示去连热点。
     */
    suspend fun scan(context: Context, timeoutMs: Long = 1800L): ScanResult =
        withContext(Dispatchers.IO) {
            val link = wifiLink(context)
                ?: return@withContext ScanResult(link = null, devices = emptyList(), autoConnectIp = null)

            val found = LinkedHashMap<String, BebirdDevice>()
            val socket = openWifiSocket(link)
                ?: return@withContext ScanResult(link, emptyList(), null)

            try {
                val targets = buildList<InetAddress> {
                    link.gateway?.let { add(it) }
                    directedBroadcast(link.local, link.prefixLength)?.let { add(it) }
                    runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()?.let { add(it) }
                    runCatching { InetAddress.getByName("192.168.4.1") }.getOrNull()?.let { add(it) }
                }.distinctBy { it.hostAddress }

                val deadline = System.currentTimeMillis() + timeoutMs
                var nextSendAt = 0L
                val buffer = ByteArray(4096)

                while (System.currentTimeMillis() < deadline) {
                    val now = System.currentTimeMillis()
                    if (now >= nextSendAt) {
                        for (target in targets) {
                            runCatching {
                                socket.send(
                                    DatagramPacket(START_CONF, START_CONF.size, target, COMMAND_PORT),
                                )
                            }
                        }
                        nextSendAt = now + 600L
                    }

                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: Exception) {
                        break
                    }

                    val ip = packet.address?.hostAddress ?: continue
                    if (packet.length <= 0) continue
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                    found[ip] = parse(ip, text)
                }
            } finally {
                runCatching { socket.close() }
            }

            if (found.isNotEmpty()) {
                val devices = found.values.sortedByDescending { it.ip == link.gatewayIp }
                return@withContext ScanResult(link, devices, devices.first().ip)
            }

            // 部分固件不回应发现广播，但视频端口是通的：用 20 36 握手确认设备。
            val candidates = listOfNotNull(link.gatewayIp, "192.168.4.1").distinct()
            for (ip in candidates) {
                if (probeVideo(link, ip)) {
                    val device = BebirdDevice(
                        ip = ip,
                        name = "Xlife 采耳仪",
                        summary = "视频通道已响应 · $ip",
                        raw = "",
                    )
                    return@withContext ScanResult(link, listOf(device), ip)
                }
            }

            ScanResult(link, emptyList(), null)
        }

    /** 读取当前 Wi-Fi 的 IPv4 地址与网关，不需要定位权限。 */
    @Suppress("DEPRECATION")
    fun wifiLink(context: Context): WifiLink? {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = manager.allNetworks.firstOrNull { candidate ->
            manager.getNetworkCapabilities(candidate)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } ?: return null

        val linkProperties = manager.getLinkProperties(network) ?: return null
        val linkAddress = linkProperties.linkAddresses.firstOrNull { it.address is Inet4Address }
            ?: return null
        val local = linkAddress.address as Inet4Address
        val prefix = linkAddress.prefixLength.takeIf { it in 1..32 } ?: 24

        val routeGateway = linkProperties.routes
            .firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway as? Inet4Address
        val dhcpGateway = runCatching {
            val wifi = appContext.getSystemService(WifiManager::class.java)
            val raw = wifi?.dhcpInfo?.gateway ?: 0
            if (raw == 0) null else intToInet4(raw)
        }.getOrNull()
        val gateway = routeGateway ?: dhcpGateway

        return WifiLink(
            local = local,
            prefixLength = prefix,
            gateway = gateway,
            localIp = local.hostAddress.orEmpty(),
            gatewayIp = gateway?.hostAddress,
        )
    }

    /**
     * 绑定到 Wi-Fi 本机地址的 UDP socket。
     *
     * 关键点：不绑定的话，广播会走系统默认网络（常常是移动数据），设备永远收不到。
     */
    private fun openWifiSocket(link: WifiLink): DatagramSocket? = runCatching {
        DatagramSocket(null).apply {
            reuseAddress = true
            bind(InetSocketAddress(link.local, 0))
            broadcast = true
            soTimeout = 220
        }
    }.getOrNull()

    /** 向候选地址发送开始推流命令，能收到任意回包就说明是设备。 */
    private fun probeVideo(link: WifiLink, ip: String, timeoutMs: Int = 1100): Boolean =
        runCatching {
            DatagramSocket(null).use { socket ->
                socket.bind(InetSocketAddress(link.local, 0))
                socket.soTimeout = timeoutMs
                socket.connect(InetAddress.getByName(ip), VIDEO_PORT)
                socket.send(DatagramPacket(START_VIDEO, START_VIDEO.size))
                val buffer = ByteArray(2048)
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                runCatching {
                    socket.send(DatagramPacket(STOP_VIDEO, STOP_VIDEO.size))
                }
                packet.length > 0
            }
        }.getOrDefault(false)

    private fun directedBroadcast(local: Inet4Address, prefixLength: Int): Inet4Address? =
        runCatching {
            var address = 0
            for (byte in local.address) {
                address = (address shl 8) or (byte.toInt() and 0xFF)
            }
            val mask = if (prefixLength == 0) 0 else -1 shl (32 - prefixLength)
            val broadcast = (address and mask) or mask.inv()
            InetAddress.getByAddress(
                byteArrayOf(
                    ((broadcast ushr 24) and 0xFF).toByte(),
                    ((broadcast ushr 16) and 0xFF).toByte(),
                    ((broadcast ushr 8) and 0xFF).toByte(),
                    (broadcast and 0xFF).toByte(),
                ),
            ) as Inet4Address
        }.getOrNull()

    private fun intToInet4(value: Int): Inet4Address {
        val bytes = byteArrayOf(
            (value and 0xFF).toByte(),
            ((value ushr 8) and 0xFF).toByte(),
            ((value ushr 16) and 0xFF).toByte(),
            ((value ushr 24) and 0xFF).toByte(),
        )
        return InetAddress.getByAddress(bytes) as Inet4Address
    }

    private fun parse(ip: String, text: String): BebirdDevice {
        val json = runCatching { JSONObject(text) }.getOrNull()
        val candidates = listOf(
            "model_name", "modelName", "model", "device_name", "deviceName",
            "cam_devid", "cam_chipid", "name",
        )
        val rawName = candidates.firstNotNullOfOrNull { key ->
            json?.optString(key)?.takeIf { it.isNotBlank() }
        }
        val shortId = rawName
            ?.replace("-", "")
            ?.takeLast(6)
            ?.uppercase()
            ?.takeIf { it.isNotBlank() }
        val name = when {
            rawName == null -> "Xlife 采耳仪"
            shortId != null -> "Xlife · $shortId"
            else -> rawName
        }

        val details = buildList {
            json?.optInt("userfulDevice", -1)?.takeIf { it > 0 }?.let { add("协议 $it") }
            json?.optString("fw_version")?.takeIf { it.isNotBlank() }?.let { add("固件 $it") }
            json?.optString("cam_chipid")?.takeIf { it.isNotBlank() && it != rawName }?.let {
                add("芯片 ${it.takeLast(6)}")
            }
            if (isEmpty()) add("设备已响应 · $ip")
        }
        return BebirdDevice(
            ip = ip,
            name = name,
            summary = details.joinToString(" · "),
            raw = text.take(500),
        )
    }
}
