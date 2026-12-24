package com.udprdp.common

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import kotlin.concurrent.thread

/** Scoped to one Activity. Dismissing a panel also invalidates pending probe callbacks. */
class LanDialogs(private val a: Activity) {
    private var keypad: Dialog? = null
    private var diagnostics: Dialog? = null
    private fun column() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

    fun close() {
        keypad?.dismiss()
        diagnostics?.dismiss()
    }

    fun show(status: () -> String) {
        if (diagnostics?.isShowing == true) return
        val body = column()
        val stats = Ui.text(a, "", 14f)
        val result = Ui.text(a, "", 14f).apply { setTextColor(Ui.mint) }
        val test = TvUi.button(a, "测试指定 IP", true) {
            input(null) { result.text = it }
        }
        body.addView(stats)
        body.addView(result)
        body.addView(test, LinearLayout.LayoutParams(-1,-2))
        val refresh = object : Runnable {
            override fun run() {
                if (!stats.isAttachedToWindow) return
                stats.text = NetworkDiagnostics.describe(a) + "\n" + status()
                stats.postDelayed(this, 1000)
            }
        }
        diagnostics = TvUi.panel(a,"网络诊断",body,test) { stats.removeCallbacks(refresh) }
        stats.post(refresh)
    }

    fun manual(connect: (String) -> Unit) = input(connect) {}

    private fun input(connect: ((String) -> Unit)?, result: (String) -> Unit) {
        if (keypad?.isShowing == true) return
        val body = column()
        var ip = DeviceHistory.last(a)?.hostAddress.orEmpty()
        val address = Ui.text(a,ip,21f).apply {
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            hint = "192.168.1.10"
            setHintTextColor(Ui.muted)
        }
        val tip = Ui.text(a,"请输入对方的局域网 IPv4 地址",13f).apply { setTextColor(Ui.mint) }
        var pending = false
        lateinit var dialog: Dialog
        val keys = listOf("1","2","3","4","5","6","7","8","9",".","0","退格","清空",
            if(connect == null) "测试" else "连接").mapIndexed { i, label ->
            TvUi.button(a,label,i == 13) {
                if (pending) return@button
                when(i) {
                    11 -> ip = ip.dropLast(1)
                    12 -> ip = ""
                    13 -> {
                        if (LanPeer.parse(ip) == null) {
                            tip.text = "请检查 IPv4 地址"
                            return@button
                        }
                        pending = true
                        val target = ip
                        tip.text = "正在测试 $target …"
                        thread(name = "lan-test") {
                            val reply = runCatching { NetworkDiagnostics.test(a.applicationContext,target,connect != null) }
                                .getOrElse { NetworkDiagnostics.Result(it.message ?: "测试失败") }
                            a.runOnUiThread {
                                if (!dialog.isShowing || a.isFinishing || a.isDestroyed) return@runOnUiThread
                                pending = false
                                if (connect == null) { dialog.dismiss(); result(reply.message) }
                                else if (reply.ready) { dialog.dismiss(); connect(target) }
                                else tip.text = "控制端口 50003 · ${reply.message}"
                            }
                        }
                    }
                    else -> if (ip.length < 15) ip += label
                }
                address.text = ip
            }
        }
        body.addView(address)
        body.addView(tip)
        body.addView(TvUi.grid(a,keys,3))
        dialog = TvUi.panel(a,if (connect == null) "通信测试" else "手动连接",body,
            if (ip.isEmpty()) keys.first() else keys.last())
        keypad = dialog
    }
}
