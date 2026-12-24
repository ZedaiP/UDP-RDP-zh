package com.udprdp.common

import java.net.Inet4Address
import java.net.InetAddress

/** Literal IPv4 only. No DNS lookups, shortened forms, octal or ambiguous leading zeroes. */
object LanPeer {
    fun parse(text: String): Inet4Address? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for ((i, part) in parts.withIndex()) {
            if (part.length !in 1..3 || part.any { it !in '0'..'9' } ||
                (part.length > 1 && part.startsWith('0'))) return null
            bytes[i] = part.toInt().takeIf { it <= 255 }?.toByte() ?: return null
        }
        return (InetAddress.getByAddress(bytes) as Inet4Address).takeIf { isUnicast(it) }
    }

    private fun isUnicast(ip: Inet4Address) =
        (ip.address[0].toInt() and 255) in 1..223 && !ip.isLoopbackAddress && !ip.isLinkLocalAddress

    private fun number(ip: Inet4Address) =
        ip.address.fold(0) { a, b -> (a shl 8) or (b.toInt() and 255) }

    fun accepts(local: Inet4Address, bits: Int, peer: InetAddress): Boolean {
        if (bits !in 1..31 || peer !is Inet4Address || peer == local || !isUnicast(peer)) return false
        val mask = -1 shl (32 - bits)
        val address = number(peer)
        if ((address and mask) != (number(local) and mask)) return false
        val host = address and mask.inv()
        return bits == 31 || (host != 0 && host != mask.inv())
    }

    fun broadcast(local: Inet4Address, bits: Int): InetAddress? {
        if (bits !in 1..30) return null
        val address = number(local) or (-1 ushr bits)
        return InetAddress.getByAddress(ByteArray(4) { (address ushr (24 - it * 8)).toByte() })
    }
}
