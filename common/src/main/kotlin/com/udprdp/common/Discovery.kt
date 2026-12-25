package com.udprdp.common

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import java.net.*
import java.util.concurrent.atomic.AtomicBoolean
import android.util.Log
import org.json.JSONObject
import kotlin.concurrent.thread

data class Tv(val name: String, val model: String, val ip: String)
class Discovery(private val context: Context, private val receiver: Boolean, private val found: (Tv)->Unit = {}) {
    private val active = AtomicBoolean(false)
    // Existing sessions use unicast; no app discovery broadcasts or replies during playback.
    @Volatile var quietWhen: () -> Boolean = { false }
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val multicast = context.applicationContext.getSystemService(WifiManager::class.java)?.createMulticastLock("udprdp")
    @Volatile private var socket: DatagramSocket? = null
    private val candidates=java.util.concurrent.ConcurrentHashMap<String,InetAddress>()
    private val epoch=java.util.concurrent.atomic.AtomicInteger()
    private var registered = false
    private var browsing = false
    @Volatile private var mdns = "启动中"
    @Volatile private var error = ""
    @Volatile private var sent = 0L
    @Volatile private var received = 0L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val resolving = mutableMapOf<String,NsdServiceInfo>()
    fun status(): String = buildString {
        val port = socket?.takeIf { !it.isClosed }?.localPort ?: 0
        append("发现 " + if (port > 0) "$port · 监听中"
            else "${Wire.DISCOVERY_PORTS.first()}–${Wire.DISCOVERY_PORTS.last()} · 未就绪")
        append("   广播已发 $sent   收到 $received\nmDNS · $mdns")
        if(error.isNotEmpty()) append("\n最近错误 · $error")
    }

