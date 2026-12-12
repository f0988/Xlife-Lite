package com.xlifelite.core

/**
 * 局域网中发现到的一台可视采耳仪。
 *
 * @param ip 设备在局域网中的地址，也是后续所有 UDP 命令的目标地址。
 * @param name 展示用名称，优先使用板卡回报的型号/设备号。
 * @param summary 一行补充信息。
 * @param raw 设备原始回报内容，便于排查不同固件。
 */
data class BebirdDevice(
    val ip: String,
    val name: String,
    val summary: String,
    val raw: String,
)
