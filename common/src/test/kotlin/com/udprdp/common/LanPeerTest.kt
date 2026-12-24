package com.udprdp.common

import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class LanPeerTest {
    private fun ip(s: String) = requireNotNull(LanPeer.parse(s))

    @Test fun literalOnly() {
        assertEquals("192.168.31.20",ip("192.168.31.20").hostAddress)
        for (bad in listOf("localhost","10.1","10.0.0.","10.0.000.1","192.168.1.256",
            " 10.0.0.1","10.0.0.-1","10.0.0.1:50003","0.0.0.0","127.0.0.1","::1",
            "169.254.0.3","224.0.0.1","255.255.255.255")) {
            assertNull(bad,LanPeer.parse(bad))
        }
    }

    @Test fun directedBroadcastUsesPrefixEvenWhenInterfaceBroadcastIsMissing() {
        val local=ip("192.168.31.171")
        assertEquals("192.168.31.255",LanPeer.broadcast(local,24)?.hostAddress)
        assertEquals("192.168.31.191",LanPeer.broadcast(local,26)?.hostAddress)
        assertEquals("192.168.31.255",LanPeer.broadcast(local,20)?.hostAddress)
        assertEquals("192.168.255.255",LanPeer.broadcast(local,16)?.hostAddress)
        for(bits in listOf(-1,0,31,32,33))assertNull(LanPeer.broadcast(local,bits))
    }

    @Test fun appliesSameLimitsToManualHistoryAndDiscoveredPeers() {
        val local=ip("192.168.31.171")
        assertTrue(LanPeer.accepts(local,26,ip("192.168.31.130")))
        assertTrue(LanPeer.accepts(local,31,ip("192.168.31.170")))
        assertTrue(LanPeer.accepts(local,20,ip("192.168.17.0")))
        for(last in listOf(127,128,171,191,192))
            assertFalse(LanPeer.accepts(local,26,ip("192.168.31.$last")))
        assertFalse(LanPeer.accepts(local,24,InetAddress.getByName("::1")))
        assertFalse(LanPeer.accepts(local,0,ip("192.168.31.172")))
        assertFalse(LanPeer.accepts(local,32,ip("192.168.31.172")))
    }
}
