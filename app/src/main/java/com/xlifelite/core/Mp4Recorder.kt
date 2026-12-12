package com.xlifelite.core

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 把 MJPEG 预览帧编码成 H.264 MP4。
 *
 * 视频线程只负责把 Bitmap 丢进有界队列，编码与封装在独立线程完成，
 * 队列满时丢弃旧帧，避免录像拖慢实时预览。
 */
class Mp4Recorder(
    private val outputFile: File,
    sourceWidth: Int,
    sourceHeight: Int,
    rotationDegrees: Int = 0,
) {

    // 录像方向元数据只支持播放器普遍认识的 90° 倍数。
    private val rotation = (((rotationDegrees + 45) / 90 * 90) % 360 + 360) % 360
    private val width: Int
    private val height: Int
    private val yuvSize: Int

    init {
        // 控制编码分辨率，避免 1080P 下纯 Kotlin YUV 转换拖慢实时预览。
        val longest = maxOf(sourceWidth, sourceHeight)
        val scale = if (longest > 1280) 1280f / longest else 1f
        width = ((sourceWidth * scale).toInt() and 0x7FFFFFFE).coerceAtLeast(2)
        height = ((sourceHeight * scale).toInt() and 0x7FFFFFFE).coerceAtLeast(2)
        yuvSize = width * height * 3 / 2
    }

    private val queue = LinkedBlockingQueue<Bitmap>(6)
    private val running = AtomicBoolean(false)
    private val stopMarker = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var trackIndex = -1
    private var muxerStarted = false
    private var lastPtsUs = 0L
    private var pixels = IntArray(0)

    private val worker = Thread({ encodeLoop() }, "Xlife-Mp4Recorder")

    fun start() {
        if (running.get()) return
        outputFile.parentFile?.mkdirs()

        val format = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            width,
            height,
        ).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, (width * height * 3).coerceAtLeast(1_000_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, 25)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()

        codec = encoder
        val newMuxer = MediaMuxer(
            outputFile.absolutePath,
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        )
        // 让播放器按拍摄时的预览方向显示，避免竖屏录像被横着播放。
        if (rotation != 0) {
            runCatching { newMuxer.setOrientationHint(rotation) }
        }
        muxer = newMuxer
        trackIndex = -1
        muxerStarted = false
        lastPtsUs = 0L
        pixels = IntArray(width * height)
        running.set(true)
        worker.start()
    }

    /** 非阻塞地提交一帧。队列满时丢弃最旧的一帧。 */
    fun offer(bitmap: Bitmap) {
        if (!running.get() || bitmap.isRecycled) return
        while (!queue.offer(bitmap)) {
            queue.poll()
        }
    }

    /**
     * 停止录像并等待封装完成。应在后台线程调用。
     */
    fun stop() {
        if (!running.getAndSet(false)) return
        queue.clear()
        queue.offer(stopMarker)
        runCatching { worker.join(4000) }
        release()
        if (outputFile.length() == 0L) {
            runCatching { outputFile.delete() }
        }
    }

    private fun encodeLoop() {
        try {
            val bufferInfo = MediaCodec.BufferInfo()
            while (true) {
                val bitmap = queue.poll(150, TimeUnit.MILLISECONDS)
                if (bitmap == null) {
                    if (!running.get()) break
                    drainOutput(bufferInfo, endOfStream = false)
                    continue
                }
                if (bitmap === stopMarker) break

                val ptsUs = System.nanoTime() / 1000
                if (ptsUs <= lastPtsUs) {
                    lastPtsUs += 1_000
                } else {
                    lastPtsUs = ptsUs
                }
                encodeBitmap(bitmap, lastPtsUs, bufferInfo)
                drainOutput(bufferInfo, endOfStream = false)
            }

            // 送 EOS 并排空编码器。
            val inputIndex = codec?.dequeueInputBuffer(100_000) ?: -1
            if (inputIndex >= 0) {
                codec?.queueInputBuffer(
                    inputIndex,
                    0,
                    0,
                    lastPtsUs + 1_000,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
            }
            drainOutput(bufferInfo, endOfStream = true)
        } catch (_: Exception) {
            // 编码失败时保留已经写入的部分；stop() 会删除空文件。
        } finally {
            release()
        }
    }

    private fun encodeBitmap(bitmap: Bitmap, ptsUs: Long, bufferInfo: MediaCodec.BufferInfo) {
        val encoder = codec ?: return
        if (bitmap.width <= 0 || bitmap.height <= 0) return

        val inputIndex = encoder.dequeueInputBuffer(10_000)
        if (inputIndex < 0) return

        val image = encoder.getInputImage(inputIndex)
        if (image == null) {
            encoder.queueInputBuffer(inputIndex, 0, 0, ptsUs, 0)
            return
        }

        try {
            val srcWidth = bitmap.width
            val srcHeight = bitmap.height
            if (pixels.size != srcWidth * srcHeight) {
                pixels = IntArray(srcWidth * srcHeight)
            }
            bitmap.getPixels(pixels, 0, srcWidth, 0, 0, srcWidth, srcHeight)

            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]
            val yBuffer = yPlane.buffer
            val uBuffer = uPlane.buffer
            val vBuffer = vPlane.buffer

            for (y in 0 until height) {
                val sy = (y.toLong() * srcHeight / height).toInt().coerceIn(0, srcHeight - 1)
                val srcRow = sy * srcWidth
                val dstRow = y * yPlane.rowStride
                for (x in 0 until width) {
                    val sx = (x.toLong() * srcWidth / width).toInt().coerceIn(0, srcWidth - 1)
                    val color = pixels[srcRow + sx]
                    val r = (color shr 16) and 0xFF
                    val g = (color shr 8) and 0xFF
                    val b = color and 0xFF
                    val luma = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16)
                        .coerceIn(0, 255)
                    yBuffer.put(dstRow + x * yPlane.pixelStride, luma.toByte())
                }
            }

            val chromaWidth = width / 2
            val chromaHeight = height / 2
            for (cy in 0 until chromaHeight) {
                val sy = ((cy * 2).toLong() * srcHeight / height).toInt()
                    .coerceIn(0, srcHeight - 1)
                val srcRow = sy * srcWidth
                val uRow = cy * uPlane.rowStride
                val vRow = cy * vPlane.rowStride
                for (cx in 0 until chromaWidth) {
                    val sx = ((cx * 2).toLong() * srcWidth / width).toInt()
                        .coerceIn(0, srcWidth - 1)
                    val color = pixels[srcRow + sx]
                    val r = (color shr 16) and 0xFF
                    val g = (color shr 8) and 0xFF
                    val b = color and 0xFF
                    val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128)
                        .coerceIn(0, 255)
                    val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128)
                        .coerceIn(0, 255)
                    uBuffer.put(uRow + cx * uPlane.pixelStride, u.toByte())
                    vBuffer.put(vRow + cx * vPlane.pixelStride, v.toByte())
                }
            }
        } finally {
            image.close()
        }

        encoder.queueInputBuffer(inputIndex, 0, yuvSize, ptsUs, 0)
    }

    private fun drainOutput(bufferInfo: MediaCodec.BufferInfo, endOfStream: Boolean) {
        val encoder = codec ?: return
        val timeout = if (endOfStream) 10_000L else 0L
        while (true) {
            val outputIndex = encoder.dequeueOutputBuffer(bufferInfo, timeout)
            when {
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> return

                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val mux = muxer ?: return
                    if (!muxerStarted) {
                        trackIndex = mux.addTrack(encoder.outputFormat)
                        mux.start()
                        muxerStarted = true
                    }
                }

                outputIndex >= 0 -> {
                    val mux = muxer
                    val buffer = encoder.getOutputBuffer(outputIndex)
                    if (buffer != null && bufferInfo.size > 0 && muxerStarted && mux != null) {
                        buffer.position(bufferInfo.offset)
                        buffer.limit(bufferInfo.offset + bufferInfo.size)
                        mux.writeSampleData(trackIndex, buffer, bufferInfo)
                    }
                    encoder.releaseOutputBuffer(outputIndex, false)
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        return
                    }
                }
            }
        }
    }

    private fun release() {
        val encoder = codec
        codec = null
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }

        val mux = muxer
        muxer = null
        if (mux != null) {
            if (muxerStarted) {
                runCatching { mux.stop() }
            }
            runCatching { mux.release() }
            muxerStarted = false
        }
    }
}
