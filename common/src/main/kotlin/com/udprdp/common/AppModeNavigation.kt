package com.udprdp.common

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.widget.Toast

enum class AppMode(val stored:String,val component:String,val label:String) {
    SEND("send","com.udprdp.sender.MainActivity","发送"),
    RECEIVE("receive","com.udprdp.receiver.MainActivity","接收");
    companion object {
        fun fromStored(value:String?):AppMode?=entries.firstOrNull { it.stored==value }
    }
}

/** Navigation only: existing activities retain ownership of all streaming resources. */
object AppModeNavigation {
    const val APK_ASSET="UDP-RDP.apk"
    private const val PACKAGE="com.udprdp.sender"
    private const val PREFS="application_role"
    private const val KEY="mode"
    fun isUnified(context:Context)=context.packageName==PACKAGE
    fun current(context:Context):AppMode?=AppMode.fromStored(
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getString(KEY,null))
    fun open(activity:Activity,mode:AppMode,beforeSwitch:()->Unit={}) {
        // Persist before navigating; never start the other role if saving failed.
        if(!activity.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString(KEY,mode.stored).commit()) {
            Toast.makeText(activity,"无法保存模式",Toast.LENGTH_LONG).show()
            return
        }
        beforeSwitch()
        activity.startActivity(Intent().setClassName(activity.packageName,mode.component)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        activity.finish()
    }
    fun confirmSwitch(activity:Activity,target:AppMode,canSwitch:()->Boolean,beforeSwitch:()->Unit) {
        fun unavailable() {
            Toast.makeText(activity,"请先结束推流并等待资源释放",Toast.LENGTH_LONG).show()
        }
        if(!canSwitch()){unavailable();return}
        Ui.showDialog(activity,AlertDialog.Builder(activity)
            .setTitle("切换工作模式？")
            .setMessage("新模式："+target.label+"。发送与接收设置将会保留。")
            .setNegativeButton("取消",null)
            .setPositiveButton("切换") { _,_->
                if(canSwitch())open(activity,target,beforeSwitch) else unavailable()
            }.create())
    }
}
