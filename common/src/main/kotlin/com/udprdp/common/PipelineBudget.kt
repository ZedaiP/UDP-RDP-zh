package com.udprdp.common

/** Shared queue and playout limits. Unknown cross-device timestamps never
 * force a drop. The target excludes physical panel processing. */
class PipelineBudget(fps:Int,maxPacingNs:Long=17_000_000L) {
    private val period=1_000_000_000L/fps.coerceIn(1,240)
    // tv-dpad: accept roughly 50-120 ms of extra latency so a large keyframe can
    // finish sending instead of being dropped and forcing an IDR wait loop.
    val sendQueueNs=(period*3).coerceIn(30_000_000L,85_000_000L)
    val keyQueueNs=(period*7).coerceIn(60_000_000L,240_000_000L)
    fun sendAgeLimit(key:Boolean):Long=if(key)keyQueueNs else sendQueueNs
    // A large IDR monopolizes the single TX worker. Preserve the reference
    // chain briefly rather than immediately destroying it and requesting
    // another large IDR. Never expand normal steady-state buffering.
    val recoveryQueueCapacity=8
    val recoveryWindowNs=360_000_000L
    fun recoverySendAgeLimit(key:Boolean,recovering:Boolean):Long =
        if(recovering)maxOf(sendAgeLimit(key),240_000_000L) else sendAgeLimit(key)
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
        val total=if(key || recovering)recoveryWindowNs else sendQueueNs+50_000_000L
        val native=if(key)240_000_000L else if(large)140_000_000L else 85_000_000L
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
    val decodeQueueNs=(period*4).coerceIn(30_000_000L,90_000_000L)
    val catchUpNs=period*2
    // Network reordering may legitimately consume part of this budget. Do not
    // grant a second full latency window after native assembly completes.
    val deltaAgeNs=(period*10).coerceIn(120_000_000L,260_000_000L)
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
