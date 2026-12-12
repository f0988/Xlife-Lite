package com.xlifelite.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.SocketTimeoutException

/**
 * 把 UDP 协议、MJPEG 拼帧、预览状态、拍照录像串在一起。
 *
 * 所有阻塞 socket 操作都在 IO 线程；Compose 只读 snapshot state。
 */
class StreamController(
    context: Context,
    private val host: String,
) {

    private val appContext = context.applicationContext
    // 把命令/视频 socket 绑定到 Wi-Fi 网卡，避免手机开着移动数据时回包走错网卡。
    // 注意：这个字段的初始化会在 Compose 组合期间（主线程）执行，
    // 所以 BebirdProtocol 的构造函数不能碰网络，socket 一律延迟到 IO 线程首次使用时创建。
    private val protocol = BebirdProtocol(
        host,
        runCatching { Discovery.wifiLink(appContext)?.local }.getOrNull(),
    )
    private val assembler = MjpegAssembler()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var started = false
    private var videoJob: Job? = null
    private var angleJob: Job? = null
    private var batteryJob: Job? = null
    private var recordTimer: Job? = null
    private var recorder: Mp4Recorder? = null

    private val _bitmap = mutableStateOf<Bitmap?>(null)
    val bitmap: State<Bitmap?> = _bitmap

    val battery = mutableStateOf<BebirdProtocol.BatteryInfo?>(null)
    val brightness = mutableStateOf<Int?>(null)
    val connected = mutableStateOf(false)
    val status = mutableStateOf("正在启动视频流…")
    val fps = mutableIntStateOf(0)

    val autoRotate = mutableStateOf(true)
    val manualRotation = mutableIntStateOf(0)
    val sensorAngle = mutableIntStateOf(0)
    private val frameAngle = mutableIntStateOf(0)
    private val sensorAvailable = mutableStateOf(false)

    /** 自动模式优先使用 58098 的角度；没有传感器数据时回退到视频帧头角度。 */
    val rotation: State<Int> = derivedStateOf {
        if (!autoRotate.value) {
            manualRotation.value
        } else if (sensorAvailable.value) {
            sensorAngle.value
        } else {
            frameAngle.value
        }
    }

    /** 冻结当前画面，便于细看、拍照；解冻后恢复实时更新。 */
    val previewFrozen = mutableStateOf(false)
    private val frozenRotation = mutableIntStateOf(0)

    /** 冻结时锁定角度，避免画面跟着探头转动。 */
    val displayRotation: State<Int> = derivedStateOf {
        if (previewFrozen.value) frozenRotation.value else rotation.value
    }

    val recording = mutableStateOf(false)
    val recordingSeconds = mutableIntStateOf(0)

    // 实验室状态：这些命令原 App 没有普通入口，只在维护/产测流程中使用。
    val disinfection = mutableStateOf(false)
    val motorSpeed = mutableIntStateOf(0)
    val tweezerReply = mutableStateOf<Int?>(null)
    val ebrushReplies = mutableStateOf<List<String>>(emptyList())
    val labBusy = mutableStateOf(false)

    fun start() {
        if (started) return
        started = true
        status.value = "正在连接设备…"
        videoJob = scope.launch { streamLoop() }
        angleJob = scope.launch { angleLoop() }
        batteryJob = scope.launch { batteryLoop() }
        scope.launch { protocol.readBrightness()?.let { brightness.value = it } }
    }

    private suspend fun streamLoop() {
        protocol.startVideo()
        val buffer = ByteArray(4096)
        var lastPacketAt = SystemClock.elapsedRealtime()
        var lastRestartAt = SystemClock.elapsedRealtime()
        var frameCount = 0
        var fpsAt = SystemClock.elapsedRealtime()

        while (scope.isActive) {
            try {
                val length = protocol.receiveVideo(buffer)
                lastPacketAt = SystemClock.elapsedRealtime()
                val frame = assembler.push(buffer, length) ?: continue
                frameAngle.value = frame.angle

                val bmp = BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size)
                if (bmp != null) {
                    if (!previewFrozen.value) {
                        _bitmap.value = bmp
                    }
                    connected.value = true
                    status.value = "实时画面"
                    recorder?.offer(bmp)
                    frameCount++
                }

                val now = SystemClock.elapsedRealtime()
                if (now - fpsAt >= 1000L) {
                    fps.value = frameCount
                    frameCount = 0
                    fpsAt = now
                }
            } catch (_: SocketTimeoutException) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastPacketAt > 2500L && now - lastRestartAt > 2500L) {
                    protocol.startVideo()
                    lastRestartAt = now
                    status.value = if (now - lastPacketAt > 8000L) {
                        "没收到画面，请确认已连接设备 Wi-Fi"
                    } else {
                        "正在等待设备画面…"
                    }
                }
                if (now - lastPacketAt > 5000L) {
                    connected.value = false
                }
            } catch (_: Exception) {
                if (scope.isActive) {
                    connected.value = false
                    status.value = "视频连接中断，正在重试…"
                    delay(300)
                }
            }
        }
    }

    private suspend fun angleLoop() {
        protocol.enableAngle(true)
        while (scope.isActive) {
            val angle = protocol.readAngle()
            if (angle != null) {
                sensorAngle.value = angle
                sensorAvailable.value = true
            } else {
                // 连续 1.5 秒没有角度包时自动回退到视频帧头角度。
                sensorAvailable.value = false
            }
            delay(20)
        }
    }

    private suspend fun batteryLoop() {
        while (scope.isActive) {
            protocol.readBattery()?.let { battery.value = it }
            delay(15_000)
        }
    }

    fun setBrightness(percent: Int) {
        scope.launch { protocol.setBrightness(percent) }
    }

    fun setEffect(effect: Int) {
        scope.launch { protocol.setEffect(effect) }
    }

    fun setDisinfection(enabled: Boolean) {
        disinfection.value = enabled
        scope.launch { protocol.setDisinfection(enabled) }
    }

    fun setMotorSpeed(value: Int) {
        val safe = value.coerceIn(0, 100)
        motorSpeed.value = safe
        scope.launch { protocol.setMotorSpeed(safe) }
    }

    fun triggerTweezers(value: Int) {
        scope.launch { protocol.triggerTweezers(value) }
    }

    fun queryTweezers() {
        scope.launch {
            labBusy.value = true
            tweezerReply.value = protocol.queryTweezers()
            labBusy.value = false
        }
    }

    fun triggerLed(first: Int, second: Int) {
        scope.launch { protocol.triggerLed(first, second) }
    }

    fun triggerReliability(value: Int) {
        scope.launch { protocol.triggerReliability(value) }
    }

    fun sendEBrush(json: String) {
        if (json.isBlank()) return
        scope.launch {
            labBusy.value = true
            ebrushReplies.value = protocol.sendEBrush(json)
            labBusy.value = false
        }
    }

    fun rebootDevice() {
        scope.launch { protocol.reboot() }
    }

    fun resetDevice() {
        scope.launch { protocol.resetDefault() }
    }

    fun startDeviceAp() {
        scope.launch { protocol.startAp() }
    }

    fun toggleAutoRotate() {
        autoRotate.value = !autoRotate.value
    }

    fun rotateManual() {
        autoRotate.value = false
        manualRotation.value = (manualRotation.value + 90) % 360
    }

    fun toggleFreeze() {
        if (previewFrozen.value) {
            previewFrozen.value = false
        } else {
            if (_bitmap.value == null || recording.value) return
            frozenRotation.value = rotation.value
            previewFrozen.value = true
        }
    }

    suspend fun capturePhoto(): File? = withContext(Dispatchers.IO) {
        val bmp = _bitmap.value ?: return@withContext null
        MediaRepository.savePhoto(appContext, bmp, displayRotation.value)
    }

    fun toggleRecording() {
        if (recording.value) {
            stopRecording()
        } else {
            startRecording()
        }
    }

    private fun startRecording() {
        if (previewFrozen.value) {
            status.value = "画面已冻结，请先解冻再录像"
            return
        }
        val bmp = _bitmap.value ?: run {
            status.value = "还没有画面，暂时无法录像"
            return
        }
        val file = MediaRepository.newVideoFile(appContext)
        val mp4 = Mp4Recorder(file, bmp.width, bmp.height, displayRotation.value)
        try {
            mp4.start()
        } catch (_: Exception) {
            runCatching { file.delete() }
            status.value = "当前设备不支持 H.264 编码"
            return
        }
        recorder = mp4
        recording.value = true
        recordingSeconds.value = 0
        recordTimer = scope.launch {
            while (scope.isActive && recording.value) {
                delay(1000)
                if (recording.value) recordingSeconds.value++
            }
        }
    }

    private fun stopRecording() {
        val mp4 = recorder ?: return
        recorder = null
        recording.value = false
        recordTimer?.cancel()
        recordTimer = null
        // 封装 MP4 可能耗时几百毫秒，不能阻塞主线程。
        Thread({ mp4.stop() }, "Xlife-Mp4Stop").start()
    }

    /**
     * 主动断开。可在 onDispose/onDestroy 中调用。
     */
    fun stop() {
        if (!started) return
        started = false

        val mp4 = recorder
        recorder = null
        recording.value = false
        recordTimer?.cancel()
        mp4?.let { recorderToStop ->
            Thread({ recorderToStop.stop() }, "Xlife-Mp4Stop").start()
        }

        videoJob?.cancel()
        angleJob?.cancel()
        batteryJob?.cancel()
        scope.cancel()

        // 停推流、关 socket 都是网络操作，而 onDispose/onDestroy 跑在主线程，
        // 直接做会抛 NetworkOnMainThreadException。收尾放到后台线程，失败也不影响退出。
        Thread({
            runCatching { protocol.enableAngle(false) }
            runCatching { protocol.stopVideo() }
            protocol.close()
        }, "Xlife-ProtocolStop").start()
    }
}
