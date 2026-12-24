package com.udprdp.common

/** Fixed order shared by the TV control telemetry and the phone's report. */
object SessionMetrics {
    val labels = listOf(
        "RX FPS", "IN FPS", "Surface FPS", "编码器 (ms)", "解码器 (ms)",
        "RX → Surface (ms)", "采集 → Surface, 估算 (ms)", "RTT (ms)",
        "丢帧", "FEC, 恢复的数据包", "输出跳过", "队列溢出",
        "抖动 (ms)", "比特率 (Mbps)", "Sender drop", "等待 IDR",
        "已解码 FPS", "RX 数据包", "无效数据包",
        "编码器 FPS (sender)", "已发送 FPS", "已发送 IDR", "发送错误",
        "最大发送帧耗时 (ms)", "最大 sender 队列 (ms)", "最大帧 (KiB)", "FEC parity 每块 (delta)",
        "Native: 组装期限", "Native: 缺失 ID", "Native: 重排序窗口", "Native: CRC",
        "Native: UDP socket 丢包 (数据包)", "Native: SO_RCVBUF (字节)", "Native: 完整 RX 批次",
        "Native: 最大 userspace 数据包停顿 (ms)", "Native: 最大 kernel 数据包停顿 (ms)", "Native: 最大 kernel→userspace (ms)",
        "Native: RTP seq 断层 (重排序前)", "Native: RTP seq 回退/重复",
        "Native: 缺失 ID 的迟到数据包", "Native: 有迟到数据包的缺失 ID",
        "Native: 最大 pending 帧数", "Native: 最大帧组装/等待 (ms)", "Native: 跳过时缺失的 data shards",
        "Native: 最大连续缺失 ID", "Native: 首个缺失 ID", "Native: 最后一个缺失 ID",
        "Native: 首个已组装 ID", "Native: 最后一个已组装 ID", "Native: UDP payload RX (Mbps)",
        "最大 RX 帧间隔 (ms)", "最大 PTS 间隔 (ms)", "RX 关键帧", "TV IDR 请求",
        "TV Wi-Fi lock held", "TV Wi-Fi RSSI (-dBm)", "TV Wi-Fi frequency (MHz)", "TV Wi-Fi RX link (Mbps)",
        "Pacer target interval P50 (ms)", "Pacer target interval P95 (ms)", "Pacer target interval P99 (ms)",
        "Pacer wait P95 (ms)", "Pacer late bypass", "Codec render interval P50 (ms)", "Codec render interval P95 (ms)", "Codec render interval P99 (ms)",
        "Decoder ready interval P95 (ms)", "Decoder ready interval P99 (ms)",
        "Codec render lateness P95 (ms)", "Codec callback delivery P95 (ms)",
        "Codec callback 1% low FPS, 估算", "Codec callbacks matched", "Codec callbacks unmatched",
        "Codec callback timestamp reordered", "Codec callback pending evicted",
        "Pacer VSync aligned frames", "Display refresh (Hz)",
        "Native: 快速切换至 IDR", "Native: 丢弃的依赖帧",
        "Audio: 跳过的数据包", "Audio: 部分写入",
        "Audio: 丢弃的 PCM 采样帧", "Audio: 队列重置", "Audio: 最大队列 (ms)",
        "Pacer: 时隙冲突 (跳过已解码帧)", "Audio: playback rate (Hz)",
        "RX Pool: 已分配缓冲区", "RX Pool: 复用次数", "RX Pool: 缓存 (KiB)",
        "TV CPU (单核 %)", "TV Java heap (MiB)", "TV native heap (MiB)", "TV GC count (5s)", "TV GC time (ms/5s)",
        "Pacer: 直接输出", "Pacer: 定时输出", "Pacer: 时隙冲突 (直接输出)", "Source cadence (FPS)",
        "Codec callback coverage (%)", "Surface release call interval P95 (ms)",
        "Surface release call interval P99 (ms)", "Surface release call 1% low FPS, 估算",
        "Audio: underruns", "Audio: 重排序窗口内数据包", "Audio: 迟到/重复",
        "Audio: 被替换的 PCM 采样帧", "Audio: AudioTrack 最大队列 (ms)",
        "Audio: AudioTrack 实际缓冲区 (frames)", "Audio: performance mode", "Audio: rate correction supported",
        "Audio: AudioTrack 最小队列 (ms)", "Audio: 最大 RX 数据包间隔 (ms)",
        "Audio: 最大 renderer 停顿 (ms)", "Audio: AudioTrack 目标填充 (ms)",
        "Audio: software rate (Hz)", "Audio: 队列为空时的 PCM 替换 (frames)",
        "Audio: 共享队列上限 (ms)", "Audio: AudioTrack 启动次数"
    )

    class Range {
        var count = 0L; private set
        var min = Double.POSITIVE_INFINITY; private set
        var max = Double.NEGATIVE_INFINITY; private set
        private var sum = 0.0
        val mean: Double? get() = if(count == 0L) null else sum / count
        fun add(value: Double?) {
            if(value == null || !value.isFinite() || value < 0.0 || value > 1e12) return
            min = minOf(min, value); max = maxOf(max, value); sum += value; count++
        }
    }

    class Accumulator {
        val ranges = List(labels.size) { Range() }
        var lastSequence = 0L; private set
        var samples = 0L; private set
        var missing = 0L; private set

        /** The TV repeats an ordered rolling window; repeated UDP samples count once. */
        fun add(sequence: Long, values: List<Double?>): Boolean {
            if(sequence <= lastSequence || values.size != labels.size) return false
            missing += sequence - lastSequence - 1
            lastSequence = sequence
            samples++
            ranges.zip(values).forEach { (range, value) -> range.add(value) }
            return true
        }
    }
}
