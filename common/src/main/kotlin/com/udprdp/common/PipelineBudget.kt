package com.udprdp.common

/** Shared queue and playout limits. Unknown cross-device timestamps never
 * force a drop. The target excludes physical panel processing. */
class PipelineBudget(fps:Int,maxPacingNs:Long=17_000_000L) {
    private val period=1_000_000_000L/fps.coerceIn(1,240)
    // tv-dpad latency-tolerant profile (viewer-only): every stage keeps a
    // multi-second budget so a large access unit always finishes sending and a
    // late-but-complete frame is still decoded and displayed. Nothing here
    // drops a frame or lowers quality; playback simply runs behind the source.
    val sendQueueNs=(period*45).coerceIn(500_000_000L,1_500_000_000L)
    val keyQueueNs=(period*90).coerceIn(1_000_000_000L,3_000_000_000L)
    fun sendAgeLimit(key:Boolean):Long=if(key)keyQueueNs else sendQueueNs
    // Deep FIFO so a large IDR (or a burst of large P-pictures paced at
    // 35-60 Mbps) can never push a dependent frame out of the queue.
    val recoveryQueueCapacity=96
    val recoveryWindowNs=3_000_000_000L
    fun recoverySendAgeLimit(key:Boolean,recovering:Boolean):Long =
        if(recovering)maxOf(sendAgeLimit(key),2_500_000_000L) else sendAgeLimit(key)
    // UDP admission fixes the per-AU budget; an expiring admission window
    // must not retroactively shrink an already queued reference picture.
    // Reliable TCP retains its existing live-window policy.
    fun queuedRecovery(nativeUdp:Boolean,admittedInRecovery:Boolean,activeWindow:Boolean):Boolean =
        if(nativeUdp)admittedInRecovery else activeWindow
    // Queue age consumes the same deadline as native TX; recovery retains its bounded window.
    fun largeDelta(key:Boolean,bytes:Int):Boolean = !key && bytes>=128*1024
    fun opensDeltaWindow(key:Boolean,bytes:Int,recovering:Boolean,queueEmpty:Boolean):Boolean =
        largeDelta(key,bytes) && !recovering && queueEmpty
    fun nativeSendBudgetUs(key:Boolean,recovering:Boolean,ageNs:Long,bytes:Int=0):Int {
        val large=recovering && largeDelta(key,bytes)
        val total=sendAgeLimit(key)+if(key || recovering)2_500_000_000L else 1_500_000_000L
        val native=if(key)3_000_000_000L else if(large)1_500_000_000L else 600_000_000L
        return (minOf(native,total-ageNs.coerceAtLeast(0)).coerceAtLeast(0)/1000).toInt()
    }
    // TCP cannot abandon part of an AU and continue the same byte stream.
    // Give keyframes a separate bounded deadline, without enlarging UDP queues.
    fun tcpQueueAgeLimit(key:Boolean,recovering:Boolean):Long =
        if(key || recovering)120_000_000L else sendQueueNs
    fun tcpSendBudgetUs(key:Boolean,recovering:Boolean,ageNs:Long):Int {
        val total=if(key || recovering)180_000_000L else 75_000_000L
        return (minOf(if(key)150_000_000L else 60_000_000L,total-ageNs.coerceAtLeast(0)).coerceAtLeast(0)/1000).toInt()
    }
    // Optional work should not consume the remainder of an already old AU.
    fun canPrepare(key:Boolean,ageNs:Long):Boolean=ageNs in 0..sendAgeLimit(key)/2
    val decodeQueueNs=(period*45).coerceIn(500_000_000L,1_500_000_000L)
    val catchUpNs=(period*60).coerceIn(1_000_000_000L,2_000_000_000L)
    // Network reordering may legitimately consume part of this budget. Do not
    // grant a second full latency window after native assembly completes.
    val deltaAgeNs=(period*120).coerceIn(2_000_000_000L,4_000_000_000L)
    fun decodeDeadline(assembledNs:Long,firstPacketNs:Long):Long =
        minOf(assembledNs+decodeQueueNs,firstPacketNs+deltaAgeNs)
    private val totalNs=(period*6).coerceIn(70_000_000L,150_000_000L)
    private val pacingLimitNs=minOf(FramePacer.waitLimitNs(fps.coerceIn(1,240),maxPacingNs),
        (if(maxPacingNs>FramePacer.DEFAULT_WAIT_MS*1_000_000L)period*2 else period)+333_334L)
    fun pacingBudget(captureAgeUs:Long,localAgeNs:Long):Long {
        val remainingLocal=(decodeQueueNs-localAgeNs).coerceAtLeast(0)
        val remainingTotal=if(captureAgeUs in 0..2_000_000L)(totalNs-captureAgeUs*1000).coerceAtLeast(0) else Long.MAX_VALUE
        return minOf(pacingLimitNs,remainingLocal,remainingTotal)
    }
}
