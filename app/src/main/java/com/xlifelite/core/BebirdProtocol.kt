package com.xlifelite.core

import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Bebird Tube 的纯 Java/Kotlin UDP 协议实现（对应原 App 的 260 型设备）。
 *
 * 三类端口：
 * - 58090：发现、电量、亮度、效果等命令
 * - 58080：MJPEG 视频流
 * - 58098：双通道角度传感器
 *
 * 所有 socket 都先 connect 到设备地址，因此可以直接 receive 自己的回包。
 *
 * 构造函数只记参数、不建连接：这个类会被 StreamController 在 Compose 组合期间于主线程
 * 创建，构造函数里做网络会抛 NetworkOnMainThreadException 直接杀掉进程。主机名解析与三条
 * socket 都推迟到第一次使用时才做，但那时仍在调用方线程，调用方必须保证在 IO 线程调用。
 */
class BebirdProtocol(
    private val host: String,
    private val bindAddress: Inet4Address? = null,
) : Closeable {

    companion object {
        const val VIDEO_PORT = 58080
        const val COMMAND_PORT = 58090
        const val ANGLE_PORT = 58098

        private const val SOCKET_TIMEOUT_MS = 1500
        private val START_VIDEO = byteArrayOf(0x20, 0x36)
        private val STOP_VIDEO = byteArrayOf(0x20, 0x37)
        private val GET_BATTERY = byteArrayOf(0x66, 0x3A)
        private val SET_BRIGHTNESS = byteArrayOf(0x66, 0x3C, 0x00)
        private val SET_EFFECT = byteArrayOf(0x66, 0x3B, 0x00)
        private val ANGLE_ON = byteArrayOf(0x86.toByte(), 0x06, 0x01)
        private val ANGLE_OFF = byteArrayOf(0x86.toByte(), 0x06, 0x00)
    }

    data class BatteryInfo(
        val percent: Int,
        val charging: Boolean,
    )

    private val socketLock = Any()

    /** 主机名解析同样是一次网络调用，必须和 socket 一样推迟到第一次使用。 */
    private val address: InetAddress by lazy { InetAddress.getByName(host) }

    @Volatile
    private var commandSocketRef: DatagramSocket? = null

    @Volatile
    private var videoSocketRef: DatagramSocket? = null

    @Volatile
    private var angleSocketRef: DatagramSocket? = null

    /**
     * 三路 socket 都是“第一次用到才创建”。三个 getter 共用 [socketLock]，
     * 保证视频、角度、电量三个协程并发首次调用时只会建出一条连接。
     */
    private val commandSocket: DatagramSocket
        get() = commandSocketRef ?: synchronized(socketLock) {
            commandSocketRef ?: openSocket(COMMAND_PORT).also { commandSocketRef = it }
        }

    private val videoSocket: DatagramSocket
        get() = videoSocketRef ?: synchronized(socketLock) {
            videoSocketRef ?: openSocket(VIDEO_PORT).also { videoSocketRef = it }
        }

    private val angleSocket: DatagramSocket
        get() = angleSocketRef ?: synchronized(socketLock) {
            angleSocketRef ?: openSocket(ANGLE_PORT).also { angleSocketRef = it }
        }

    private val commandLock = Any()
    private val angleLock = Any()

    private fun openSocket(port: Int): DatagramSocket {
        val socket = if (bindAddress != null) {
            runCatching {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(bindAddress, 0))
                }
            }.getOrElse { DatagramSocket() }
        } else {
            DatagramSocket()
        }
        return socket.apply {
            soTimeout = SOCKET_TIMEOUT_MS
            // 视频包密集，适当加大接收缓冲，减少解码跟不上时的丢包。
            runCatching { receiveBufferSize = 1 shl 20 }
            connect(address, port)
        }
    }

    /** 开始推流。设备会持续向 58080 发送分片 JPEG。 */
    fun startVideo() = send(videoSocket, START_VIDEO)

    /** 停止推流。 */
    fun stopVideo() = send(videoSocket, STOP_VIDEO)

    /**
     * 接收一个视频 UDP 包，返回包长。
     *
     * 调用方应使用 [MjpegAssembler] 拼帧。
     */
    fun receiveVideo(buffer: ByteArray): Int {
        val packet = DatagramPacket(buffer, buffer.size)
        videoSocket.receive(packet)
        return packet.length
    }

    /**
     * 查询电量。设备回 4 字节，默认大端序：
     * 高 16 位为状态（2 表示充电），低 16 位为百分比。
     *
     * 少数板卡低 16 位返回 mV，这里做了一个兼容判断。
     */
    fun readBattery(): BatteryInfo? = synchronized(commandLock) {
        try {
            send(commandSocket, GET_BATTERY)
            val buffer = ByteArray(32)
            val packet = DatagramPacket(buffer, buffer.size)
            commandSocket.receive(packet)
            if (packet.length < 4) return null

            val value = ((buffer[0].toInt() and 0xFF) shl 24) or
                ((buffer[1].toInt() and 0xFF) shl 16) or
                ((buffer[2].toInt() and 0xFF) shl 8) or
                (buffer[3].toInt() and 0xFF)
            val status = (value ushr 16) and 0xFFFF
            val low = value and 0xFFFF
            var percent = if (low in 2500..4500) {
                ((low - 3500) * 100 / 500)
            } else {
                low
            }
            percent = percent.coerceIn(0, 100)
            BatteryInfo(percent = percent, charging = status == 2)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 查询当前补光亮度。发送 `66 3C FE`（-2），设备回一个字节。
     */
    fun readBrightness(): Int? = synchronized(commandLock) {
        try {
            send(commandSocket, byteArrayOf(0x66, 0x3C, 0xFE.toByte()))
            val buffer = ByteArray(16)
            val packet = DatagramPacket(buffer, buffer.size)
            commandSocket.receive(packet)
            if (packet.length <= 0) null else (buffer[0].toInt() and 0xFF).coerceIn(0, 100)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 设置补光灯亮度（0..100）。
     *
     * 原 App 会在设置值之后补发一次 `66 3C FF` 让设备立即生效。
     */
    fun setBrightness(value: Int) = synchronized(commandLock) {
        val safe = value.coerceIn(0, 100)
        send(commandSocket, byteArrayOf(0x66, 0x3C, safe.toByte()))
        send(commandSocket, byteArrayOf(0x66, 0x3C, 0xFF.toByte()))
    }

    /** 设置图像效果，0 为原图。具体效果编号由固件定义。 */
    fun setEffect(value: Int) = synchronized(commandLock) {
        send(commandSocket, byteArrayOf(0x66, 0x3B, value.toByte()))
    }

    // ---- 原 App 未在普通界面暴露的维护命令 ----

    /** 消毒开/关：`66 55 01` / `66 55 00`。仅部分型号带消毒模块。 */
    fun setDisinfection(enabled: Boolean) = synchronized(commandLock) {
        send(commandSocket, byteArrayOf(0x66, 0x55, if (enabled) 0x01 else 0x00))
    }

    /** 马达速度 0..100：`66 45 <value>`。 */
    fun setMotorSpeed(value: Int) = synchronized(commandLock) {
        send(commandSocket, byteArrayOf(0x66, 0x45, value.coerceIn(0, 100).toByte()))
    }

    /**
     * 镊子触发：`66 40 <value>`。
     *
     * 原厂只规定了字节透传；value 为 -2（FE）时设备会回一个字节。
     */
    fun triggerTweezers(value: Int) = synchronized(commandLock) {
        send(commandSocket, byteArrayOf(0x66, 0x40, value.toByte()))
    }

    /** 查询镊子状态：发送 `66 40 FE` 并读取一个字节。 */
    fun queryTweezers(): Int? = synchronized(commandLock) {
        try {
            send(commandSocket, byteArrayOf(0x66, 0x40, 0xFE.toByte()))
            val buffer = ByteArray(16)
            val packet = DatagramPacket(buffer, buffer.size)
            commandSocket.receive(packet)
            if (packet.length <= 0) null else buffer[0].toInt() and 0xFF
        } catch (_: Exception) {
            null
        }
    }

    /** LED/灯效测试：`66 3F <first> <second>`。两个参数的含义由固件定义。 */
    fun triggerLed(first: Int, second: Int) = synchronized(commandLock) {
        send(
            commandSocket,
            byteArrayOf(0x66, 0x3F, first.toByte(), second.toByte()),
        )
    }

    /** 可靠性测试：`66 41 <value>`。 */
    fun triggerReliability(value: Int) = synchronized(commandLock) {
        send(commandSocket, byteArrayOf(0x66, 0x41, value.toByte()))
    }

    /** 恢复出厂默认：`66 42`。 */
    fun resetDefault() = synchronized(commandLock) {
        send(commandSocket, byteArrayOf(0x66, 0x42))
    }

    /** 重启设备：`66 3E`。 */
    fun reboot() = synchronized(commandLock) {
        send(commandSocket, byteArrayOf(0x66, 0x3E))
    }

    /** 让设备启动自身 AP：`66 3D`。 */
    fun startAp() = synchronized(commandLock) {
        send(commandSocket, byteArrayOf(0x66, 0x3D))
    }

    /**
     * 发送 EBrush JSON：`66 46 <UTF-8 JSON>`，并收集设备在超时前的所有回包。
     *
     * 必须依赖 commandSocket 的 soTimeout 结束循环；每次最多收集 16 个包。
     */
    fun sendEBrush(json: String): List<String> = synchronized(commandLock) {
        val payload = json.toByteArray(Charsets.UTF_8)
        val data = ByteArray(2 + payload.size)
        data[0] = 0x66
        data[1] = 0x46
        System.arraycopy(payload, 0, data, 2, payload.size)
        send(commandSocket, data)

        val replies = ArrayList<String>()
        val buffer = ByteArray(2048)
        for (i in 0 until 16) {
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                commandSocket.receive(packet)
                if (packet.length > 0) {
                    replies += String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                }
            } catch (_: Exception) {
                break
            }
        }
        replies
    }

    /** 打开/关闭 58098 上的角度传感器数据。 */
    fun enableAngle(enabled: Boolean) {
        send(angleSocket, if (enabled) ANGLE_ON else ANGLE_OFF)
    }

    /**
     * 读取一次角度。回包 24 字节，为 12 个大端 short，
     * 第 10 个 short（index 9）是 0..359 的角度。
     */
    fun readAngle(): Int? = synchronized(angleLock) {
        try {
            val buffer = ByteArray(24)
            val packet = DatagramPacket(buffer, buffer.size)
            angleSocket.receive(packet)
            if (packet.length < 24) return null
            val shorts = ByteBuffer.wrap(buffer, 0, 24)
                .order(ByteOrder.BIG_ENDIAN)
                .asShortBuffer()
            if (shorts.capacity() < 12) return null
            shorts.get(9).toInt().takeIf { it in 0..359 }
        } catch (_: Exception) {
            null
        }
    }

    private fun send(socket: DatagramSocket, data: ByteArray) {
        try {
            socket.send(DatagramPacket(data, data.size))
        } catch (_: Exception) {
            // 连接断开时由上层状态提示，这里不中断读线程。
        }
    }

    override fun close() {
        synchronized(socketLock) {
            // 只处理已经创建过的 socket：没建过就不用为了关它再建一次（那又是一次网络操作）。
            // 关闭后引用保留而不是清空，后续误调用只会碰到已关闭的 socket（send 内部吞异常），
            // 不会重新开一条连接造成泄漏。
            angleSocketRef?.let { socket ->
                runCatching { send(socket, ANGLE_OFF) }
                runCatching { socket.close() }
            }
            videoSocketRef?.let { socket ->
                runCatching { send(socket, STOP_VIDEO) }
                runCatching { socket.close() }
            }
            runCatching { commandSocketRef?.close() }
        }
    }
}
