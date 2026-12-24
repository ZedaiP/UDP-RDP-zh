package com.udprdp.common

import android.app.Activity
import android.app.Dialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

object TvUi {
    /** A small split-stroke Z and wordmark. Only attached to menu views. */
    fun signature(a: Activity) = object : View(a) {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.ITALIC)
            textSize = 17f
            letterSpacing = .035f
            shader = LinearGradient(0f, 0f, 78f, 19f, Ui.mint, Color.rgb(190, 226, 244), Shader.TileMode.CLAMP)
        }
        private val mark = Path().apply {
            moveTo(4f,4f); lineTo(22f,4f); lineTo(6f,18f); lineTo(1f,18f)
            lineTo(13f,7f); lineTo(1f,7f); close()
            moveTo(11f,15f); lineTo(21f,15f); lineTo(18f,18f); lineTo(8f,18f); close()
        }
        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            minimumWidth = Ui.dp(a, 84)
            minimumHeight = Ui.dp(a, 26)
        }
        override fun onMeasure(w: Int, h: Int) {
            setMeasuredDimension(resolveSize(minimumWidth, w), resolveSize(minimumHeight, h))
        }
        override fun onDraw(canvas: Canvas) {
            canvas.save()
            val k = resources.displayMetrics.density
            canvas.translate((width - 82*k)/2, (height - 22*k)/2)
            canvas.scale(k, k)
            canvas.drawPath(mark, pen)
            canvas.drawText("Zedai", 26f, 17f, pen)
            canvas.restore()
        }
    }

    fun button(a: Activity, title: String, primary: Boolean = false, action: () -> Unit) =
        Button(a).apply {
            Ui.styleButton(a, this, primary)
            text = title
            textSize = 15f
            isFocusable = true
            minWidth = 0
            minimumWidth = 0
            setPadding(Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6))
            setOnClickListener { action() }
        }

    fun grid(a: Activity, items: List<View>, columns: Int = 2): LinearLayout {
        val gap = Ui.dp(a, 8)
        val grid = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val count = if (columns == 2 && a.resources.configuration.screenWidthDp < 320) 1 else columns
        val rows = items.chunked(count)
        rows.forEachIndexed { i, group ->
            val row = LinearLayout(a)
            group.forEachIndexed { j, item ->
                row.addView(item, LinearLayout.LayoutParams(0, -1, 1f).apply { if (j > 0) leftMargin = gap })
            }
            grid.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = gap })
        }
        return grid
    }

    // Some TV firmware reports touch mode even when the only input is a remote.
    // Wait for attachment before asking the window to leave touch mode.
    fun focus(view: View) {
        if (!view.isAttachedToWindow) {
            view.post { if (view.isShown) focus(view) }
        } else if (!view.requestFocus()) {
            view.requestFocusFromTouch()
        }
    }

    private class Adjustment(val step: (Int) -> Unit)
    fun adjustable(view: View, step: (Int) -> Unit) { view.tag = Adjustment(step) }

    // Linear rows, including offscreen items. Avoid firmware-specific focus search and
    // ScrollView taking focus during a transition. Native touch dispatch stays intact.
    fun navigate(root: View, event: KeyEvent): Boolean {
        val key = event.keyCode
        val vertical = key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN
        val horizontal = key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT
        val select = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER ||
            key == KeyEvent.KEYCODE_NUMPAD_ENTER || key == KeyEvent.KEYCODE_BUTTON_A
        if (!vertical && !horizontal && !select) return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        val rows = mutableListOf<List<View>>()
        fun visit(view: View) {
            if (view.visibility != View.VISIBLE || !view.isEnabled) return
            if (view !is ScrollView && view.isFocusable && view.isClickable) {
                rows.add(listOf(view))
            } else if (view is ViewGroup) {
                val start = rows.size
                for (i in 0 until view.childCount) visit(view.getChildAt(i))
                if (view is LinearLayout && view.orientation == LinearLayout.HORIZONTAL && rows.size > start + 1) {
                    val group = rows.subList(start, rows.size)
                    val items = group.flatten()
                    group.clear()
                    rows.add(items)
                }
            }
        }
        visit(root)
        if (rows.isEmpty()) return false
        val focused = root.findFocus()
        val i = rows.indexOfFirst { focused in it }
        if (i == -1) { focus(rows.first().first()); return true }
        val j = rows[i].indexOf(focused)
        if (select) {
            if (event.repeatCount == 0) rows[i][j].performClick()
            return true
        }
        val delta = if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
        if (horizontal) (focused?.tag as? Adjustment)?.let {
            it.step(delta)
            return true
        }
        val row = if (vertical) rows[(i + delta).coerceIn(rows.indices)] else rows[i]
        val target = row[(if (vertical) j else j + delta).coerceIn(row.indices)]
        focus(target)
        target.requestRectangleOnScreen(android.graphics.Rect(0,0,target.width,target.height), true)
        return true
    }

    /** Each panel owns a window so the Android back key closes only the top level. */
    fun panel(a: Activity, title: String, body: LinearLayout, initial: View? = null,
              onClose: () -> Unit = {}): Dialog {
        val previous = a.window.decorView.findFocus()
        val dialog = Dialog(a)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val gap = Ui.dp(a, 14)
        val column = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(a, Ui.panel, 22, Ui.outline)
            setPadding(gap, gap, gap, gap)
        }
        column.addView(Ui.text(a,title,19f).apply { setTextColor(Ui.mint) })
        val scroll = ScrollView(a).apply {
            isFocusable = false
            isSmoothScrollingEnabled = false
            addView(body, FrameLayout.LayoutParams(-1,-2))
        }
        column.addView(scroll, LinearLayout.LayoutParams(-1,-2,1f))
        val back = button(a,"返回") { dialog.dismiss() }
        column.addView(back, LinearLayout.LayoutParams(-1,-2).apply { topMargin = gap })
        dialog.setContentView(column)
        dialog.setOnDismissListener {
            scroll.removeView(body)
            previous?.takeIf { it.isShown }?.let(::focus)
            onClose()
        }
        dialog.setOnKeyListener { _,_,event -> navigate(column,event) }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.63f)
            setLayout(minOf(Ui.dp(a,560), a.resources.displayMetrics.widthPixels - gap*2), -2)
        }
        column.post {
            if (dialog.isShowing) {
                val focus = initial?.takeIf { it.isEnabled && it.isShown } ?:
                    body.getFocusables(View.FOCUS_FORWARD).firstOrNull { it.isClickable } ?: back
                TvUi.focus(focus)
            }
        }
        return dialog
    }
}
