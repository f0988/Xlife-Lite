package com.xlifelite.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/**
 * Bebird 设备发现。
 *
 * 设备开机后会作为 Wi-Fi AP 出现，手机连上后向 UDP 58090 广播
 * `66 39 01 01`（BK_START_CONF），设备会回一段 UTF-8 JSON，
 * 数据包源地址就是设备 IP。
 */
object Discovery {

    const val COMMAND_PORT = 58090

    private val START_CONF = byteArrayOf(0x66, 0x39, 0x01, 0x01)

    /**
     * 扫描局域网内的设备。
     *
     * @param timeoutMs 最长等待时间。设备通常在一秒内响应。
     */
    suspend fun scan(timeoutMs: Long = 2200L): List<BebirdDevice> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, BebirdDevice>()
        val socket = DatagramSocket()
        try {
            socket.broadcast = true
            socket.soTimeout = 250
            val targets = broadcastTargets()
            var nextSendAt = 0L
            val deadline = System.currentTimeMillis() + timeoutMs
            val buffer = ByteArray(4096)

            while (System.currentTimeMillis() < deadline) {
                val now = System.currentTimeMillis()
                if (now >= nextSendAt) {
                    for (target in targets) {
                        runCatching {
                            socket.send(DatagramPacket(START_CONF, START_CONF.size, target, COMMAND_PORT))
                        }
                    }
                    nextSendAt = now + 650L
                }

                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }

                val ip = packet.address?.hostAddress ?: continue
                if (packet.length <= 0) continue
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                found[ip] = parse(ip, text)
            }
        } catch (_: Exception) {
            // 扫描失败不抛出给界面，返回已经发现的结果即可。
        } finally {
            runCatching { socket.close() }
        }
        found.values.toList()
    }

    private fun parse(ip: String, text: String): BebirdDevice {
        val json = runCatching { JSONObject(text) }.getOrNull()
        val candidates = listOf(
            "model_name", "modelName", "model", "device_name", "deviceName",
            "cam_devid", "cam_chipid", "name"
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
            rawName == null -> "Bebird 设备"
            shortId != null -> "Xlife · $shortId"
            else -> rawName
        }

        val details = buildList {
            json?.optInt("userfulDevice", -1)?.takeIf { it > 0 }?.let { add("协议 $it") }
            json?.optString("fw_version")?.takeIf { it.isNotBlank() }?.let { add("固件 $it") }
            json?.optString("cam_chipid")?.takeIf { it.isNotBlank() && it != rawName }?.let {
                add("芯片 ${it.takeLast(6)}")
            }
            if (isEmpty()) add("设备已响应，点击连接")
        }
        return BebirdDevice(
            ip = ip,
            name = name,
            summary = details.joinToString(" · "),
            raw = text.take(500),
        )
    }

    private fun broadcastTargets(): List<InetAddress> {
        val targets = LinkedHashSet<String>()
        targets += "255.255.255.255"
        runCatching {
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback) continue
                for (address: InterfaceAddress in nif.interfaceAddresses) {
                    address.broadcast?.hostAddress?.let { targets += it }
                }
            }
        }
        return targets.mapNotNull { host ->
            runCatching { InetAddress.getByName(host) }.getOrNull()
        }
    }
}
