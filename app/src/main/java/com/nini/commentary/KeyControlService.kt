package com.nini.commentary

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView

/**
 * Hidden remote control that works on top of any app (e.g. while watching in the video app).
 *
 * Press the chosen remote key -> a small panel appears in the corner:
 *   ◀ ▶  = −1 / +1 second       ▼ ▲ = −10 / +10 seconds
 *   OK / Back / the same key again = hide (also hides itself after 4 seconds)
 * Arrow keys are only captured while the panel is showing, so normal navigation is untouched.
 */
class KeyControlService : AccessibilityService() {

    private lateinit var store: ChannelStore
    private var panel: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val autoHide = Runnable { hidePanel() }

    override fun onServiceConnected() {
        store = ChannelStore(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!::store.isInitialized) return false
        if (PlayerHolder.learningKeys) return false // the app is learning keys: let them reach it
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        val up = event.action == KeyEvent.ACTION_UP

        // Colored keys: change the delay directly and flash the value for 2 seconds.
        val action = store.actionIndex(code)
        if (action >= 0) {
            if (down) {
                changeDelay(ChannelStore.ACTION_DELTAS[action], brief = true)
            }
            return true
        }

        val trigger = store.triggerKey
        if (trigger == 0 && panel == null) return false

        if (trigger != 0 && code == trigger) {
            if (up) { if (panel == null || briefMode) { hidePanel(); showPanel() } else hidePanel() }
            return true
        }
        // A brief (colored-key) flash doesn't capture the arrows.
        if (briefMode) return false
        if (panel == null) return false // Panel hidden: let every other key through normally.

        val delta = when (code) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1_000
            KeyEvent.KEYCODE_DPAD_LEFT -> -1_000
            KeyEvent.KEYCODE_DPAD_UP -> 10_000
            KeyEvent.KEYCODE_DPAD_DOWN -> -10_000
            else -> null
        }
        if (delta != null) {
            if (down) changeDelay(delta)
            return true
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BACK) {
            if (up) hidePanel()
            return true
        }
        return false
    }

    private var briefMode = false

    private fun changeDelay(delta: Int, brief: Boolean = false) {
        val v = (store.delayMs + delta).coerceIn(0, DelayAudioProcessor.MAX_DELAY_MS)
        store.delayMs = v
        PlayerHolder.setDelay(v)
        if (panel == null) {
            if (brief) showPanel(brief = true)
        } else {
            refreshPanel()
        }
    }

    private fun panelText(): String {
        val s = store.delayMs / 1000
        if (briefMode) return getString(R.string.panel_brief, s / 60, s % 60)
        val name = PlayerHolder.current?.name ?: getString(R.string.status_stopped_short)
        return getString(R.string.panel_text, name, s / 60, s % 60)
    }

    private fun showPanel(brief: Boolean = false) {
        if (Build.VERSION.SDK_INT < 22) return
        briefMode = brief
        val tv = TextView(this).apply {
            text = panelText()
            textSize = 18f
            setTextColor(0xFFEDEFF2.toInt())
            setPadding(28, 18, 28, 18)
            background = GradientDrawable().apply {
                setColor(0xCC101418.toInt()) // semi-transparent
                cornerRadius = 18f
                setStroke(2, 0xFFFFB020.toInt())
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 40
        }
        (getSystemService(WINDOW_SERVICE) as WindowManager).addView(tv, params)
        panel = tv
        scheduleHide()
    }

    private fun refreshPanel() {
        panel?.text = panelText()
        scheduleHide()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(autoHide)
        handler.postDelayed(autoHide, if (briefMode) 2000 else 4000)
    }

    private fun hidePanel() {
        handler.removeCallbacks(autoHide)
        panel?.let { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } }
        panel = null
    }

    override fun onDestroy() {
        hidePanel()
        super.onDestroy()
    }
}
