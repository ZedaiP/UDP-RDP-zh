package com.udprdp.common

import android.app.Activity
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
    private const val PACKAGE="com.udprdp.sender"
    private const val PREFS="application_role"
    private const val KEY="mode"
    fun isUnified(context:Context)=context.packageName==PACKAGE
    fun current(context:Context):AppMode?=AppMode.fromStored(
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getString(KEY,null))
    fun choose(activity: Activity) {
        if (isUnified(activity)) {
            activity.startActivity(Intent().setClassName(PACKAGE, "$PACKAGE.ModeLauncherActivity")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        activity.finish()
    }
    fun open(activity:Activity,mode:AppMode) {
        // Persist before navigating; never start the other role if saving failed.
        if(!activity.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putString(KEY,mode.stored).commit()) {
            Toast.makeText(activity,"无法保存模式",Toast.LENGTH_LONG).show()
            return
        }
        activity.startActivity(Intent().setClassName(activity.packageName,mode.component)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        activity.finish()
    }
}
