package com.udprdp.sender

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.udprdp.common.*

/** Shared mode chooser for touch and Android TV remote control. */
class ModeLauncherActivity:Activity() {
    private val ambient=AmbientBackground()
    private val lan = LanDialogs(this)
    private var navigating=false
    private fun dp(value:Int)=Ui.dp(this,value)
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        val mode=AppModeNavigation.current(this)
        val root=FrameLayout(this).apply { background=ambient }
        val scroll=ScrollView(this).apply {
            isFillViewport=true;isVerticalScrollBarEnabled=false
            setPadding(dp(20),dp(16),dp(20),dp(16))
        }
        val center=FrameLayout(this)
        val page=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_HORIZONTAL
        }
        val width=minOf(resources.displayMetrics.widthPixels-dp(40),dp(560)).coerceAtLeast(dp(180))
        center.addView(page,FrameLayout.LayoutParams(width,-2,Gravity.CENTER))
        fun heading(value:String,size:Float,color:Int,bold:Boolean=false)=Ui.text(this,value,size).apply {
            gravity=Gravity.CENTER;setTextColor(color)
            if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        }
        page.addView(TvUi.signature(this),LinearLayout.LayoutParams(-2,-2).apply { gravity=Gravity.CENTER_HORIZONTAL })
        page.addView(heading("UDP-RDP",28f,Color.WHITE,true))
        page.addView(heading("选择工作模式",20f,Ui.mint,true))
        page.addView(heading("您想如何使用这台设备？",13f,Ui.muted))
        val send=modeCard(AppMode.SEND,R.drawable.mode_send,
            "将屏幕和声音投屏到另一台设备")
        val receive=modeCard(AppMode.RECEIVE,R.drawable.mode_receive,
            "观看另一台设备的投屏")
        for(card in listOf(send,receive))page.addView(card,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
        page.addView(TvUi.button(this,"网络诊断") {
            lan.show { "选择模式后开启发现服务 · 可测试远端接收设备" }
        }, LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
        page.addView(heading("进入发送或接收后，按返回键可重新选择。",12f,Ui.muted),
            LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
        scroll.addView(center,FrameLayout.LayoutParams(-1,-2))
        root.addView(scroll,FrameLayout.LayoutParams(-1,-1))
        setContentView(root)
        val initial = if(mode == AppMode.RECEIVE) receive else send
        TvUi.focus(initial)
    }
    override fun dispatchKeyEvent(event:android.view.KeyEvent):Boolean {
        return TvUi.navigate(findViewById(android.R.id.content),event) || super.dispatchKeyEvent(event)
    }
    private fun modeCard(mode:AppMode,icon:Int,description:String)=LinearLayout(this).apply {
        orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
        minimumHeight=dp(88);setPadding(dp(14),dp(10),dp(14),dp(10))
        background=Ui.shape(this@ModeLauncherActivity,Ui.cardFill,20,Ui.outline)
        foreground=Ui.pressOverlay(this@ModeLauncherActivity,20)
        isFocusable=true;isClickable=true
        contentDescription=mode.label+". "+description
        val image=ImageView(this@ModeLauncherActivity).apply {
            setImageResource(icon);setColorFilter(Ui.mint);scaleType=ImageView.ScaleType.FIT_CENTER
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(image,LinearLayout.LayoutParams(dp(48),dp(48)))
        val labels=LinearLayout(this@ModeLauncherActivity).apply {
            orientation=LinearLayout.VERTICAL
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(Ui.text(this@ModeLauncherActivity,mode.label,19f).apply {
                typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);setPadding(0,0,0,0)
            })
            addView(Ui.text(this@ModeLauncherActivity,description,13f).apply {
                setTextColor(Ui.muted);setPadding(0,dp(4),0,0)
            })
        }
        addView(labels,LinearLayout.LayoutParams(0,-2,1f).apply { leftMargin=dp(14) })
        val arrow=ImageView(this@ModeLauncherActivity).apply {
            setImageResource(com.udprdp.common.R.drawable.ui_chevron);setColorFilter(Ui.mint);rotation=-90f
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(arrow,LinearLayout.LayoutParams(dp(24),dp(24)))
        setOnClickListener {
            if (mode == AppMode.RECEIVE && (StreamService.running || StreamService.cleaningUp)) {
                android.widget.Toast.makeText(this@ModeLauncherActivity,"请先在发送端停止投屏",android.widget.Toast.LENGTH_SHORT).show()
            } else if(!navigating){
                navigating=true
                AppModeNavigation.open(this@ModeLauncherActivity,mode)
                navigating=false
            }
        }
    }
    override fun onResume(){super.onResume();ambient.setAnimating(ValueAnimator.areAnimatorsEnabled())}
    override fun onDestroy(){lan.close();super.onDestroy()}
    override fun onPause(){ambient.setAnimating(false);super.onPause()}
}
