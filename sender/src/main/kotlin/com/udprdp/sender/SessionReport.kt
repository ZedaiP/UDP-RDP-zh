package com.udprdp.sender

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import com.udprdp.common.SessionMetrics
import com.udprdp.common.FramePacer
import com.udprdp.common.ReportFileName
import com.udprdp.common.StreamSpec
import com.udprdp.common.StreamResolution
import com.udprdp.common.SourceAgeWindow
import com.udprdp.common.ProcessResourceSampler
import org.json.JSONObject
import java.io.BufferedWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Writes an incremental UTF-8 session report into MediaStore Downloads.
 * Producers only enqueue bounded work. Formatting, flushing, summary and
 * MediaStore publication all belong to one background writer.
 */
internal class SessionReport private constructor(
    private val context: Context,
    private val uri: Uri,
    private val initialName: String,
    private val naming: Naming,
    private val writer: BufferedWriter
) {
    companion object {
        private fun fmt(value: Double?): String = if(value == null || !value.isFinite()) "—"
            else String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')

        fun open(context: Context, options: Intent): SessionReport {
            val app = context.applicationContext
            val date = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss-SSS", Locale.US).format(Date())
            val version=app.packageManager.getPackageInfo(app.packageName,0).versionName ?: "unknown"
            val naming=Naming(version,date,options)
            val name=naming.fileName()
            val resolver = app.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
            var out: BufferedWriter? = null
            try {
                val w = checkNotNull(resolver.openOutputStream(uri, "w")).bufferedWriter(Charsets.UTF_8)
                out = w
                w.appendLine("UDP-RDP | 会话诊断")
                w.appendLine("开始: $date")
                w.appendLine("Sender: ${Build.MANUFACTURER} ${Build.MODEL}; Android ${Build.VERSION.RELEASE}; 版本 ${app.packageManager.getPackageInfo(app.packageName,0).versionName ?: "?"}")
                w.appendLine("请求: ${options.getStringExtra("transport") ?: "native"}; ${options.getStringExtra("codec")}; 分辨率 ${StreamResolution.fromShortEdge(options.getIntExtra("shortEdge",1080)).label}; ${options.getIntExtra("fps",60)} FPS; ${options.getIntExtra("bitrate",12000000)/1e6} Mbps")
                w.appendLine("Filename: S=手机请求的设置; TV=电视请求的设置; E=编码器实际配置; MIXED=参数发生过变化; REQ=画面流未协商成功。")
                w.appendLine("Filename flags: LL=low latency; NB=no B frames; RT=realtime; HR=headroom; QP=QP guard; A=async; AF=AF41; SV=SurfaceView; VS=balanced; WH=Wi-Fi high performance; M=mute; OSD=overlay; V=vendor latency; R=operating rate.")
                w.appendLine("CBR=${options.getBooleanExtra("cbr",true)}; 所选码率 — 编码器的固定目标; UDP 会调整 FEC 和 pacing，但不调整目标码率; 声音=${options.getBooleanExtra("audio",false)}; lowLatency=${options.getBooleanExtra("low",true)}; noB=${options.getBooleanExtra("noB",true)}")
                w.appendLine("Connection: "+(when { options.getBooleanExtra("adbUsb",false)->"ADB USB"; else->"LAN" }))
                w.appendLine("Frame Pacer requested cap: "+FramePacer.normalizeWaitMs(options.getIntExtra("tvPacerWaitMs",FramePacer.AUTO_WAIT_MS)).let { if(it==FramePacer.AUTO_WAIT_MS)"default (14/17 ms)" else "$it ms" })
                w.appendLine("Manual tuning requested (0=default, -1=off): CAP="+options.getIntExtra("encoderCap",0)+"; operatingRate="+options.getIntExtra("encoderRate",0)+"; vendorLatencyMode="+options.getIntExtra("vendorLatencyMode",0)+"; phaseMode="+options.getIntExtra("tvPhaseMode",0)+"; audioTargetMs="+options.getIntExtra("audioTargetMs",0))
                w.appendLine("RTP delta pacing requested (0=auto; Mbps): normal=${options.getIntExtra("normalDeltaMbps",0)}; large=${options.getIntExtra("largeDeltaMbps",0)}; largeThresholdKiB=128; fast path only; native pressure/slow cadence/deadlines retain priority")
                w.appendLine("AF41 requested=${options.getBooleanExtra("videoQos",false)}; Adaptive RTP pacing")
                w.appendLine("Async encoder requested=${options.getBooleanExtra("asyncEncoder",false)}; callback mode uses event wait instead of dequeue wait.")
                w.appendLine("Audio: Opus 160 kbit/s, 5 ms (negotiated); PCM16 fallback; AudioTX pcmPeak is sampled before compression.")
                w.appendLine("IDR 间隔: ${options.getFloatExtra("key",10f)} 秒")
                w.appendLine("电视测量约每秒一次。— = 无数据。测量时间相对于电视上会话开始时刻。")
                w.appendLine("文件末尾的范围是各区间测量的最小值和最大值，而不是单帧的。")
                w.appendLine("# Resources: 单个逻辑核心的 CPU 百分比（可能超过 100%）；Java/native heap 并非进程的完整 RSS；GC 间隔约 5 秒。")
                w.appendLine("# SenderAge: 手机侧独立计时区间；PTS→编码器输出的时延，单帧的 P95/P99；thermal — Android thermal status (0=none)。RTT — 最近一次有效测量。")
                w.appendLine("# Schema=19. 按秒诊断，不做逐帧 TX 跟踪。PTS→编码器输出的时延包含采集、等待和获取缓冲区；staleDrops=0：单个过期帧不会重置画面流；只有在延迟持续累积后才进行恢复。")
                w.appendLine("# SenderNet: preCallbackN/P95Us/P99Us/MaxUs — PTS→callback（采集、编码以及平台投递 callback；不是纯硬件编码器耗时）；-1 = 无数据。 callbackDrainN/P95Us/MaxUs — 从编码器 callback 到 drain 的等待（仅 async，-1 = 无数据）。\n# Probe: 约每 80 ms 一次的独立 UDP control 探测；汇总的 RTT P95/P99 在 SenderNet 中；LinkDiag — 窗口内的计数（matched 可能对应更早的发送），pending/evicted 不能证明丢包；-1/null = 不可用。LateProbe — 窗口内第一个延迟 >=200ms 的探测。outqBytes — 本地 UDP SIOCOUTQ 的快照，不是无线队列。CpuNs — 线程累计 CPU 时间；nice — 实际优先级。apChanged — 可观察到可用 BSSID 的变化，不能证明漫游；隐藏的 BSSID = null。TV diagMonoUs — 事件的单调时间戳，senderMonoUs — 接收时间；offsetUs = TV 减 sender，只是估计值，不是精确的无线时间。UdpKeySent — 成功写入套接字，RemoteIdr confirmed — 已提交给解码器，不是实际显示。报告中的丢包计数器已计入汇总。")
                w.appendLine("# nativeTx: native TX 工作线程的区间；datagrams/calls — 套接字接收的包数/系统调用数；partial — 部分 batch；blocked — EAGAIN/ENOBUFS；maxGapUs — 成功 batch 之间的暂停，maxPaceUs — pacing 等待，trafficClass — 实际 IP TOS/TCLASS（-1 不可用）；smoothFrames/fastFrames — 所选的策略；pacingRateMbps/batch — 最近一次发送速度和批大小；normalDeltaFrames/largeDeltaFrames — P 帧的发送尝试；normalDeltaMaxMbps/largeDeltaMaxMbps — 区间内选择的最大 pacing 速率（不是实际带宽，没有帧时为 0）。不测量无线传输。")
                w.appendLine("# RTP seq holes — 计入迟到包之前的初步空洞，不是最终丢包；kernel timestamps 仅在支持 SO_TIMESTAMPNS 时可用。RX/Surface — 缓冲区输出，不是面板的实际显示。")
                w.appendLine("# DiscoveryBroadcast=paused; 持有 Wi-Fi lock 并不保证激活硬件模式。ID 列为区间边界，ID 的平均值没有诊断意义。")
                w.appendLine("# Codec callbacks 按 PTS 匹配；lateness — 相对于 render 请求的正延迟；delivery — callback 投递时间。1% low 根据最长的 callback 间隔估算（至少 20 个间隔），不是面板的实际 FPS。顺序错乱、匹配丢失或 callback 被淘汰时不发布 1% low。直接输出和定时输出只表示 release 命令成功，不代表实际显示。槽位冲突会转为直接输出。Callback cadence 仅在覆盖充分且投递及时时发布；release call intervals 衡量调用完成，而不是面板。Coverage 是当前窗口内匹配数与请求数之比，可能受窗口边界影响。")
                w.appendLine()
                w.appendLine("编号; 时间 (秒); 间隔 (毫秒); 世代; " + SessionMetrics.labels.joinToString("; "))
                w.flush()
                return SessionReport(app, uri, name, naming, w)
            } catch(t: Throwable) {
                runCatching { out?.close() }
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        }
    }
    /** Only the report I/O worker updates this snapshot after open(). */
    private class Naming(private val version:String,private val date:String,options:Intent) {
        private fun flag(value:Boolean)=ReportFileName.flag(value)
        private fun bool(options:Intent,key:String,default:Boolean)=flag(options.getBooleanExtra(key,default))
        private val connection=if(options.getBooleanExtra("adbUsb",false))"ADB-USB" else "WIFI"
        private val requestedTransport=ReportFileName.transport(options.getStringExtra("transport") ?: "native")
        private val requestedCodec=ReportFileName.codec(options.getStringExtra("codec") ?: "")
        private val requestedFps=options.getIntExtra("fps",60)
        private val shortEdge=options.getIntExtra("shortEdge",1080)
        private val resolution=if(shortEdge==0)"NATIVE" else "${shortEdge}p"
        private val bitrate=fmt(options.getIntExtra("bitrate",12000000)/1e6)+"Mbps"
        private val requestedRate=if(options.getBooleanExtra("cbr",true))"CBR" else "VBR"
        private val key="IDR"+fmt(options.getFloatExtra("key",10f).toDouble())+"s"
        private val requestedFit=options.getBooleanExtra("fitDisplayResolution",false)
        private val requestedAudio=options.getBooleanExtra("audio",false)
        private val senderFlags="S-LL"+bool(options,"low",true)+"-NB"+bool(options,"noB",true)+
            "-RT"+bool(options,"realtime",true)+"-HR"+bool(options,"encoder_headroom",false)+
            "-QP"+bool(options,"qpGuard",true)+"-A"+bool(options,"asyncEncoder",true)+"-AF"+bool(options,"videoQos",false)
        private val tvFlags="TV-LL"+bool(options,"tvLow",true)+"-SV"+bool(options,"tvSurface",true)+
            "-VS"+bool(options,"tvBalanced",false)+"-WH"+bool(options,"tvWifiHigh",false)+
            "-M"+bool(options,"tvMute",false)+"-OSD"+bool(options,"tvOverlay",true)+
            FramePacer.normalizeWaitMs(options.getIntExtra("tvPacerWaitMs",FramePacer.AUTO_WAIT_MS)).let { if(it==FramePacer.AUTO_WAIT_MS)"" else "-FP${it}ms" }
        private val dimensions=mutableSetOf<String>()
        private val codecs=mutableSetOf<String>()
        private val fps=mutableSetOf<String>()
        private val transports=mutableSetOf<String>()
        private val encoderModes=mutableSetOf<String>()
        private val rateModes=mutableSetOf<String>()
        private val audioModes=mutableSetOf<String>()
        private var fitApplied:Boolean?=null
        private var audioEnabled=requestedAudio
        fun stream(spec:StreamSpec,fit:Boolean,encoderMode:String,rateMode:String) {
            dimensions.add(ReportFileName.dimensions(spec.width,spec.height))
            codecs.add(ReportFileName.codec(spec.codec));fps.add("${spec.fps}fps")
            transports.add(ReportFileName.transport(spec.transport))
            encoderModes.add(encoderMode);rateModes.add(rateMode);fitApplied=fit
            audioEnabled(spec.audio)
        }
        fun audioEnabled(enabled:Boolean) {
            audioEnabled=enabled
            if(!enabled)audioModes.add("OFF")
        }
        fun audioMode(mode:String){audioModes.add(mode)}
        fun fileName():String {
            fun one(values:Set<String>,fallback:String)=ReportFileName.oneOrMixed(values,fallback)
            val fit=when(fitApplied){true->"FIT-ON";false->"FIT-OFF";null->if(requestedFit)"FIT-REQON" else "FIT-REQOFF"}
            val audio=one(audioModes,if(audioEnabled)"UNCONF" else "OFF")
            return ReportFileName.build(version,date,listOf(connection,one(transports,requestedTransport),resolution,
                one(dimensions,"REQ"),one(fps,"${requestedFps}fps"),bitrate,one(codecs,requestedCodec),
                fit,one(rateModes,requestedRate+"req"),key,"AUD-"+audio,senderFlags,
                "E-"+one(encoderModes,"REQ"),tvFlags))
        }
    }

    private val start = SystemClock.elapsedRealtime()
    private val metrics = SessionMetrics.Accumulator()
    private data class Finish(val reason:String,val at:Long,val callback:(String?)->Unit)
    private val events=ArrayBlockingQueue<()->Unit>(128)
    private val dropped=AtomicInteger()
    @Volatile private var finishing:Finish?=null
    private var failed = false
    private var lastGeneration = -1
    private var receiverInfo = ""

    @Synchronized private fun enqueue(action:()->Unit) {
        if(finishing!=null)return
        if(!events.offer(action))dropped.incrementAndGet()
    }

    fun setStream(spec: StreamSpec,fit:Boolean,async:Boolean,qp:Boolean,vendor:Boolean,rate:Int,rateMode:String)=enqueue {
        if(failed || spec.generation == lastGeneration)return@enqueue
        lastGeneration = spec.generation
        naming.stream(spec,fit,"A"+ReportFileName.flag(async)+"-QP"+ReportFileName.flag(qp)+"-V"+ReportFileName.flag(vendor)+"-R"+rate,rateMode)
        writeSafely {
            writer.appendLine("# 画面流 ${spec.generation}: ${spec.width}x${spec.height}, ${spec.fps} FPS, ${spec.codec}, ${spec.transport}, audio=${spec.audio}")
        }
    }

    fun noteAudioEnabled(enabled:Boolean)=enqueue { naming.audioEnabled(enabled) }
    fun noteAudioMode(mode:String)=enqueue { naming.audioMode(mode) }

    private var resourceSampler:ProcessResourceSampler?=null // I/O worker only
    private var resourceAt=0L
    fun noteResources(generation:Int)=enqueue {
        val now=SystemClock.elapsedRealtime()
        val sampler=resourceSampler
        if(sampler==null){resourceSampler=ProcessResourceSampler();resourceAt=now;return@enqueue}
        val resource=sampler.sample()
        writeSafely{
            writer.appendLine("# Resources gen=$generation dtMs=${now-resourceAt}; cpu=${resource.cpu}; javaMiB=${resource.heapMiB}; nativeMiB=${resource.nativeMiB}; gc=${resource.gc}; gcMs=${resource.gcMs}")
        }
        resourceAt=now
    }

    fun noteEncoder(name: String, generation: Int) {
        val at=SystemClock.elapsedRealtime()-start
        enqueue {
            if(failed)return@enqueue
            writeSafely { writer.appendLine("# Encoder $generation: $name; reportTms=$at") }
        }
    }

    fun noteSender(generation: Int, age: SourceAgeWindow.Snapshot, rttUs: Long?, thermal: Int?) {
        val at=SystemClock.elapsedRealtime()
        enqueue {
        if(failed)return@enqueue
        writeSafely {
            writer.appendLine("# SenderAge t=${fmt((at-start)/1000.0)}s gen=$generation n=${age.count} p95=${fmt(age.p95Us?.div(1000.0))}ms p99=${fmt(age.p99Us?.div(1000.0))}ms max=${fmt(age.maxUs?.div(1000.0))}ms stale=${age.stale} rtt=${fmt(rttUs?.div(1000.0))}ms thermal=${thermal ?: "—"}")
        }
    }

    }
    fun noteNetwork(generation:Int, details:String) {
        val at=SystemClock.elapsedRealtime()
        enqueue {
        if(failed)return@enqueue
        writeSafely {
            writer.appendLine("# SenderNet t=${fmt((at-start)/1000.0)}s gen=$generation $details")
        }
    }

    }
    private var lastDecoderInfo=""
    fun accept(message: JSONObject)=enqueue {
        if(failed)return@enqueue
        val tv = message.optString("tvInfo").take(240)
        if(tv.isNotBlank() && tv != receiverInfo) {
            receiverInfo = tv
            writeSafely { writer.appendLine("# Receiver: $tv") }
        }
        val decoder=message.optString("decoderInfo").take(480)
        if(decoder.isNotBlank() && decoder!=lastDecoderInfo) {
            lastDecoderInfo=decoder
            writeSafely { writer.appendLine("# Receiver decoder: $decoder") }
        }
        val receiverError=message.optString("receiverError").take(360)
        if(receiverError.isNotBlank()) writeSafely { writer.appendLine("# Receiver error: $receiverError") }
        val batch = message.optJSONArray("telemetry") ?: return@enqueue
        for(i in 0 until minOf(batch.length(), 8)) {
            val row = batch.optJSONArray(i) ?: continue
            // Old releases had 27, 31 or 34 metric columns. New schema is append-only.
            if(row.length() !in listOf(4 + SessionMetrics.labels.size, 4 + SessionMetrics.labels.size - 4, 4 + SessionMetrics.labels.size - 8, 4 + SessionMetrics.labels.size - 12, 4 + SessionMetrics.labels.size - 16, 4 + SessionMetrics.labels.size - 20, 4 + SessionMetrics.labels.size - 24, 93, 90, 88, 81, 70, 62, 31, 35, 38)) continue
            val seq = row.optLong(0, -1)
            val elapsed = row.optLong(1, -1)
            val duration = row.optLong(2, -1)
            val generation = row.optInt(3, -1)
            if(seq <= 0 || seq > 100_000_000L || elapsed < 0 || duration <= 0 || generation < 0) continue
            val values = SessionMetrics.labels.indices.map { index ->
                row.optDouble(index+4, Double.NaN).takeIf { it.isFinite() && it >= 0.0 && it <= 1e12 }
            }
            if(!metrics.add(seq, values)) continue
            writeSafely {
                writer.appendLine(listOf(seq.toString(), fmt(elapsed/1000.0), duration.toString(), generation.toString()).joinToString("; ") +
                    "; " + values.joinToString("; ") { fmt(it) })
            }
        }
    }

    private inline fun writeSafely(action: () -> Unit) {
        if(failed) return
        try { action() } catch(e: Exception) {
            failed = true
            Log.w("UDP-RDP", "Session report write failed", e)
        }
    }

    // Never block a media/control thread or Activity teardown on storage.
    @Synchronized fun finish(reason:String,callback:(String?)->Unit) {
        if(finishing==null)finishing=Finish(reason,SystemClock.elapsedRealtime(),callback)
    }

    @Suppress("unused")
    private val worker=thread(name="session-report-io") {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
        var flushed=SystemClock.elapsedRealtime()
        while(true){
            val action=events.poll(100,TimeUnit.MILLISECONDS)
            if(action!=null)writeSafely { action() }
            val now=SystemClock.elapsedRealtime()
            if(now-flushed>=1000){writeSafely { writer.flush() };flushed=now}
            val end=finishing
            if(end!=null&&events.isEmpty()){
                val saved=publish(end)
                runCatching { end.callback(saved) }
                break
            }
        }
    }

    private fun publish(end:Finish):String? {
        try {
            if(!failed) {
                writer.appendLine()
                writer.appendLine("会话总结")
                writer.appendLine("手机端时长: ${fmt((end.at-start)/1000.0)} 秒")
                writer.appendLine("结束原因: ${end.reason}")
                writer.appendLine("Report queue: dropped events=${dropped.get()}")
                writer.appendLine("收到的测量数: ${metrics.samples}; 序列中缺失: ${metrics.missing}")
                writer.appendLine("最后一个不完整的秒以及丢失的最终 UDP 测量可能缺失。")
                if(metrics.samples == 0L) writer.appendLine("没有电视遥测数据。请检查两个应用是否均已更新。")
                writer.appendLine()
                writer.appendLine("指标 | 最小值 — 最大值 | 平均值 | 测量次数")
                SessionMetrics.labels.zip(metrics.ranges).forEach { (label, range) ->
                    val span = if(range.count > 0) "${fmt(range.min)} — ${fmt(range.max)}" else "—"
                    writer.appendLine("$label | $span | ${fmt(range.mean)} | ${range.count}")
                }
            }
        } catch(e: Exception) {
            failed = true
            Log.w("UDP-RDP", "Session report summary failed", e)
        } finally {
            runCatching { writer.close() }.onFailure { failed = true }
        }
        return try {
            val resolver=context.contentResolver
            val finalName=naming.fileName()
            // Renaming is best effort; a storage-provider failure must not
            // prevent the original pending report from being published.
            if(finalName!=initialName)runCatching {
                check(resolver.update(uri,ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME,finalName)
                },null,null)>0)
            }.onFailure { Log.w("UDP-RDP","Report rename failed",it) }
            val updated = resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null)
            check(updated > 0)
            val savedName=runCatching {
                resolver.query(uri,arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),null,null,null)?.use { cursor ->
                    if(cursor.moveToFirst())cursor.getString(0) else null
                }
            }.getOrNull() ?: initialName
            if(failed) "$savedName（不完整）" else savedName
        } catch(e: Exception) {
            Log.e("UDP-RDP", "Could not publish report", e)
            null
        }
    }
}
