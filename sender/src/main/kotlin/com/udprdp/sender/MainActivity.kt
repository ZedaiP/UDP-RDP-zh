package com.udprdp.sender

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.media.MediaCodecList
import android.media.projection.MediaProjectionManager
import android.media.projection.MediaProjectionConfig
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.animation.ValueAnimator
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.Gravity
import android.view.MotionEvent
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.*
import com.udprdp.common.*
import rikka.shizuku.Shizuku

class MainActivity: Activity() {
    private var discovery:Discovery?=null
    private var connectionMode = 0
    private var connectionInitialized = false
    private val isUsb get() = connectionMode == 1
    private val connectionCards = mutableListOf<LinearLayout>()
    private val connectionNames = mutableListOf<TextView>()
    private val connectionMarks = mutableListOf<TextView>()
    private val connectionBodies = mutableListOf<LinearLayout>()
    private val connectionMotion = AccordionMotion()
    private var discoveryStarted=false
    private var lanBrowse=false
    private lateinit var updater: Updater
    private var aboutDialog: Dialog? = null
    private lateinit var codec: Spinner
    private lateinit var transport: Spinner
    private lateinit var resolution: Spinner
    private lateinit var fps: Spinner
    private lateinit var bitrate: SeekBar
    private lateinit var mode: Spinner
    private lateinit var key: Spinner
    private lateinit var low: Switch
    private lateinit var noB: Switch
    private lateinit var realtime: Switch
    private lateinit var encoderCap: SeekBar
    private lateinit var encoderRate: SeekBar
    private lateinit var normalDeltaPacing: SeekBar
    private lateinit var largeDeltaPacing: SeekBar
    private lateinit var vendorLatency: Switch
    private lateinit var tvPhase: Switch
    private lateinit var audioTarget: SeekBar
    private lateinit var asyncEncoder: Switch
    private lateinit var videoQos: Switch
    private lateinit var status: TextView
    private lateinit var devices: LinearLayout
    private data class Seen(val tv: Tv, var seenAt: Long)
    private val found = linkedMapOf<String, Seen>()
    private val deviceRows = linkedMapOf<String, LinearLayout>()
    private val deviceNames = linkedMapOf<String, TextView>()
    private val deviceDetails = linkedMapOf<String, TextView>()
    private lateinit var searchProgress: ProgressBar
    private var wasRunning = false
    private val availableForMs = 4500L
    private val prefs by lazy { getSharedPreferences("settings",MODE_PRIVATE) }
    private val projection by lazy { getSystemService(MediaProjectionManager::class.java) }
    private val supported by lazy {
        listOf("video/avc","video/hevc").filter { mime ->
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { it.isEncoder && it.isHardwareAccelerated && it.supportedTypes.any { t -> t.equals(mime,true) } }
        }
    }
    private val panelColor = Ui.cardFill
    private val borderColor = Ui.outline
    private val mutedColor = Ui.muted
    private val accentColor = Ui.accent
    private val fieldColor = Ui.field
    private val brightAccent = Ui.mint
    private val ambient=AmbientBackground()
    private var statusInset=0
    private val headerBars=mutableListOf<LinearLayout>()
    private var foregroundPage=false
    private lateinit var screen: LinearLayout
    private lateinit var home: FrameLayout
    private lateinit var presetStack: LinearLayout
    private lateinit var customBody: LinearLayout
    private lateinit var customSummary: TextView
    private var selectedPreset = -1
    private val presetCards=mutableListOf<LinearLayout>()
    private val presetHeads=mutableListOf<TextView>()
    private val presetBodies=mutableListOf<LinearLayout>()
    private val presetArrows=mutableListOf<TextView>()
    private val presetMotion=AccordionMotion()
    private data class Section(val body:LinearLayout,val arrow:ImageView,var open:Boolean=false)
    private val sections=mutableMapOf<LinearLayout,MutableList<Section>>()
    private val sectionMotions=mutableMapOf<LinearLayout,AccordionMotion>()
    private lateinit var appOptions:LinearLayout
    private lateinit var appSettings: FrameLayout
    private lateinit var tvLow: Switch
    private lateinit var tvSurface: Switch
    private lateinit var tvWifi: Switch
    private lateinit var tvBalanced: Switch
    private lateinit var tvPacerWait: SeekBar
    private data class TuningBinding(val requested:()->Int,val refresh:()->Unit)
    private val tuningBindings=mutableMapOf<SeekBar,TuningBinding>()
    private data class CustomSetting(val defaultValue:()->Int,val applyValue:(Int)->Unit) {
        fun reset()=applyValue(defaultValue())
    }
    private val customSettings=linkedMapOf<View,CustomSetting>()
    private lateinit var transmitAudio: Switch
    private lateinit var tvOverlay: Switch
    private lateinit var saveReport: Switch
    private lateinit var fitDisplay: Switch
    private var qualityResolutionLabel:TextView?=null
    private var changingFitDisplay=false
    // 0 = idle; 1 = geometry permission; 2 = stream permission.
    private var fitPermissionStage=0
    private fun setFitPreference(enabled:Boolean) {
        changingFitDisplay=true
        fitDisplay.isChecked=enabled
        changingFitDisplay=false
        prefs.edit().putBoolean("fit_display_resolution_v1",enabled).apply()
        refreshSummary()
    }
    private fun finishFitPermission(enabled:Boolean,message:String?=null) {
        fitPermissionStage=0
        setFitPreference(enabled)
        refreshConnection()
        if(message!=null)Toast.makeText(this,message,Toast.LENGTH_LONG).show()
    }
    private fun requestFitPermission() {
        if(fitPermissionStage!=0 || StreamService.running)return
        if(Build.VERSION.SDK_INT<35) {
            finishFitPermission(false,"分辨率适配需要 Android 15+");return
        }
        if(DisplayPowerController.authorized()) {
            finishFitPermission(true);return
        }
        setFitPreference(false)
        fitPermissionStage=1
        refreshConnection()
        val requested=runCatching {
            if(Shizuku.pingBinder() && !Shizuku.isPreV11() && !Shizuku.shouldShowRequestPermissionRationale()) {
                Shizuku.requestPermission(41);true
            } else false
        }.getOrDefault(false)
        if(!requested)finishFitPermission(false,"请启动 Shizuku 并授予 UDP-RDP 访问权限")
    }
    private fun requestStreamPermission() {
        if(fitPermissionStage!=0)return
        fitPermissionStage=2;refreshConnection()
        val requested=runCatching {
            if(Shizuku.pingBinder() && !Shizuku.isPreV11() && !Shizuku.shouldShowRequestPermissionRationale()) {
                Shizuku.requestPermission(41);true
            } else false
        }.getOrDefault(false)
        if(!requested) {
            fitPermissionStage=0;refreshConnection()
            Toast.makeText(this,"投屏前请启动 Shizuku 并允许 UDP-RDP 访问",Toast.LENGTH_LONG).show()
        }
    }
    private val screenPermissionListener=Shizuku.OnRequestPermissionResultListener { code, result ->
        if(code==41) handler.post {
            if(!isDestroyed && fitPermissionStage==2) {
                fitPermissionStage=0;refreshConnection()
                Toast.makeText(this,if(DisplayPowerController.authorized())"已获得 Shizuku 权限，请再次点击「启动」。" else "未获得 Shizuku 权限",Toast.LENGTH_LONG).show()
            } else if(!isDestroyed && ::fitDisplay.isInitialized && fitPermissionStage==1) {
                if(result==PackageManager.PERMISSION_GRANTED && DisplayPowerController.authorized())finishFitPermission(true)
                else finishFitPermission(false,"未获得 Shizuku 权限")
            }
        }
    }
    private val deviceButtons = linkedMapOf<String, Button>()
    private var pendingAddress: String? = null
    private var captureRequested = false
    // Only an explicit tap on a currently advertised USB TV arms capture.
    private var usbLaunchConnection: String? = null
    private lateinit var connectionTitle: TextView
    private lateinit var settingsNotice: TextView
    private var page = 0
    private var pendingUntil = 0L
    private var stoppingUntil = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val refreshTask = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            refreshConnection()
            handler.postDelayed(this, 350L)
        }
    }

    private fun dp(value: Int) = Ui.dp(this, value)
    private fun stack() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun line() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun shape(color: Int, radius: Int = 18, stroke: Int? = null) =
        Ui.shape(this,color,radius,stroke)
    private fun label(value: String, size: Float = 14f, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    private fun LinearLayout.space(height: Int) {
        addView(View(this@MainActivity), LinearLayout.LayoutParams(1, dp(height)))
    }
    private fun LinearLayout.full(view: View) {
        addView(view, LinearLayout.LayoutParams(-1, -2))
    }
    private fun card(parent: LinearLayout, title: String, description: String? = null): LinearLayout {
        val body = stack().apply {
            background = shape(panelColor, 20, borderColor)
            setPadding(dp(16), dp(15), dp(16), dp(16))
            full(label(title, 17f, Color.WHITE, true))
            if (description != null) {
                space(4)
                full(label(description, 13f, mutedColor))
            }
            space(12)
        }
        parent.full(body)
        parent.space(12)
        return body
    }
    private fun button(value: String, primary: Boolean = false, callback: () -> Unit) =
        Button(this).apply {
            text = value
            textSize = 14f
            setButtonStyle(this, primary)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener { callback() }
        }
    private fun setButtonStyle(button: Button, primary: Boolean, danger: Boolean = false) {
        Ui.styleButton(this,button,primary,danger)
    }
    private fun pressOverlay(radius:Int)=Ui.pressOverlay(this,radius)
    private fun clickableCard(card:LinearLayout,radius:Int,action:()->Unit) {
        card.foregroundGravity=Gravity.FILL
        card.foreground=pressOverlay(radius)
        // A touch must activate the card, not only acquire keyboard focus.
        card.isFocusableInTouchMode=false
        card.isFocusable=true
        card.setOnClickListener { action() }
    }
    // A native switch/spinner keeps its own touch handling. Mirror its press
    // onto the surrounding card without intercepting drag, click or scrolling.
    private fun mirrorControlPress(card:LinearLayout,control:View) {
        control.setOnTouchListener { view,event ->
            when(event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    card.isPressed=true
                }
                MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> card.isPressed=false
                MotionEvent.ACTION_MOVE -> if(event.x<0 || event.y<0 || event.x>view.width || event.y>view.height)card.isPressed=false
            }
            false
        }
    }
    private fun art(parent:LinearLayout,kind:String,height:Int=94) {
        parent.addView(SettingArt(this,kind),LinearLayout.LayoutParams(-1,dp(height)))
    }
    private fun divider(parent:LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(borderColor) },LinearLayout.LayoutParams(-1,dp(1)).apply { topMargin=dp(10);bottomMargin=dp(10) })
    }
    private fun settingCard()=stack().apply {
        background=shape(fieldColor,16,borderColor)
        setPadding(dp(12),dp(10),dp(12),dp(10))
    }
    private fun settingHeading(title:String,description:String,kind:String):LinearLayout {
        val head=line()
        head.addView(SettingArt(this,kind),LinearLayout.LayoutParams(dp(42),dp(42)).apply { rightMargin=dp(9) })
        head.addView(stack().apply {
            full(label(title,15f,Color.WHITE,true))
            if(description.isNotBlank()){space(3);full(label(description,12f,mutedColor))}
        },LinearLayout.LayoutParams(0,-2,1f))
        return head
    }
    private fun option(root:LinearLayout,title:String,description:String,kind:String):LinearLayout {
        val item=settingCard()
        item.full(settingHeading(title,description,kind))
        root.full(item);root.space(8)
        return item
    }
    private fun addPreset(title:String,description:String,kind:String,index:Int):LinearLayout {
        val outer=stack().apply { background=shape(panelColor,20,borderColor);setPadding(dp(14),dp(5),dp(14),dp(8)) }
        val header=line().apply { minimumHeight=dp(52) }
        val name=label(title,17f,Color.WHITE,true)
        val arrow=label("⌄",22f,mutedColor).apply { gravity=Gravity.CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        header.addView(name,LinearLayout.LayoutParams(0,-2,1f))
        header.addView(arrow,LinearLayout.LayoutParams(dp(32),dp(44)))
        outer.full(header)
        val body=AccordionPanel(this).apply { visibility=View.GONE }
        divider(body);art(body,kind);body.space(6)
        body.full(label(description,13f,mutedColor))
        body.space(10)
        outer.full(body)
        presetCards.add(outer);presetHeads.add(name);presetBodies.add(body);presetArrows.add(arrow)
        clickableCard(outer,20) { choosePreset(index,header) }
        presetStack.full(outer);presetStack.space(8)
        return body
    }
    private fun choosePreset(index:Int,anchor:View) {
        if(selectedPreset==index)return
        sectionMotions[customBody]?.finish()
        if(index==StreamQualityPreset.entries.size)closeSections(customBody)
        if(selectedPreset==StreamQualityPreset.entries.size)rememberCustom()
        selectedPreset=index
        if(index in StreamQualityPreset.entries.indices)applyPreset(StreamQualityPreset.entries[index])
        else {
            resolution.setSelection(prefs.getInt("custom_resolution",resolution.selectedItemPosition).coerceIn(0,StreamResolution.entries.lastIndex))
            fps.setSelection(StreamQualityPreset.normalizeFpsIndex(prefs.getInt("custom_fps",fps.selectedItemPosition)))
            bitrate.progress=prefs.getInt("custom_mbps",bitrate.progress+2).coerceIn(2,50)-2
        }
        refreshSummary()
        renderPresets(anchor)
        save()
    }
    private fun rememberCustom() {
        prefs.edit().putInt("custom_resolution",resolution.selectedItemPosition)
            .putInt("custom_fps",fps.selectedItemPosition).putInt("custom_mbps",bitrate.progress+2).apply()
    }
    private fun renderPresets(anchor:View?=null) {
        presetBodies.forEachIndexed { index,_ ->
            val selected=index==selectedPreset
            presetCards[index].background=shape(panelColor,20,if(selected)accentColor else borderColor)
            presetHeads[index].setTextColor(if(selected)brightAccent else Color.WHITE)
            presetArrows[index].rotation=if(selected)180f else 0f
            // Keep selection visual and local: ViewGroup.setSelected propagates to descendants.
        }
        presetMotion.show(presetBodies,presetBodies.getOrNull(selectedPreset),anchor)
    }
    private fun setupConnectionMethods(parent:LinearLayout) {
        connectionMode=prefs.getInt("connection_method_v2",if(prefs.getInt("connection_method_v1",0)==2)1 else 0).coerceIn(0,1)
        val titles=listOf("WI-FI","ADB USB")
        val kinds=listOf("lan","usb")
        val descriptions=listOf(
            "请将手机和电视连接到同一个 Wi-Fi 网络，或让电视连接手机的热点。使用 RTP / UDP。",
            "通过 USB 线传输画面和游戏声音。请在手机上开启 USB 调试，并在电视上确认信任请求。投屏不需要 Wi-Fi。"
        )
        titles.forEachIndexed { index,title ->
            val card=stack().apply { setPadding(dp(14),dp(5),dp(14),dp(8)) }
            val head=line().apply { minimumHeight=dp(52) }
            head.addView(SettingArt(this,kinds[index]),LinearLayout.LayoutParams(dp(42),dp(42)).apply { rightMargin=dp(9) })
            val name=label(title,17f,Color.WHITE,true)
            head.addView(name,LinearLayout.LayoutParams(0,-2,1f))
            val mark=label("○",22f,mutedColor).apply { gravity=Gravity.CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            head.addView(mark,LinearLayout.LayoutParams(dp(32),dp(44)))
            card.full(head)
            val body=AccordionPanel(this).apply { visibility=View.GONE }
            divider(body);art(body,kinds[index]);body.space(6);body.full(label(descriptions[index],13f,mutedColor));body.space(10)
            card.full(body)
            connectionCards.add(card);connectionNames.add(name);connectionMarks.add(mark);connectionBodies.add(body)
            clickableCard(card,20) {
                if(canChangeConnection() && index!=connectionMode)chooseConnection(index,head)
            }
            parent.full(card);parent.space(8)
        }
        connectionInitialized=true
        prefs.edit().putInt("connection_method_v2",connectionMode).remove("connection_method_v1").remove("wifi_direct").apply()
        renderConnectionMethods()
    }
    private fun canChangeConnection() = !StreamService.running && !StreamService.cleaningUp && !captureRequested && pendingUntil<=SystemClock.elapsedRealtime()
    private fun renderConnectionMethods(anchor:View?=null) {
        connectionCards.forEachIndexed { index,card ->
            val selected=index==connectionMode
            card.background=shape(panelColor,20,if(selected)accentColor else borderColor)
            connectionNames[index].setTextColor(if(selected)brightAccent else Color.WHITE)
            connectionMarks[index].text=if(selected)"✓" else "○"
            connectionMarks[index].setTextColor(if(selected)brightAccent else mutedColor)
            if(Build.VERSION.SDK_INT>=30)card.stateDescription=if(selected)"已选" else "未选"
        }
        connectionMotion.show(connectionBodies,connectionBodies.getOrNull(connectionMode),anchor)
    }
    private fun chooseConnection(index:Int,anchor:View?=null) {
        sectionMotions[appOptions]?.finish()
        if(isUsb && index!=1 && !StreamService.running && !StreamService.cleaningUp) {
            UsbSenderBridge.stream(false);usbLaunchConnection=null
            if(pendingAddress==UsbTunnel.HOST)pendingAddress=null
        }
        connectionMode=index
        prefs.edit().putInt("connection_method_v2",index).remove("connection_method_v1").remove("wifi_direct").apply()
        found.clear()
        renderConnectionMethods(anchor)
        refreshSummary();syncDiscovery();refreshConnection()
    }
    private fun section(parent: LinearLayout, title: String, description: String): LinearLayout {
        val outer = stack().apply {
            background = shape(panelColor,20,borderColor)
            setPadding(dp(16),dp(8),dp(16),dp(10))
        }
        val heading = line()
        val words = stack().apply {
            full(label(title,17f,Color.WHITE,true))
            space(3);full(label(description,12f,mutedColor))
        }
        heading.addView(words,LinearLayout.LayoutParams(0,-2,1f))
        val body = AccordionPanel(this).apply { visibility=View.GONE }
        val arrow=ImageView(this).apply {
            setImageResource(com.udprdp.common.R.drawable.ui_chevron)
            setColorFilter(Color.WHITE)
            scaleType=ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12),dp(12),dp(12),dp(12))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        heading.addView(arrow,LinearLayout.LayoutParams(dp(48),dp(48)))
        val entry=Section(body,arrow)
        if(Build.VERSION.SDK_INT>=30)outer.stateDescription="折叠"
        sections.getOrPut(parent){mutableListOf()}.add(entry)
        clickableCard(outer,20) { toggleSection(parent,entry,heading) }
        outer.full(heading)
        body.space(10)
        outer.full(body)
        parent.full(outer);parent.space(12)
        return body
    }
    private fun setSectionArrow(entry:Section,open:Boolean,animate:Boolean) {
        val rotation=if(open)180f else 0f
        entry.arrow.animate().cancel()
        if(animate && ValueAnimator.areAnimatorsEnabled() && entry.arrow.rotation!=rotation)
            entry.arrow.animate().rotation(rotation).setDuration(220L).start()
        else entry.arrow.rotation=rotation
        // Accordion state is independent of Android's inherited selected state.
        entry.open=open
        if(Build.VERSION.SDK_INT>=30)(entry.body.parent as? View)?.stateDescription=if(open)"展开" else "折叠"
    }
    private fun toggleSection(parent:LinearLayout,entry:Section,anchor:View) {
        // Finish a preset expansion before changing its nested content height.
        presetMotion.finish();connectionMotion.finish()
        val group=sections[parent] ?: return
        val motion=sectionMotions.getOrPut(parent){AccordionMotion()}
        val next=if(entry.open)null else entry.body
        group.forEach { setSectionArrow(it,it.body===next,true) }
        motion.show(group.map{it.body},next,anchor)
    }
    private fun closeSections(parent:LinearLayout) {
        val group=sections[parent] ?: return
        group.forEach { setSectionArrow(it,false,false) }
        sectionMotions[parent]?.finish()
        group.forEach { it.body.visibility=View.GONE }
    }
    private fun registerCustomSetting(root:LinearLayout,control:View,setting:CustomSetting) {
        if(::customBody.isInitialized && sections[customBody]?.any { it.body===root }==true)
            customSettings[control]=setting
    }
    private fun effective(control:View,value:Int):Int =
        ManualTuning.forPreset(selectedPreset==StreamQualityPreset.entries.size,value,customSettings.getValue(control).defaultValue())
    private fun effective(control:Spinner):Int=effective(control,control.selectedItemPosition)
    private fun effective(control:Switch):Boolean=effective(control,if(control.isChecked)1 else 0)!=0
    private fun selectedFps():Int=StreamQualityPreset.streamFps.getOrElse(fps.selectedItemPosition){60}
    private fun defaultBitrate():Int=StreamQualityPreset.forResolution(
        StreamResolution.entries.getOrElse(resolution.selectedItemPosition){StreamResolution.FULL_HD}).mbps
    private fun tuningSlider(root:LinearLayout,title:String,kind:String,id:String,values:List<Int>,initial:Int=0,
        format:(Int)->String,description:String,resetValue:()->Int={ManualTuning.AUTO},
        stepReference:()->Int={values.first { it>0 }},changed:()->Unit={},
        manualEnabled:()->Boolean={true},estimatedDefault:Boolean=false):SeekBar {
        // All six numerical settings use the same framed card as other settings.
        val card=settingCard()
        val heading=line()
        val symbol=when(kind) {
            "speed" -> R.drawable.tuning_gauge
            "network" -> R.drawable.tuning_network
            "frames" -> R.drawable.tuning_frames
            "audio" -> R.drawable.tuning_audio
            else -> R.drawable.tuning_chip
        }
        heading.addView(ImageView(this).apply {
            setImageResource(symbol);setColorFilter(brightAccent)
            scaleType=ImageView.ScaleType.CENTER_INSIDE
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(24),dp(24)).apply { rightMargin=dp(8) })
        heading.addView(label(title,15f,Color.WHITE,true),LinearLayout.LayoutParams(0,-2,1f))
        val value=label("",20f,brightAccent,true).apply { gravity=Gravity.CENTER }
        val automatic=ManualTuning.AUTO in values
        val numericValues=values.filter { it!=ManualTuning.AUTO }
        var shownValues=numericValues
        var requested=prefs.getInt(id,initial).takeIf { it in values } ?: initial
        var updating=false
        val control=SeekBar(this).apply {
            max=shownValues.lastIndex
            keyProgressIncrement=1
            contentDescription=title
        }
        fun refreshValue() {
            if(updating)return
            val enabled=manualEnabled()
            val auto=automatic && (requested==ManualTuning.AUTO || !enabled)
            val reference=if(auto)stepReference() else requested
            // The 30 FPS encoder mode is automatic-only. Its nominal default
            // may be below the 60 FPS manual range; display it without allowing
            // an unsupported manual override.
            shownValues=if(!enabled && reference<numericValues.first())
                (reference..numericValues.last()).toList() else numericValues
            val display=ManualTuning.displayedValue(requested,reference,enabled)
            val position=shownValues.indexOf(display).coerceAtLeast(0)
            updating=true
            if(control.max!=shownValues.lastIndex)control.max=shownValues.lastIndex
            if(control.progress!=position)control.progress=position
            control.isEnabled=enabled
            value.text=if(auto)"自动 · "+(if(estimatedDefault)"≈" else "")+format(display) else format(display)
            if(Build.VERSION.SDK_INT>=30)control.stateDescription=value.text
            updating=false
        }
        fun setValue(next:Int) {
            if(next !in values)return
            requested=next
            prefs.edit().putInt(id,next).apply()
            refreshValue()
            changed()
        }
        control.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s:SeekBar,p:Int,fromUser:Boolean) {
                if(updating)return
                if(fromUser || !automatic) {
                    requested=shownValues[p]
                    if(fromUser)prefs.edit().putInt(id,requested).apply()
                    value.text=format(requested)
                    if(Build.VERSION.SDK_INT>=30)control.stateDescription=value.text
                    changed()
                }
            }
            override fun onStartTrackingTouch(s:SeekBar) {}
            override fun onStopTrackingTouch(s:SeekBar) {}
        })
        val controlOutline=Color.rgb(80,89,84)
        fun icon(icon:Int,description:String,reset:Boolean=false,action:()->Unit)=Ui.iconButton(this,icon,description,action).apply {
            setPadding(dp(10),dp(10),dp(10),dp(10))
            setColorFilter(if(reset)brightAccent else mutedColor)
            background=if(reset)shape(Color.rgb(42,56,48),24) else shape(Color.TRANSPARENT,24,controlOutline)
            foreground=pressOverlay(24)
        }
        val setting=CustomSetting(resetValue,::setValue)
        registerCustomSetting(root,control,setting)
        val reset=icon(com.udprdp.common.R.drawable.ui_refresh,"重置："+title,reset=true,action=setting::reset)
        heading.addView(reset,LinearLayout.LayoutParams(dp(38),dp(38)).apply { leftMargin=dp(6) })
        card.full(heading)
        card.space(6);card.full(value);card.space(6)
        val adjustments=line()
        val minus=icon(com.udprdp.common.R.drawable.ui_chevron,"减小："+title) {
            setValue(ManualTuning.stepValue(numericValues,requested,stepReference(),-1))
        }.apply { rotation=90f }
        val plus=icon(com.udprdp.common.R.drawable.ui_chevron,"增大："+title) {
            setValue(ManualTuning.stepValue(numericValues,requested,stepReference(),1))
        }.apply { rotation=-90f }

        // Keep the native SeekBar (touch, keyboard, accessibility and existing
        // progress listener), replacing only its track and thumb drawables.
        val track=LayerDrawable(arrayOf(
            shape(Color.rgb(52,63,57),2),
            ClipDrawable(shape(Color.rgb(239,243,240),2),Gravity.START,ClipDrawable.HORIZONTAL)
        )).apply {
            setId(0,android.R.id.background)
            setId(1,android.R.id.progress)
            for(index in 0..1) {
                setLayerHeight(index,dp(4))
                setLayerGravity(index,Gravity.FILL_HORIZONTAL or Gravity.CENTER_VERTICAL)
            }
        }
        fun knob(outline:Int)=GradientDrawable().apply {
            shape=GradientDrawable.OVAL
            setColor(Color.BLACK);setSize(dp(22),dp(22));setStroke(dp(1),outline)
        }
        control.apply {
            background=null
            progressTintList=null;progressBackgroundTintList=null
            secondaryProgressTintList=null;thumbTintList=null
            progressDrawable=track
            thumb=StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed),knob(brightAccent))
                addState(intArrayOf(android.R.attr.state_focused),knob(brightAccent))
                addState(intArrayOf(),knob(controlOutline))
            }
            thumbOffset=dp(11);splitTrack=false
            setPadding(dp(12),0,dp(12),0)
        }
        adjustments.addView(minus,LinearLayout.LayoutParams(dp(44),dp(44)))
        adjustments.addView(control,LinearLayout.LayoutParams(0,dp(44),1f).apply { leftMargin=dp(3);rightMargin=dp(3) })
        adjustments.addView(plus,LinearLayout.LayoutParams(dp(44),dp(44)))
        card.full(adjustments)
        card.space(8);card.full(label(description,12f,mutedColor))
        card.foreground=pressOverlay(16);mirrorControlPress(card,control)
        root.full(card);root.space(8)
        val refresh:()->Unit={
            refreshValue()
            val enabled=manualEnabled()
            minus.isEnabled=enabled;plus.isEnabled=enabled
            minus.alpha=if(enabled)1f else .4f;plus.alpha=minus.alpha
        }
        if(automatic)tuningBindings[control]=TuningBinding(
            { if(manualEnabled())requested else ManualTuning.AUTO },refresh)
        refresh()
        return control
    }
    private fun customTuning(control:SeekBar):Int =
        ManualTuning.forPreset(selectedPreset==StreamQualityPreset.entries.size,tuningBindings.getValue(control).requested())
    private fun customTuning(control:Switch):Int =
        ManualTuning.forPreset(selectedPreset==StreamQualityPreset.entries.size,if(control.isChecked)ManualTuning.AUTO else ManualTuning.OFF)

    private fun spinner(root: LinearLayout, title: String, values: List<String>, id: String, default: Int = 0): Spinner {
        val meta=settingInfo(id)
        val item=option(root,title,meta.first,meta.second)
        val field = Spinner(this).apply spinnerField@{
            adapter = object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_spinner_item, values) {
                override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View =
                    label(getItem(position).orEmpty(),15f).apply {
                        gravity=Gravity.CENTER_VERTICAL;minHeight=dp(48)
                    }
                override fun getDropDownView(position:Int,convertView:View?,parent:android.view.ViewGroup):View =
                    label(getItem(position).orEmpty(),15f,if(position==this@spinnerField.selectedItemPosition) accentColor else Color.WHITE).apply {
                        gravity=Gravity.CENTER_VERTICAL;minHeight=dp(52)
                        setPadding(dp(16),dp(9),dp(16),dp(9))
                        background=Ui.itemBackground(this@MainActivity,position==this@spinnerField.selectedItemPosition)
                    }
            }
            backgroundTintList=ColorStateList.valueOf(mutedColor)
            setPopupBackgroundDrawable(shape(Ui.panel,16,borderColor))
            setPadding(dp(10),0,dp(8),0)
            if (values.isNotEmpty()) setSelection(prefs.getInt(id, default).coerceIn(0, values.lastIndex))
            minimumHeight = dp(48)
            contentDescription = title
        }
        item.full(field)
        clickableCard(item,16) { if(field.isEnabled)field.performClick() }
        mirrorControlPress(item,field)
        field.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                refreshSummary()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) { refreshSummary() }
        }
        registerCustomSetting(root,field,CustomSetting({ default.coerceIn(0,values.lastIndex.coerceAtLeast(0)) }) {
            if(values.isNotEmpty())field.setSelection(it)
        })
        return field
    }
    private fun switchShape(color:Int,w:Int,h:Int):GradientDrawable = GradientDrawable().apply {
        setColor(color);setSize(dp(w),dp(h));cornerRadius=dp(h).toFloat()
    }
    private fun toggle(root: LinearLayout, title: String, id: String, default: Boolean, manualMode:Boolean=false):Switch {
        val meta=settingInfo(id)
        val item=settingCard()
        val row=settingHeading(title,if(manualMode)"" else meta.first,meta.second)
        val control=Switch(this).apply {
            contentDescription=title
            minHeight=dp(48)
            isChecked=if(manualMode)ManualTuning.switchMode(prefs.getInt(id,if(default)ManualTuning.AUTO else ManualTuning.OFF))!=ManualTuning.OFF else prefs.getBoolean(id,default)
            switchMinWidth=dp(52)
            splitTrack=false
            thumbTintList=null;trackTintList=null
            thumbDrawable=StateListDrawable().apply {
                addState(intArrayOf(-android.R.attr.state_enabled),InsetDrawable(switchShape(mutedColor,22,22),dp(2)))
                addState(intArrayOf(),InsetDrawable(switchShape(Color.WHITE,22,22),dp(2)))
            }
            trackDrawable=StateListDrawable().apply {
                addState(intArrayOf(-android.R.attr.state_enabled),switchShape(borderColor,52,28))
                addState(intArrayOf(android.R.attr.state_checked),switchShape(accentColor,52,28))
                addState(intArrayOf(),switchShape(Color.rgb(68,76,72),52,28))
            }
        }
        if(manualMode)control.setOnCheckedChangeListener { _,checked ->
            prefs.edit().putInt(id,if(checked)ManualTuning.AUTO else ManualTuning.OFF).apply()
        }
        row.addView(control,LinearLayout.LayoutParams(-2,-2).apply { leftMargin=dp(8) })
        clickableCard(item,16) { if(control.isEnabled)control.performClick() }
        mirrorControlPress(item,control)
        item.full(row)
        if(manualMode && meta.first.isNotBlank()) {
            item.space(3);item.full(label(meta.first,12f,mutedColor))
        }
        if(id in setOf("fit_display_resolution_v1","transmit_audio","tv_overlay","save_report")) {
            divider(item);art(item,meta.second,86)
            val note=when(id) {
                "transmit_audio" -> "游戏声音会随画面一起传输，手机音量不会自动变化。"
                "tv_overlay" -> "指标可帮助你评估画面流的稳定性。"
                else -> "报告可帮助排查延迟和故障的原因。"
            }
            if(id!="fit_display_resolution_v1")item.full(label(note,12f,mutedColor).apply { gravity=Gravity.CENTER })
        }
        root.full(item);root.space(8)
        registerCustomSetting(root,control,CustomSetting({ if(default)1 else 0 }) { control.isChecked=it!=0 })
        return control
    }
    private fun settingInfo(id:String):Pair<String,String> = when(id) {
        "codec" -> "硬件视频编码。在设备支持的情况下，相同码率下 HEVC 效率更高。" to "chip"
        "resolution" -> "画面尺寸，不拉伸，也不会放大到超过原生分辨率。" to "quality"
        "fps" -> "目标帧率；实际帧率取决于信号源。" to "speed"
        "bitrate" -> "编码器的目标码率固定为所选值。UDP 会调整丢包保护和发送节奏，不会降低码率。" to "network"
        "mode" -> "CBR 维持所选目标，VBR 根据画面复杂度调整数据量。网络拥塞时目标不会自动降低。" to "network"
        "key_interval_v4" -> "用于恢复画面的关键帧间隔。" to "frames"
        "low" -> "请求硬件编码器的最低延迟模式。" to "speed"
        "noB" -> "在编码器支持时取消 B 帧重排序。" to "frames"
        "realtime" -> "请求较高的编码优先级。" to "chip"
        "encoder_headroom_v71" -> "在支持时请求编码器性能余量，可能增加发热。" to "chip"
        "async_encoder_v70" -> "通过回调获取编码完成的帧；出错时使用普通模式。" to "chip"
        "tv_low" -> "请求硬件解码器的最低延迟。" to "speed"
        "tv_surface" -> "直接输出到 SurfaceView；关闭时使用 TextureView。" to "quality"
        "tv_balanced" -> "在电视上自适应平滑帧的显示。" to "frames"
        "custom_vendor_latency" -> "在支持 Low Latency 时启用 Qualcomm 优化。开启——延迟更低；关闭——兼容性可能更好，但有卡顿风险。" to "chip"
        "custom_tv_phase" -> "将帧对齐到屏幕的刷新相位。开启——显示更平稳；关闭——延迟可能更低，但有抖动风险。Pacer 保持启用。" to "frames"
        "tv_wifi_high" -> "适用于 Android 14 以下电视的实验选项。默认关闭；可能降低流畅度。标准预设使用 Low Latency。" to "network"
        "transmit_audio" -> "将游戏内部声音传输到电视。" to "audio"
        "transport_v4" -> "RTP / UDP 为普通模式；TCP 仅用于诊断。" to "network"
        "video_qos" -> "如果网络识别该标记，则请求 AF41 网络标记。" to "network"
        "tv_overlay" -> "显示 FPS、延迟和投屏状态。" to "stats"
        "save_report" -> "会话结束后将诊断报告保存到 Download。" to "report"
        "fit_display_resolution_v1" -> "将屏幕调整为 16:9 并匹配所选画质。" to "screen"
        else -> "" to "chip"
    }
    // Each page has a normal scrolling column and a fixed, fading header above it.
    private fun scrolling(parent: FrameLayout): LinearLayout {
        val body=stack().apply {
            gravity=Gravity.TOP
            setPadding(dp(18),dp(8),dp(18),dp(20))
        }
        val column=stack()
        val scroll=ElasticScrollView(this).apply {
            isFillViewport=true
            clipToPadding=false
            overScrollMode=View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled=false
            addView(body,FrameLayout.LayoutParams(-1,-2))
        }
        column.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        parent.addView(column,FrameLayout.LayoutParams(-1,-1))
        return body
    }

    // The top and bottom chrome share one translucent palette; only the fade direction changes.
    private fun panelScrim(bottom:Boolean=false)=GradientDrawable().apply {
        orientation=if(bottom)GradientDrawable.Orientation.BOTTOM_TOP else GradientDrawable.Orientation.TOP_BOTTOM
        setColors(intArrayOf(Color.argb(144,8,11,10),Color.argb(128,8,11,10),Color.argb(96,8,11,10),Color.argb(0,8,11,10)),
            floatArrayOf(0f,0.42f,0.74f,1f))
    }
    private fun header(parent:FrameLayout,body:LinearLayout,title:String,subtitle:String,buttonText:String,callback:()->Unit) {
        val scroll=body.parent as ElasticScrollView
        // One translucent scrim covers status icons, title and the fading lower edge.
        val overlay=stack().apply { background=panelScrim() }
        val bar=line().apply {
            setPadding(dp(18),statusInset+dp(12),dp(18),dp(12))
        }
        headerBars.add(bar)
        fun headerButton(icon:Int,description:String)=Ui.iconButton(this,icon,description,callback)
        if(buttonText!="⚙") {
            bar.addView(headerButton(com.udprdp.common.R.drawable.ui_back,"返回"),
                LinearLayout.LayoutParams(dp(48),dp(48)).apply { rightMargin=dp(12) })
        }
        val titles=stack().apply {
            full(label(title,25f,Color.WHITE,true))
            if(subtitle.isNotBlank()) { space(3);full(label(subtitle,12f,mutedColor)) }
        }
        bar.addView(titles,LinearLayout.LayoutParams(0,-2,1f))
        if(buttonText=="⚙")bar.addView(
            headerButton(com.udprdp.common.R.drawable.ui_settings,"设置"),
            LinearLayout.LayoutParams(dp(48),dp(48)))
        overlay.full(bar)
        overlay.space(24)
        parent.addView(overlay,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        // Measure the actual header (including font scaling), never hide the first card.
        overlay.addOnLayoutChangeListener { _,_,top,_,bottom,_,_,_,_ ->
            val inset=bottom-top
            if(scroll.paddingTop!=inset)scroll.setPadding(0,inset,0,scroll.paddingBottom)
        }
    }

    private fun showAboutDialog() {
        if(isFinishing || isDestroyed || aboutDialog?.isShowing==true)return
        val dialog=Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        fun openLink(url:String) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this,"未找到可打开链接的应用",Toast.LENGTH_SHORT).show()
            }
        }
        val content=stack().apply {
            background=shape(Ui.panel,24,borderColor)
            elevation=dp(18).toFloat()
            setPadding(dp(20),dp(19),dp(20),dp(20))
            full(label("关于",22f,Color.WHITE,true))
            space(12)
            full(label("版本 " + Ui.version(this@MainActivity),14f,mutedColor))
            space(12)
            full(label("由 josywtf 开发",15f,Color.WHITE,true))
            space(14)
            full(line().apply {
                addView(button("4PDA") { openLink("https://4pda.to/forum/index.php?showuser=11268484") },
                    LinearLayout.LayoutParams(0,-2,1f).apply { rightMargin=dp(4) })
                addView(button("GitHub") { openLink("https://github.com/josywtf-gif/UDP-RTP") },
                    LinearLayout.LayoutParams(0,-2,1f).apply { leftMargin=dp(4) })
            })
            space(8)
            full(button("Telegram") { openLink("http://t.me/josywtf") })
            space(12)
            full(button("关闭",true) { dialog.dismiss() })
        }
        // Keep space around the card for a soft elevation shadow, even on small displays.
        val scroll=ScrollView(this).apply {
            clipChildren=false
            clipToPadding=false
            isVerticalScrollBarEnabled=false
            setPadding(dp(24),dp(24),dp(24),dp(24))
            addView(content,FrameLayout.LayoutParams(-1,-2))
        }
        dialog.setContentView(scroll)
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnDismissListener { if(aboutDialog===dialog)aboutDialog=null }
        aboutDialog=dialog
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.42f)
            setLayout(minOf(dp(440),this@MainActivity.window.decorView.width.takeIf { it>0 }
                ?: resources.displayMetrics.widthPixels),WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updater = Updater(this, AppModeNavigation.APK_ASSET)
        migrateQualitySettings()
        // Old 90/120 FPS selection indices map to 60 FPS, including saved Custom.
        prefs.edit().putInt("fps",StreamQualityPreset.normalizeFpsIndex(prefs.getInt("fps",1)))
            .apply { if(prefs.contains("custom_fps"))putInt("custom_fps",StreamQualityPreset.normalizeFpsIndex(prefs.getInt("custom_fps",1))) }.apply()
        if(prefs.contains("console_mode_v1")) {
            prefs.edit().apply {
                if(!prefs.contains("fit_display_resolution_v1"))
                    putBoolean("fit_display_resolution_v1",prefs.getBoolean("console_mode_v1",false))
                remove("console_mode_v1")
            }.apply()
        }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // Center the entire page on wider phone/tablet windows without stretching cards.
        screen = object : LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
                val available=(View.MeasureSpec.getSize(widthMeasureSpec)-paddingLeft-paddingRight).coerceAtLeast(0)
                val pageWidth=minOf(available,dp(600))
                for(index in 0 until childCount) getChildAt(index).layoutParams.width=pageWidth
                super.onMeasure(widthMeasureSpec,heightMeasureSpec)
            }
        }.apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER_HORIZONTAL
            background=ambient
            isFocusableInTouchMode = true
        }
        // Edge-to-edge: the same background and scrim are visible behind the status bar.
        @Suppress("DEPRECATION")
        window.statusBarColor=Color.TRANSPARENT
        window.isStatusBarContrastEnforced=false
        if(Build.VERSION.SDK_INT>=30)window.setDecorFitsSystemWindows(false)
        else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }
        screen.setOnApplyWindowInsetsListener { view,insets ->
            val left:Int;val top:Int;val right:Int;val bottom:Int
            if(Build.VERSION.SDK_INT>=30) {
                val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime=insets.getInsets(WindowInsets.Type.ime())
                left=bars.left;top=bars.top;right=bars.right;bottom=maxOf(bars.bottom,ime.bottom)
            } else {
                @Suppress("DEPRECATION")
                left=insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                top=insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                right=insets.systemWindowInsetRight
                // The legacy window already fits the navigation bar.
                bottom=0
            }
            if(view.paddingLeft!=left || view.paddingTop!=0 || view.paddingRight!=right || view.paddingBottom!=bottom)
                view.setPadding(left,0,right,bottom)
            if(statusInset!=top) {
                statusInset=top
                headerBars.forEach { it.setPadding(dp(18),top+dp(12),dp(18),dp(12)) }
            }
            insets
        }
        home = FrameLayout(this)
        screen.addView(home, LinearLayout.LayoutParams(-1, -1))
        appSettings = FrameLayout(this).apply { visibility = View.GONE }
        screen.addView(appSettings, LinearLayout.LayoutParams(-1, -1))

        val main = scrolling(home)
        header(home,main,"UDP-RDP","本地屏幕投屏","⚙") { showPage(2) }
        val connection = card(main, "连接")
        connectionTitle = label("正在搜索电视…",16f,accentColor,true)
        val stateRow=line()
        searchProgress=ProgressBar(this).apply { isIndeterminate=true;indeterminateTintList=ColorStateList.valueOf(accentColor) }
        stateRow.addView(searchProgress,LinearLayout.LayoutParams(dp(22),dp(22)).apply { rightMargin=dp(10) })
        stateRow.addView(connectionTitle,LinearLayout.LayoutParams(0,-2,1f))
        connection.full(stateRow);connection.space(5)
        status=label("请在同一网络中的电视上打开 UDP-RDP。",13f,mutedColor)
        connection.full(status)
        devices=stack()
        connection.full(devices)
        main.full(label("预设",19f,Color.WHITE,true))
        main.space(10)
        presetStack=stack()
        main.full(presetStack)
        val descriptions=listOf("画面流负载更低——适合节奏快的游戏。", "画面清晰，帧率高。", "细节最丰富：原生分辨率，适配分辨率时最高 2560×1440。")
        val kinds=listOf("speed","balance","quality")
        StreamQualityPreset.entries.forEachIndexed { index,preset ->
            val detail=addPreset(preset.label,descriptions[index],kinds[index],index)
            val values=line()
            listOf(if(preset.resolution==StreamResolution.NATIVE)"原生" else preset.resolution.label,preset.fps.toString()+" FPS",preset.mbps.toString()+" Mbps").forEachIndexed { i,value ->
                val chip=label(value,13f,Color.WHITE,true).apply {
                    gravity=Gravity.CENTER; background=shape(fieldColor,12);setPadding(dp(5),dp(10),dp(5),dp(10))
                }
                if(preset==StreamQualityPreset.QUALITY && i==0)qualityResolutionLabel=chip
                values.addView(chip,LinearLayout.LayoutParams(0,-2,1f).apply { if(i>0)leftMargin=dp(6) })
            }
            detail.full(values);detail.space(6)
        }
        customBody=addPreset("自定义","手动调整画质、编码器和播放。","custom",StreamQualityPreset.entries.size)
        customSummary=label("",13f,brightAccent,true)
        customBody.full(customSummary);customBody.space(8)
        val options=customBody
        settingsNotice = label("", 12f, mutedColor)
        options.full(settingsNotice)
        options.space(10)
        val video = section(options, "画面质量", "编码器、分辨率、FPS 和码率")
        codec = spinner(video, "硬件编码器", supported.map { if (it == "video/avc") "H.264 / AVC" else "H.265 / HEVC" }, "codec")
        resolution = spinner(video, "分辨率", StreamResolution.entries.map{it.label}, "resolution", 1)
        fps = spinner(video, "帧率", StreamQualityPreset.streamFps.map{it.toString()}, "fps", 1)
        bitrate=tuningSlider(video,"目标码率","network","bitrate_v3",(2..50).toList(),initial=defaultBitrate(),
            format={ "$it Mbps" },description=settingInfo("bitrate").first,
            resetValue=::defaultBitrate,stepReference=::defaultBitrate,changed=::refreshSummary)
        mode = spinner(video, "码率模式", listOf("CBR", "VBR"), "mode")

        val latency = section(options, "延迟与编码器", "性能与关键帧")
        key = spinner(latency, "关键帧间隔", listOf("0.5 秒", "1 秒", "2 秒", "5 秒", "10 秒（游戏）", "20 秒", "30 秒", "60 秒"), "key_interval_v4", 4)
        low = toggle(latency, "低延迟模式（Low Latency）", "low", true)
        noB = toggle(latency, "禁用 B 帧", "noB", true)
        realtime = toggle(latency, "实时优先", "realtime", true)
        asyncEncoder = toggle(latency, "异步编码器（自动回退）", "async_encoder_v70", true)

        val receiver = section(options, "电视播放", "解码器与输出")
        tvLow = toggle(receiver, "解码器低延迟", "tv_low", true)
        tvSurface = toggle(receiver, "SurfaceView（关闭时用 TextureView）", "tv_surface", true)
        tvBalanced = toggle(receiver, "帧自适应平滑", "tv_balanced", true)
        // Preserve the effective old preference: either old switch could disable audio.
        if(!prefs.contains("transmit_audio")) {
            prefs.edit().putBoolean("transmit_audio",prefs.getBoolean("audio",true) && !prefs.getBoolean("tv_mute",false))
                .remove("audio").remove("tv_mute").apply()
        }
        appOptions = scrolling(appSettings)
        header(appSettings,appOptions,"设置","","返回") { showPage(0) }
        // A single compact, focusable settings row; no nested button or extra scroll target.
        val roleCard=line().apply {
            background=shape(panelColor,20,borderColor)
            setPadding(dp(16),dp(8),dp(16),dp(10))
            addView(stack().apply {
                full(label("工作模式",17f,Color.WHITE,true))
                space(3);full(label("发送端 · 切换模式",12f,mutedColor))
            },LinearLayout.LayoutParams(0,-2,1f))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(com.udprdp.common.R.drawable.ui_chevron)
                setColorFilter(Color.WHITE);rotation=-90f
                scaleType=ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(12),dp(12),dp(12),dp(12))
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },LinearLayout.LayoutParams(dp(48),dp(48)))
        }
        clickableCard(roleCard,20) {
            AppModeNavigation.confirmSwitch(this,AppMode.RECEIVE,
                canSwitch={canChangeConnection() && fitPermissionStage==0},
                beforeSwitch={discoveryStarted=false;syncDiscovery();save()})
        }
        appOptions.full(roleCard);appOptions.space(12)
        setupConnectionMethods(section(appOptions,"连接方式","局域网、直连或 USB"))
        val playback=section(appOptions,"投屏","手机声音与屏幕")
        transmitAudio=toggle(playback,"传输声音","transmit_audio",true)
        transmitAudio.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("transmit_audio",checked).apply()
            if(StreamService.running) {
                if(checked && checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),12)
                else startService(Intent(this,StreamService::class.java).setAction(StreamService.AUDIO).putExtra("audio",checked))
            }
        }

        val network = section(options,"网络","传输方式与 Wi-Fi 优先级")
        val diagnostic = section(appOptions, "诊断", "指标与报告")
        // Do not carry an old XOR or forced Smooth preference into the new engine.
        transport = spinner(network, "诊断用传输方式", listOf("自适应 RTP / UDP（普通模式）", "TCP（测试）"), "transport_v4")
        videoQos = toggle(network, "Wi-Fi 优先级 AF41（实验性）", "video_qos", false)
        val experimental=section(options,"实验性","细调编码器、帧、网络和声音")
        tvWifi=toggle(experimental,"Wi-Fi High Performance","tv_wifi_high",false)
        tvWifi.setOnCheckedChangeListener { _,checked -> prefs.edit().putBoolean("tv_wifi_high",checked).apply() }
        val rateValues=listOf(ManualTuning.AUTO)+ManualTuning.rates
        fun rateLabel(value:Int)="$value FPS"
        val previousRate=if(prefs.getBoolean("encoder_headroom_v71",false))120 else 0
        encoderCap=tuningSlider(experimental,"Encoder FPS CAP","speed","custom_encoder_cap",rateValues,format=::rateLabel,
            description="编码器输入端的 FPS 上限。调高——为流畅度留出余量，但负载更大；调低——可能丢帧。仅 60 FPS 画面流可手动调整。",
            stepReference={ VideoMode("",0,0,selectedFps()).encoderMaxFps.toInt() },
            manualEnabled={selectedFps()==60},estimatedDefault=true)
        encoderRate=tuningSlider(experimental,"Operating Rate","chip","custom_encoder_rate",rateValues,initial=previousRate,format=::rateLabel,
            description="编码器的速度余量，并非画面流的 FPS。调高——延迟可能更低，但发热更大。仅当编码器支持且画面流为 60 FPS 时可手动调整。",
            stepReference={ ManualTuning.preferredOperatingRate(selectedFps(),false,low.isChecked && (isUsb || (realtime.isChecked && transport.selectedItemPosition==0))) },
            manualEnabled={selectedFps()==60},estimatedDefault=true)
        if(!prefs.contains("custom_encoder_rate") && previousRate!=0)prefs.edit().putInt("custom_encoder_rate",previousRate).apply()
        prefs.edit().remove("encoder_headroom_v71").apply()
        vendorLatency=toggle(experimental,"Vendor Low Latency","custom_vendor_latency",true,manualMode=true)
        // Removed manual QP: discard obsolete overrides, retain the original automatic codec policy.
        prefs.edit().remove("custom_encoder_qp").remove("qp_guard_v3").apply()

        val deltaRates=listOf(ManualTuning.AUTO)+ManualTuning.deltaPacingRates
        val deltaEnabled={ !isUsb && transport.selectedItemPosition==0 }
        normalDeltaPacing=tuningSlider(experimental,"普通 P 帧发送","network","custom_normal_delta_mbps",deltaRates,
            format={ "$it Mbps" },description="小于 128 KiB 的帧的 RTP 目标速度。调高——发送更快，但可能出现网络丢包。过载时使用自动值。",
            stepReference={ ManualTuning.deltaPacingReference(bitrate.progress+2,false) },manualEnabled=deltaEnabled,estimatedDefault=true)
        largeDeltaPacing=tuningSlider(experimental,"大 P 帧发送","network","custom_large_delta_mbps",deltaRates,
            format={ "$it Mbps" },description="128 KiB 及以上帧的 RTP 目标速度。调高——队列更短，但可能丢包。网络与截止时间会限制速度。",
            stepReference={ ManualTuning.deltaPacingReference(bitrate.progress+2,true) },manualEnabled=deltaEnabled,estimatedDefault=true)

        tvPacerWait=tuningSlider(experimental,"Frame Pacer 等待","speed","custom_tv_pacer_wait_ms",(0..FramePacer.MAX_WAIT_MS).toList(),
            format={ "$it ms" },
            description="Pacer 的等待上限。调小——延迟更低，但可能抖动；调大——为流畅度留余量。上限取决于 FPS 和帧的年龄。",
            stepReference={ FramePacer.resolveWaitMs(0,selectedFps(),tvLow.isChecked && !tvBalanced.isChecked) })
        tvPhase=toggle(experimental,"Frame Pacer · VSync","custom_tv_phase",true,manualMode=true)
        audioTarget=tuningSlider(experimental,"音频缓冲目标","audio","custom_audio_target",listOf(0)+ManualTuning.audioTargets,
            format={ "$it ms" },
            description="音频缓冲区的最小目标。调小——延迟更低，但可能爆音；调大——声音更稳定。会结合 AudioTrack 在最多 40 ms 内自适应。",stepReference={AudioPlayoutBudget.MIN_TARGET/48})
        // Automatic marker follows the selected mode and relevant switches.
        listOf(low,realtime,tvLow,tvBalanced).forEach { control ->
            control.setOnCheckedChangeListener { _,_ -> refreshSummary() }
        }
        options.addView(button("重置设置") {
            if(!canChangeConnection() || fitPermissionStage!=0) {
                Toast.makeText(this,"请先结束投屏",Toast.LENGTH_SHORT).show()
            } else AlertDialog.Builder(this)
                .setTitle("重置自定义参数？")
                .setMessage("此菜单中的所有参数都将恢复默认值，通用设置和连接方式会保留。")
                .setNegativeButton("取消",null)
                .setPositiveButton("重置") { _,_ ->
                    if(canChangeConnection() && fitPermissionStage==0 && selectedPreset==StreamQualityPreset.entries.size) {
                        customSettings.values.forEach { it.reset() }
                        refreshSummary()
                        save()
                    }
                }.show()
        }.apply {
            textSize=12f
            minHeight=dp(44);minimumHeight=dp(44)
            setPadding(dp(16),dp(6),dp(16),dp(6))
        },LinearLayout.LayoutParams(-2,dp(44)).apply { gravity=Gravity.CENTER_HORIZONTAL })
        tvOverlay = toggle(diagnostic, "在电视上显示指标", "tv_overlay", true)
        saveReport = toggle(diagnostic, "将报告保存到 Download", "save_report", true)
        val advice=settingCard()
        advice.full(label("为了稳定运行，建议：",15f,Color.WHITE,true))
        advice.space(5)
        advice.full(label("• 在电视上关闭 Miracast / 无线显示（设置 → 应用 → 强制停止，如可用）。\n\n• 以 60 FPS 投屏前，请在手机屏幕设置中将刷新率设为 60 Hz。\n\n• 如可用，请将 UDP-RDP 加入手机和电视的电池优化白名单。",12f,mutedColor))
        appOptions.full(advice);appOptions.space(12)
        fitDisplay = toggle(playback, "适配分辨率", "fit_display_resolution_v1", false)
        fitDisplay.isEnabled=Build.VERSION.SDK_INT>=35
        playback.full(label("Android 15+ · 需要 Shizuku。停止后会恢复原始分辨率和 DPI。",12f,mutedColor))
        prefs.edit().remove("fit_display_refresh_v1").remove("limit_display_60hz_v1").apply()
        Shizuku.addRequestPermissionResultListener(screenPermissionListener)
        fitDisplay.setOnCheckedChangeListener { _, checked ->
            if(!changingFitDisplay) {
                if(checked)requestFitPermission()
                else setFitPreference(false)
            }
        }
        if(fitDisplay.isChecked && !DisplayPowerController.authorized() && !StreamService.running)
            setFitPreference(false)
        val footer=stack().apply {
            background=panelScrim(bottom=true)
            setPadding(dp(18),dp(8),dp(18),dp(16))
        }
        footer.full(button("关于") { showAboutDialog() })
        footer.space(8)
        footer.full(button("检查更新",true) { updater.check() })
        // Keep the footer in the same measured column, outside the scroll viewport.
        // No overlay can cover the last setting or consume swipes over it.
        val settingsScroll=appOptions.parent as ElasticScrollView
        (settingsScroll.parent as LinearLayout).addView(footer,LinearLayout.LayoutParams(-1,-2))

        val matching=selectedProfile()
        selectedPreset=if(prefs.getBoolean("custom_preset_selected",false) || matching<0)StreamQualityPreset.entries.size else matching
        renderPresets()
        setContentView(screen)
        screen.requestApplyInsets()
        screen.requestFocus()
        pendingAddress=savedInstanceState?.getString("pendingAddress")
        captureRequested=savedInstanceState?.getBoolean("captureRequested") ?: false
        usbLaunchConnection=savedInstanceState?.getString("usbLaunchConnection").takeIf { captureRequested && isUsb && pendingAddress==UsbTunnel.HOST }
        if(isUsb && captureRequested && usbLaunchConnection==null) { captureRequested=false;pendingAddress=null }
        if(pendingAddress?.startsWith("p2p:")==true){pendingAddress=null;captureRequested=false}
        fitPermissionStage=(savedInstanceState?.getInt("fitPermissionStage",0) ?: 0).takeIf { it in 0..2 } ?: 0
        refreshSummary()
        refreshConnection()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
    }

    private fun showPage(next: Int) {
        if(next==page)return
        presetMotion.finish();connectionMotion.finish()
        sectionMotions.values.forEach { it.finish() }
        if (page != 0) save()
        home.animate().cancel();appSettings.animate().cancel()
        home.alpha=1f;home.translationX=0f
        appSettings.alpha=1f;appSettings.translationX=0f
        if(next==2) {
            closeSections(appOptions)
            (appOptions.parent as? ScrollView)?.scrollTo(0,0)
        }
        page = next
        home.visibility = if (next == 0) View.VISIBLE else View.GONE
        appSettings.visibility = if (next == 2) View.VISIBLE else View.GONE
        val entering=if(next==0)home else appSettings
        if(ValueAnimator.areAnimatorsEnabled()) {
            entering.alpha=0f
            entering.translationX=dp(if(next==2)24 else -24).toFloat()
            entering.animate().alpha(1f).translationX(0f).setDuration(220L)
                .setInterpolator(AccelerateDecelerateInterpolator()).start()
        }
        refreshSummary()
        refreshConnection()
    }
    private fun ensureDeviceRow(address:String,name:String) {
        if(address in deviceRows)return
        val row=line().apply {
            background=shape(fieldColor,16,borderColor)
            setPadding(dp(12),dp(8),dp(8),dp(8))
        }
        val nameView=label(name,14f,Color.WHITE,true)
        val detail=label("可用",12f,mutedColor)
        val info=stack().apply { full(nameView);space(3);full(detail) }
        row.addView(info,LinearLayout.LayoutParams(0,-2,1f))
        val connect=button(if(address==UsbTunnel.HOST)"启动" else "开始",true) { deviceAction(address) }.apply {
            minWidth=0;minimumWidth=0;setPadding(dp(8),dp(8),dp(8),dp(8))
        }
        row.addView(connect,LinearLayout.LayoutParams(dp(if(address==UsbTunnel.HOST)112 else 82),-2).apply { leftMargin=dp(8) })
        deviceRows[address]=row;deviceButtons[address]=connect
        deviceNames[address]=nameView;deviceDetails[address]=detail
        devices.addView(row,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
    }
    private fun removeDeviceRow(address:String) {
        deviceRows.remove(address)?.let { devices.removeView(it) }
        deviceButtons.remove(address);deviceNames.remove(address);deviceDetails.remove(address)
    }
    private fun deviceAction(address: String) {
        if(StreamService.cleaningUp)return
        if (StreamService.running) {
            if (address != StreamService.targetAddress || stoppingUntil>SystemClock.elapsedRealtime()) return
            stoppingUntil = SystemClock.elapsedRealtime() + 5000L
            startService(Intent(this, StreamService::class.java).setAction(StreamService.STOP))
            refreshConnection()
        } else if (!captureRequested && pendingUntil <= SystemClock.elapsedRealtime()) {
            begin(address)
        }
    }
    private fun refreshSummary() {
        val fit=::fitDisplay.isInitialized && fitDisplay.isChecked
        qualityResolutionLabel?.text=if(fit)"最高 1440p" else "原生"
        if (!::customSummary.isInitialized || !::codec.isInitialized || !::resolution.isInitialized ||
            !::fps.isInitialized || !::bitrate.isInitialized || !::transport.isInitialized) return
        val selected=StreamResolution.entries.getOrNull(resolution.selectedItemPosition)
        val res=if(fit && selected!=null)DisplayFitProfile.fromShortEdge(selected.shortEdge).let { (if(selected.shortEdge==0 || selected.shortEdge==1440)"最高 " else "")+"${it.width}×${it.height}" } else selected?.label ?: "—"
        val rate = fps.selectedItem?.toString() ?: "—"
        val coding = codec.selectedItem?.toString()?.substringBefore(" /") ?: "无编码器"
        val network = listOf("Adaptive RTP / RS FEC", "TCP · 测试")
            .getOrElse(transport.selectedItemPosition) { "—" }
        customSummary.text = "$res · $rate FPS · $coding\n${bitrate.progress + 2} Mbps · $network"
        tuningBindings.values.forEach { it.refresh() }
    }
    private fun refreshConnection() {
        if (!::devices.isInitialized || !::settingsNotice.isInitialized) return
        val running=StreamService.running
        val draining=StreamService.cleaningUp
        syncDiscovery()
        connectionCards.forEach { card ->
            val enabled=canChangeConnection()
            card.isEnabled=enabled;card.alpha=if(enabled)1f else .65f
        }
        if(::tvWifi.isInitialized)tvWifi.isEnabled=!isUsb && canChangeConnection()
        if(::fitDisplay.isInitialized) {
            if(fitDisplay.isChecked && !prefs.getBoolean("fit_display_resolution_v1",false))fitDisplay.isChecked=false
            fitDisplay.isEnabled=Build.VERSION.SDK_INT>=35 && !running && !draining && fitPermissionStage==0 && !captureRequested && pendingUntil<=SystemClock.elapsedRealtime()
        }
        ambient.setAnimating(foregroundPage && !running && !draining && !captureRequested && pendingUntil<=SystemClock.elapsedRealtime() && ValueAnimator.areAnimatorsEnabled())
        val now=SystemClock.elapsedRealtime()
        if((wasRunning&&!running)||draining)found.clear()
        if(isUsb && !running && !draining && !captureRequested && pendingUntil<=now) {
            val tv=if(discoveryStarted)UsbSenderBridge.availableTv() else null
            if(tv!=null)found[tv.ip]=Seen(tv,now) else found.remove(UsbTunnel.HOST)
            if(pendingAddress==UsbTunnel.HOST) { UsbSenderBridge.stream(false);usbLaunchConnection=null }
        }
        if(running) { pendingUntil=0L;pendingAddress=null }
        if(!running) stoppingUntil=0L
        if(!running&&!draining&&!captureRequested&&pendingUntil<=now) {
            pendingAddress=null
        }
        val pending=!running&&(captureRequested||pendingUntil>now)
        val stopping=draining || (running&&stoppingUntil>now)
        val address=if(running) StreamService.targetAddress else pendingAddress
        wasRunning=running
        found.entries.removeAll { now-it.value.seenAt>availableForMs }
        deviceRows.keys.toList().filter { it !in found && it!=address }.forEach { removeDeviceRow(it) }
        found.forEach { (host,seen) -> ensureDeviceRow(host,seen.tv.name.ifBlank { "UDP-RDP · "+seen.tv.model }) }
        if(address!=null) ensureDeviceRow(address,prefs.getString("last_tv_name","电视") ?: "电视")
        val title=when {
            stopping -> "正在停止…"
            running&&StreamService.reconnecting -> "正在尝试连接"
            running&&StreamService.connected -> "投屏中"
            running&&StreamService.startupStatus.isNotBlank() -> StreamService.startupStatus
            running||pending -> "正在连接…"
            found.isEmpty() -> "正在搜索电视…"
            isUsb -> "已找到电视"
            else -> "请选择电视"
        }
        if(connectionTitle.text.toString()!=title) connectionTitle.text=title
        searchProgress.visibility=if((found.isEmpty()&&!running&&!pending&&!draining)||(running&&!StreamService.connected&&StreamService.startupStatus.isNotBlank())) View.VISIBLE else View.GONE
        val detail=when {
            running&&StreamService.lockedSummary.isNotBlank() -> StreamService.lockedSummary
            draining -> "正在释放上次投屏的资源…"
            running||pending -> "投屏控制"
            found.isEmpty() && isUsb -> "请连接 USB 线，在电视上打开 UDP-RDP，并在手机上确认 USB 调试。"
            found.isEmpty() -> "请在同一网络中的电视上打开 UDP-RDP。"
            isUsb -> "ADB USB 已连接，请点击「启动」。"
            else -> "可用设备："+found.size
        }
        if(status.text.toString()!=detail) status.text=detail
        deviceButtons.forEach { (host,button) ->
            val current=address==host
            val caption=when {
                current&&stopping -> "…"
                current&&running -> "停止"
                current&&pending -> "…"
                host==UsbTunnel.HOST -> "启动"
                else -> "开始"
            }
            if(button.text.toString()!=caption) {
                button.text=caption;setButtonStyle(button,true,current&&running)
            }
            button.isEnabled=if(draining)false else if(running) current&&!stopping else !pending&&host in found
            button.alpha=if(button.isEnabled) 1f else 0.5f
            val name=found[host]?.tv?.name?.takeIf { it.isNotBlank() }
            if(name!=null&&deviceNames[host]?.text?.toString()!=name)deviceNames[host]?.text=name
            val duplicate=name!=null&&found.values.count { it.tv.name==name }>1
            val secondary=when {
                current&&stopping -> "正在停止…"
                current&&running&&StreamService.reconnecting -> "正在尝试连接"
                current&&running&&StreamService.connected -> "投屏中"
                current&&running&&StreamService.startupStatus.isNotBlank() -> StreamService.startupStatus
                current&&(running||pending) -> "正在连接…"
                duplicate -> host
                host==UsbTunnel.HOST -> "ADB USB · 可启动"
                else -> "可用"
            }
            if(deviceDetails[host]?.text?.toString()!=secondary)deviceDetails[host]?.text=secondary
        }
        val notice=if(running) "画质参数将在下次启动时生效。" else "设置会自动保存。"
        if(settingsNotice.text.toString()!=notice)settingsNotice.text=notice
    }

    override fun onSaveInstanceState(outState:Bundle) {
        outState.putString("pendingAddress",pendingAddress)
        outState.putBoolean("captureRequested",captureRequested)
        outState.putString("usbLaunchConnection",usbLaunchConnection)
        outState.putInt("fitPermissionStage",fitPermissionStage)
        super.onSaveInstanceState(outState)
    }
    private fun syncDiscovery() {
        if(!connectionInitialized)return
        val idle=discoveryStarted && !StreamService.running && !StreamService.cleaningUp && !captureRequested && pendingUntil<=SystemClock.elapsedRealtime()
        // A USB selection alone opens the discovery listener. An explicitly
        // retained USB session survives projection consent and Activity.onStop.
        UsbSenderBridge.activity(idle && isUsb)
        val lan=idle && !isUsb
        if(lan!=lanBrowse) {
            lanBrowse=lan
            if(lan) {
                val next=Discovery(this,false) { tv -> runOnUiThread {
                    if(!isDestroyed && lanBrowse && !isUsb && tv.ip.isNotBlank()){
                        found[tv.ip]=Seen(tv,SystemClock.elapsedRealtime());refreshConnection()
                    }
                } }
                next.quietWhen={StreamService.running};discovery=next;next.start()
            } else {discovery?.stop();discovery=null}
        }
    }
    override fun onStart() { super.onStart();discoveryStarted=true;syncDiscovery();handler.post(refreshTask) }
    override fun onStop() { discoveryStarted=false;UsbSenderBridge.activity(false);handler.removeCallbacks(refreshTask);syncDiscovery();found.clear();super.onStop() }
    override fun onPause() { foregroundPage=false;ambient.setAnimating(false);save(); super.onPause() }
    override fun onDestroy() {
        aboutDialog?.dismiss();aboutDialog=null
        presetMotion.finish();connectionMotion.finish();sectionMotions.values.forEach { it.finish() }
        home.animate().cancel();appSettings.animate().cancel()
        if(isFinishing && !StreamService.running && !StreamService.cleaningUp && pendingUntil<=SystemClock.elapsedRealtime()) {
            if(isUsb && captureRequested)UsbSenderBridge.stream(false)
        }
        Shizuku.removeRequestPermissionResultListener(screenPermissionListener);super.onDestroy()
    }
    override fun onResume() {
        super.onResume();foregroundPage=true;updater.resume();refreshConnection()
    }
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (page != 0) showPage(0) else super.onBackPressed()
    }
    private fun selectedProfile():Int = StreamQualityPreset.entries.indexOfFirst {
        it.resolutionIndex==resolution.selectedItemPosition && it.fpsIndex==fps.selectedItemPosition && it.mbps==bitrate.progress+2
    }
    private fun applyPreset(preset:StreamQualityPreset) {
        // Quality fields follow the selected preset; other custom controls stay
        // untouched and their effective defaults are resolved only at START.
        resolution.setSelection(preset.resolutionIndex)
        fps.setSelection(preset.fpsIndex)
        bitrate.progress=preset.mbps-2
        save()
    }
    private fun migrateQualitySettings() {
        if(!prefs.getBoolean("fixed_presets_v1",false)) {
            val res=prefs.getInt("resolution",0)
            val rate=prefs.getInt("fps",1)
            val mbps=prefs.getInt("bitrate_v3",14)
            val oldDefault=res==0 && rate==1 && mbps==14
            val oldQuality=res==0 && rate==0 && mbps==18
            val edit=prefs.edit().remove("preflight_auto_v1").remove("adaptive_native_v3")
            val next=when {
                !prefs.contains("resolution") || oldDefault -> StreamQualityPreset.BALANCE
                oldQuality -> StreamQualityPreset.QUALITY
                else -> null
            }
            if(next!=null)edit.putInt("resolution",next.resolutionIndex).putInt("fps",next.fpsIndex).putInt("bitrate_v3",next.mbps)
            edit.putBoolean("fixed_presets_v1",true).apply()
        }
        if(!prefs.getBoolean("preset_bitrates_v2",false)) {
            val current=prefs.getInt("bitrate_v3",StreamQualityPreset.BALANCE.mbps)
            val migrated=StreamQualityPreset.migrateBitrate(
                prefs.getInt("resolution",StreamQualityPreset.BALANCE.resolutionIndex),
                prefs.getInt("fps",StreamQualityPreset.BALANCE.fpsIndex),current,
                prefs.getBoolean("custom_preset_selected",false))
            prefs.edit().putInt("bitrate_v3",migrated).putBoolean("preset_bitrates_v2",true).apply()
        }
    }
    private fun captureIntent():Intent =
        if(Build.VERSION.SDK_INT>=34) projection.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else projection.createScreenCaptureIntent()
    private fun save() {
        if(selectedPreset==StreamQualityPreset.entries.size)rememberCustom()
        prefs.edit().putBoolean("custom_preset_selected",selectedPreset==StreamQualityPreset.entries.size).remove("ip").putInt("codec",codec.selectedItemPosition)
            .putInt("resolution",resolution.selectedItemPosition).putInt("fps",fps.selectedItemPosition)
            .putInt("bitrate_v3",bitrate.progress+2).remove("transport_v3").putInt("transport_v4",transport.selectedItemPosition).putInt("mode",mode.selectedItemPosition).putInt("key_interval_v4",key.selectedItemPosition)
            .putBoolean("async_encoder_v70",asyncEncoder.isChecked).remove("probe_baseline").remove("qp_guard").remove("qp_guard_v2").putBoolean("video_qos",videoQos.isChecked).putBoolean("low",low.isChecked).putBoolean("noB",noB.isChecked).putBoolean("realtime",realtime.isChecked)
            .putBoolean("tv_low",tvLow.isChecked).putBoolean("tv_surface",tvSurface.isChecked)
            .putBoolean("tv_balanced",tvBalanced.isChecked)
            .putBoolean("transmit_audio",transmitAudio.isChecked).putBoolean("tv_overlay",tvOverlay.isChecked)
            .putBoolean("save_report",saveReport.isChecked).apply()
    }
    private fun begin(address:String) {
        if(DisplayPowerController.restoring) { Toast.makeText(this,"正在恢复显示设置…",Toast.LENGTH_SHORT).show();return }
        if(StreamService.running || StreamService.cleaningUp || captureRequested || pendingUntil > SystemClock.elapsedRealtime()) { Toast.makeText(this,"请先结束当前连接",Toast.LENGTH_SHORT).show(); return }
        val seen=found[address]
        if(seen==null||SystemClock.elapsedRealtime()-seen.seenAt>availableForMs) {
            refreshConnection()
            Toast.makeText(this,"电视已不可用",Toast.LENGTH_SHORT).show();return
        }
        if(supported.isEmpty()) { Toast.makeText(this,"未找到硬件编码器",Toast.LENGTH_LONG).show();return }
        if(fitPermissionStage!=0)return
        if(fitDisplay.isChecked && !DisplayPowerController.authorized()) {
            requestStreamPermission();return
        }
        prefs.edit().putString("last_tv_name",seen.tv.name.ifBlank { "电视" }).apply()
        val usbConnection=if(isUsb)UsbSenderBridge.advertisedConnectionId() else null
        if(isUsb && (address!=UsbTunnel.HOST || usbConnection==null)) {
            refreshConnection();Toast.makeText(this,"ADB USB 不可用",Toast.LENGTH_SHORT).show();return
        }
        if(!isUsb && address==UsbTunnel.HOST)return
        save()
        usbLaunchConnection=usbConnection
        captureRequested = true
        pendingAddress = address
        if(usbConnection!=null)UsbSenderBridge.stream(true,usbConnection)
        refreshConnection();requestCapture()
    }
    private fun requestCapture() {
        if(transmitAudio.isChecked && checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),11)
        else startActivityForResult(captureIntent(),20)
    }
    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,results:IntArray) {
        super.onRequestPermissionsResult(code,permissions,results)
        if(code==11 && captureRequested) { if(results.firstOrNull()!=PackageManager.PERMISSION_GRANTED) transmitAudio.isChecked=false; startActivityForResult(captureIntent(),20) }
        if(code==12) {
            if(results.firstOrNull()==PackageManager.PERMISSION_GRANTED) {
                if(StreamService.running && transmitAudio.isChecked) startService(Intent(this,StreamService::class.java).setAction(StreamService.AUDIO).putExtra("audio",true))
            } else transmitAudio.isChecked=false
        }
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=20 || !captureRequested) return
        val usbConnection=usbLaunchConnection
        usbLaunchConnection=null
        captureRequested = false
        if(resultCode!=RESULT_OK || data==null) { if(isUsb)UsbSenderBridge.stream(false);pendingAddress = null; refreshConnection(); return }
        val address=pendingAddress ?: run { if(isUsb)UsbSenderBridge.stream(false);return }
        if(isUsb && (usbConnection==null || UsbSenderBridge.connectionId()!=usbConnection)) { UsbSenderBridge.stream(false);pendingAddress=null;refreshConnection();Toast.makeText(this,"ADB USB 已断开",Toast.LENGTH_LONG).show();return }
        if(supported.isEmpty()) { if(isUsb)UsbSenderBridge.stream(false);pendingAddress=null;refreshConnection();return }
        if(fitDisplay.isChecked && !DisplayPowerController.authorized()) {
            if(isUsb)UsbSenderBridge.stream(false);pendingAddress=null;requestStreamPermission();refreshConnection();return
        }
        val preset=StreamQualityPreset.entries.getOrNull(selectedPreset)
        val streamResolution=preset?.resolution ?: StreamResolution.entries[resolution.selectedItemPosition]
        val i=Intent(this,StreamService::class.java).setAction(StreamService.START)
            .putExtra("permission",data).putExtra("result",resultCode).putExtra("ip",address).putExtra("adbUsb",isUsb).putExtra("usbConnectionId",usbConnection)
            .putExtra("transport",if(isUsb)"tcp" else listOf("native","tcp")[effective(transport)]).putExtra("codec",supported[effective(codec)]).putExtra("shortEdge",streamResolution.let { if(fitDisplay.isChecked && it==StreamResolution.NATIVE)StreamResolution.QHD.shortEdge else it.shortEdge })
            .putExtra("fps",preset?.fps ?: selectedFps()).putExtra("bitrate",(preset?.mbps ?: (bitrate.progress+2))*1000000)
            .putExtra("encoder_headroom",false).putExtra("asyncEncoder",effective(asyncEncoder))
            .putExtra("encoderCap",customTuning(encoderCap))
            .putExtra("encoderRate",customTuning(encoderRate))
            .putExtra("normalDeltaMbps",customTuning(normalDeltaPacing))
            .putExtra("largeDeltaMbps",customTuning(largeDeltaPacing))
            .putExtra("vendorLatencyMode",customTuning(vendorLatency))
            .putExtra("videoQos",effective(videoQos)).putExtra("cbr",effective(mode)==0).putExtra("key",listOf(.5f,1f,2f,5f,10f,20f,30f,60f)[effective(key)])
            .putExtra("low",effective(low)).putExtra("noB",effective(noB)).putExtra("realtime",effective(realtime)).putExtra("audio",transmitAudio.isChecked && checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
        i.putExtra("tvLow",effective(tvLow)).putExtra("tvSurface",effective(tvSurface))
            .putExtra("tvBalanced",effective(tvBalanced)).putExtra("tvWifiHigh",!isUsb && effective(tvWifi))
            .putExtra("tvPacerWaitMs",customTuning(tvPacerWait))
            .putExtra("tvPhaseMode",customTuning(tvPhase))
            .putExtra("audioTargetMs",customTuning(audioTarget))
            .putExtra("tvMute",false).putExtra("tvOverlay",tvOverlay.isChecked)
            .putExtra("saveReport",saveReport.isChecked).putExtra("fitDisplayResolution",fitDisplay.isChecked)
        pendingUntil = SystemClock.elapsedRealtime() + 15000L
        ambient.setAnimating(false)
        runCatching { startForegroundService(i) }.onFailure { if(isUsb)UsbSenderBridge.stream(false);pendingUntil=0L;pendingAddress=null;Toast.makeText(this,it.message ?: "启动失败",Toast.LENGTH_LONG).show() }; refreshConnection()
    }
}
