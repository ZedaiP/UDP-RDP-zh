package com.udprdp.common

import android.content.Context
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.UUID
import org.json.JSONObject

object DeviceHistory {
    private fun prefs(context: Context) = context.getSharedPreferences("lan_devices", Context.MODE_PRIVATE)
    fun last(context: Context) = prefs(context).getString("last", null)?.let(LanPeer::parse)
    fun remember(context: Context, address: InetAddress?) {
        val ip = address?.hostAddress?.let(LanPeer::parse) ?: return
        prefs(context).edit().putString("last", ip.hostAddress).apply()
    }
}

object NetworkDiagnostics {
    fun describe(context: Context): String {
        val routes = LanRoute.routes(context, null)
        return routes.joinToString("\n") {
            val bits = it.prefix
            val target = LanPeer.broadcast(it.local, bits)?.hostAddress ?: "无定向广播"
            val state = if (it.valid()) "广播 $target" else "不可用，检查网卡或重叠子网"
            "${it.interfaceName}   ${it.local.hostAddress}/$bits   $state"
        }.ifEmpty { "找不到可用的 Wi-Fi 或以太网 IPv4 地址" }
    }

    data class Result(val message: String, val ready: Boolean = false)

    // Only the selected LAN peer is queried. No capture, session or codec allocation.
    fun test(context: Context, ip: String, controlOnly: Boolean = false): Result {
        val peer = LanPeer.parse(ip) ?: return Result("IPv4 地址格式错误")
        val route = LanRoute.find(context, peer) ?: return Result("目标须为同一子网内的另一台设备，请检查 IP 和网卡")
        val id = UUID.randomUUID().toString()
        fun probe(ports: List<Int>, type: String): Result = runCatching {
            val request = Wire.control(type, id, JSONObject().put("wire", Wire.VERSION).put("connection", "lan"))
            Wire.socket(route = route, peer = peer).use { socket ->
                socket.soTimeout = 450
                val data = ByteArray(1024)
                repeat(3) {
                    ports.forEach { Wire.send(socket, peer, it, request) }
                    val packet = DatagramPacket(data, data.size)
                    try { socket.receive(packet) } catch (_: SocketTimeoutException) { return@repeat }
                    if (packet.address != peer || packet.port !in ports) return@repeat
                    val ack = Wire.parse(data, packet.length) ?: return@repeat
                    if (ack.optString("session") != id || ack.optString("type") != type + "Ack") return@repeat
                    return@use when (ack.optString("status")) {
                        "ok" -> Result("正常", true)
                        "busy" -> Result("接收端忙")
                        "incompatible" -> Result("版本不兼容")
                        "sender" -> Result("对方是发送端")
                        else -> Result("未知响应")
                    }
                }
                Result("未收到应答")
            }
        }.getOrElse { Result(it.message ?: "套接字异常") }
        val control = probe(listOf(Wire.CONTROL), "ready")
        if (controlOnly) return control
        val discovery = probe(Wire.DISCOVERY_PORTS, "lanTest")
        return Result("$ip   发现 ${Wire.DISCOVERY_PORTS.first()}–${Wire.DISCOVERY_PORTS.last()} · ${discovery.message}\n控制 50003 · ${control.message}（仅接收端监听）", control.ready)
    }
}
