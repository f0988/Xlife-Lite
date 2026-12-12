package com.xlifelite.core

/**
 * 将 Bebird 的 UDP 分片重新拼成完整 JPEG。
 *
 * 每个 UDP 包结构：
 * ```
 * [0] 帧序号
 * [1] 角度高位/标志（== 2 时角度 + 256）
 * [2] 分片序号，从 1 开始
 * [3] 角度低字节
 * [4..] JPEG 分片
 * ```
 * 首片负载长度就是后续分片的步长。JPEG 以 FF D8 开始，以 FF D9 结束。
 */
class MjpegAssembler {

    data class Frame(
        val jpeg: ByteArray,
        val angle: Int,
        val frameId: Int,
    )

    private companion object {
        const val MAX_FRAME_SIZE = 1024 * 1024
    }

    private val buffer = ByteArray(MAX_FRAME_SIZE)
    private var frameId = -1
    private var step = 0
    private var angle = 0

    /**
     * 输入一个 UDP 包，若刚好收齐一帧则返回 JPEG。
     */
    fun push(data: ByteArray, length: Int): Frame? {
        if (length < 6) return null

        val id = data[0].toInt() and 0xFF
        val angleFlag = data[1].toInt() and 0xFF
        val index = data[2].toInt() and 0xFF
        val angleLow = data[3].toInt() and 0xFF
        val payloadLength = length - 4
        if (index <= 0 || payloadLength <= 0) return null

        if (index == 1) {
            if (payloadLength > buffer.size) return null
            frameId = id
            step = payloadLength
            angle = decodeAngle(angleFlag, angleLow)
            System.arraycopy(data, 4, buffer, 0, payloadLength)
            return findFrameEnd(id, from = 0, to = payloadLength)
        }

        if (id != frameId || step <= 0) return null
        val offset = (index - 1) * step
        if (offset < 0 || offset + payloadLength > buffer.size) {
            reset()
            return null
        }

        System.arraycopy(data, 4, buffer, offset, payloadLength)
        // EOI 可能刚好跨在两个分片之间，所以向前多扫一个字节。
        return findFrameEnd(
            id = id,
            from = (offset - 1).coerceAtLeast(0),
            to = offset + payloadLength,
        )
    }

    private fun findFrameEnd(id: Int, from: Int, to: Int): Frame? {
        var i = from
        while (i + 1 < to) {
            if ((buffer[i].toInt() and 0xFF) == 0xFF &&
                (buffer[i + 1].toInt() and 0xFF) == 0xD9
            ) {
                val jpeg = buffer.copyOf(i + 2)
                val resultAngle = angle
                reset()
                return Frame(jpeg = jpeg, angle = resultAngle, frameId = id)
            }
            i++
        }
        return null
    }

    private fun decodeAngle(flag: Int, low: Int): Int {
        val value = when (flag) {
            15 -> low
            2 -> low + 256
            else -> low
        }
        val degrees = if (flag == 15) value / 10 else value
        return ((degrees % 360) + 360) % 360
    }

    private fun reset() {
        frameId = -1
        step = 0
    }
}