    @Suppress("DEPRECATION")
    private fun resolve(info: NsdServiceInfo, attempt: Int = 0) {
        val name = info.serviceName
        if(!active.get() || resolving[name] !== info) return
        fun retry() {
            main.post {
                if (resolving[name] !== info || !active.get()) return@post
                if (attempt < 4) main.postDelayed({ resolve(info, attempt + 1) }, 400L shl attempt)
                else error = "mDNS 解析失败 · $name"
            }
        }
        runCatching {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(service: NsdServiceInfo, code: Int) = retry()
                override fun onServiceResolved(service: NsdServiceInfo) {
                    val ip = if (Build.VERSION.SDK_INT >= 34)
                        service.hostAddresses.firstOrNull { it is Inet4Address } else service.host
                    if (ip !is Inet4Address) { retry(); return }
                    main.post { if(active.get() && resolving[name] === info) candidates[name] = ip }
                }
            })
        }.onFailure { retry() }
    }
    private val registration = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) { mdns = "已注册"; registered = true; if (!active.get()) runCatching { nsd.unregisterService(this) } }
        override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) { mdns = "注册失败 $error"; Log.w("UDP-RDP","LAN NSD register failed: $error") }
        override fun onServiceUnregistered(info: NsdServiceInfo) { registered = false }
        override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) {}
    }
    private val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) { mdns = "搜索中"; browsing = true; if (!active.get()) runCatching { nsd.stopServiceDiscovery(this) } }
        override fun onDiscoveryStopped(type: String) { browsing = false }
        override fun onStartDiscoveryFailed(type: String, error: Int) { mdns = "搜索失败 $error"; Log.w("UDP-RDP","LAN NSD browse failed: $error") }
        override fun onStopDiscoveryFailed(type: String, error: Int) {}
        override fun onServiceLost(info: NsdServiceInfo) {
            main.post { resolving.remove(info.serviceName); candidates.remove(info.serviceName) }
        }
        override fun onServiceFound(info: NsdServiceInfo) {
            main.post {
                if (active.get() && (resolving.size < 32 || info.serviceName in resolving.keys)) {
                    resolving[info.serviceName] = info
                    resolve(info)
                }
            }
        }
    }
    fun start(lanBinding:LocalRoute?=null) {
        if (!active.compareAndSet(false,true)) return
        val generation=epoch.incrementAndGet()
        runCatching { multicast?.setReferenceCounted(false); multicast?.acquire() }.onFailure { error = "组播锁 · ${it.message}" }
        runCatching {
            if (receiver) nsd.registerService(NsdServiceInfo().apply {
                serviceName = "UDP-RDP " + Build.MODEL
                serviceType = "_udprdp._udp."
                port = Wire.CONTROL
                setAttribute("model", Build.MODEL)
            }, NsdManager.PROTOCOL_DNS_SD, registration)
            else nsd.discoverServices("_udprdp._udp.", NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { mdns = "启动失败 · ${it.message}" }
        val lastPeer = if (receiver) null else DeviceHistory.last(context)
        thread(name="discovery") {
          while(active.get() && epoch.get()==generation) {
            var local:DatagramSocket?=null
            try {
                // Fall through the discovery port range when another app already owns a port on this device.
                var opened:DatagramSocket?=null
                var failure=""
                for (port in Wire.DISCOVERY_PORTS) {
                    opened = runCatching { Wire.socket(port).apply { broadcast=true;soTimeout=200 } }
                        .getOrElse { failure = "端口 $port · ${it.message}"; null }
                    if (opened != null) break
                }
                val s = opened ?: throw SocketException("发现端口全部被占用 · $failure")
                // Broadcast reception needs a wildcard bind on some Android stacks.
                // All LAN transmissions use a separate source-bound socket.
                fun lanRoutes():List<LocalRoute> = if(lanBinding!=null)listOf(lanBinding) else LanRoute.candidates(context)
                val limited = InetAddress.getByAddress(ByteArray(4) { -1 })
                fun sendLan(route:LocalRoute,target:InetAddress,msg:ByteArray,broadcast:Boolean=false) {
                    runCatching { Wire.socket(route=route).use { tx ->
                        tx.broadcast=true
                        // The peer may be listening on any port of the discovery range.
                        for (port in Wire.DISCOVERY_PORTS) Wire.send(tx,target,port,msg)
                    } }.onSuccess { if (broadcast) sent++ }
                        .onFailure {
                            error = "$target · ${it.message}"
                            Log.d("UDP-RDP","LAN discovery send ${route.interfaceName}: "+it.message)
                        }
                }
                local=s
                if (!active.get() || epoch.get()!=generation) { s.close(); return@thread }
                socket=s
                error=""
                val msg = Wire.control(if(receiver) "beacon" else "discover", "",
                    JSONObject().put("name","UDP-RDP " + Build.MODEL).put("model",Build.MODEL))
                var last = 0L
                val data = ByteArray(2048)
                while (active.get() && epoch.get()==generation) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - last >= 1000) {
                        last = now
                        if(!quietWhen()) {
                            val routes=lanRoutes()
                            if (routes.isEmpty()) error = "未找到可用的局域网接口"
                            routes.forEach { route ->
                                // Some Android TV stacks expose a prefix but no broadcast address.
                                LanPeer.broadcast(route.local,route.prefix)?.let { sendLan(route,it,msg,true) }
                                sendLan(route,limited,msg,true)
                                if (!receiver) (listOfNotNull(lastPeer) + candidates.values)
                                    .distinct().take(16).filter { route.valid(it) }
                                    .forEach { sendLan(route,it,msg) }
                            }
                        }
                    }
                    val p = DatagramPacket(data,data.size)
                    try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                    if(!active.get() || epoch.get()!=generation || quietWhen()) continue
                    val j = Wire.parse(data,p.length) ?: continue
                    val routes = lanRoutes()
                    if (routes.any { it.local == p.address }) continue
                    received++
                    val route = routes.firstOrNull { it.valid(p.address) }
                    if (route == null) { error = "未通过子网或路由校验 · ${p.address.hostAddress}"; continue }
                    when(j.optString("type")) {
                        "discover" -> if (receiver) sendLan(route,p.address,msg)
                        "beacon" -> if (!receiver) found(Tv(j.optString("name").take(80),
                            j.optString("model").take(80),p.address.hostAddress ?: continue))
                        "lanTest" -> {
                            val id = j.optString("session")
                            if (id.length != 36 || p.port < 1024) continue
                            val extra = JSONObject().put("status", if(receiver) "ok" else "sender")
                            runCatching { Wire.send(s,p.address,p.port,Wire.control("lanTestAck",id,extra)) }
                                .onFailure { error = "诊断应答 · ${it.message}" }
                        }
                    }
                }
            } catch (e: Exception) {
                error = "发现服务 · ${e.message}"
                if(active.get() && epoch.get()==generation)android.util.Log.w("UDP-RDP","Discovery socket failed; retrying",e)
            } finally {
                local?.close()
                if(socket===local)socket=null
            }
            if(active.get() && epoch.get()==generation)Thread.sleep(750)
          }
        }
    }
    fun stop() {
        active.set(false); epoch.incrementAndGet(); socket?.close(); socket=null; candidates.clear(); resolving.clear(); main.removeCallbacksAndMessages(null)
        if (registered) runCatching { nsd.unregisterService(registration) }
        if (browsing) runCatching { nsd.stopServiceDiscovery(listener) }
        runCatching { if (multicast?.isHeld == true) multicast.release() }
    }
}
