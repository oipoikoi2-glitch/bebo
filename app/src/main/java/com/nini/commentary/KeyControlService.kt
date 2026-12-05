package com.nini.commentary

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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

        // Sync keys: 1 = "I saw it", 2 = "I heard it" (any order).
        val sync = store.syncIndex(code)
        if (sync >= 0) {
            if (down && event.repeatCount == 0) onSyncPress(sync)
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

        // Full panel open: ▲▼ choose channel, OK plays it, ◀▶ = ±1 s, Back closes.
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (down) moveSelection(if (code == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (down) changeDelay(if (code == KeyEvent.KEYCODE_DPAD_RIGHT) 1_000 else -1_000)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (up) playSelected()
                return true
            }
            KeyEvent.KEYCODE_BACK -> {
                if (up) hidePanel()
                return true
            }
        }
        return false
    }

    private var briefMode = false

    // ---------- Channel list inside the panel ----------
    private var panelChannels: List<Channel> = emptyList()
    private var selected = 0

    private fun loadSelection() {
        panelChannels = store.channels
        val currentUrl = PlayerHolder.current?.url ?: store.lastChannelUrl
        selected = panelChannels.indexOfFirst { it.url == currentUrl }.coerceAtLeast(0)
    }

    private fun moveSelection(step: Int) {
        if (panelChannels.isEmpty()) return
        selected = ((selected + step) % panelChannels.size + panelChannels.size) % panelChannels.size
        refreshPanel()
    }

    private fun playSelected() {
        val ch = panelChannels.getOrNull(selected) ?: return
        PlayerHolder.playFromBackground(this, ch)
        refreshPanel()
    }

    /** Up to 7 channels around the selection. 🔊 = playing now, 👉 = selected. */
    private fun channelLines(): String {
        if (panelChannels.isEmpty()) return getString(R.string.no_channels)
        val n = panelChannels.size
        val window = minOf(7, n)
        var start = (selected - window / 2).coerceIn(0, n - window)
        val playingUrl = PlayerHolder.current?.url
        return (start until start + window).joinToString("\n") { i ->
            val ch = panelChannels[i]
            val mark = when {
                i == selected -> "👉 "
                ch.url == playingUrl -> "🔊 "
                else -> "     "
            }
            val playing = if (ch.url == playingUrl && i == selected) " 🔊" else ""
            mark + ch.name + playing
        }
    }

    // ---------- Two-press sync ----------
    private var pendingType = -1 // -1 none, SEE or HEAR
    private var pendingAt = 0L

    private val syncTick = object : Runnable {
        override fun run() {
            if (pendingType < 0) return
            val elapsed = SystemClock.elapsedRealtime() - pendingAt
            if (elapsed > SYNC_WINDOW_MS) {
                pendingType = -1
                hidePanel()
                return
            }
            val secs = (elapsed / 1000).toInt()
            val text = if (pendingType == SEE) getString(R.string.sync_wait_hear, secs)
            else getString(R.string.sync_wait_see, secs)
            showOverlay(text, SYNC_WINDOW_MS - elapsed)
            handler.postDelayed(this, 500)
        }
    }

    private fun onSyncPress(type: Int) {
        val now = SystemClock.elapsedRealtime()
        if (pendingType >= 0 && pendingType != type && now - pendingAt <= SYNC_WINDOW_MS) {
            val dt = (now - pendingAt).toInt()
            pendingType = -1
            handler.removeCallbacks(syncTick)
            // Second press = SEE  -> heard it first -> audio is ahead  -> add delay.
            // Second press = HEAR -> saw it first   -> audio is behind -> remove delay.
            val wanted = if (type == SEE) store.delayMs + dt else store.delayMs - dt
            val applied = wanted.coerceIn(0, DelayAudioProcessor.MAX_DELAY_MS)
            store.delayMs = applied
            PlayerHolder.setDelay(applied)
            val s = applied / 1000
            val msg = if (wanted < 0) getString(R.string.sync_audio_late, (-wanted + 500) / 1000)
            else getString(R.string.sync_done, s / 60, s % 60)
            showOverlay(msg, 4000)
        } else {
            // First press (or the same key again = start over).
            pendingType = type
            pendingAt = now
            handler.removeCallbacks(syncTick)
            handler.post(syncTick)
        }
    }

    /** Small non-capturing message in the corner. */
    private fun showOverlay(text: String, hideAfterMs: Long) {
        if (panel == null) showPanel(brief = true)
        briefMode = true
        panel?.text = text
        handler.removeCallbacks(autoHide)
        handler.postDelayed(autoHide, hideAfterMs)
    }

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
        return getString(R.string.panel_text, name, s / 60, s % 60, channelLines())
    }

    private fun showPanel(brief: Boolean = false) {
        if (Build.VERSION.SDK_INT < 22) return
        briefMode = brief
        if (!brief) loadSelection()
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
        handler.postDelayed(autoHide, if (briefMode) 2000 else 10_000)
    }

    private fun hidePanel() {
        handler.removeCallbacks(autoHide)
        panel?.let { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } }
        panel = null
    }

    companion object {
        private const val SEE = 0
        private const val HEAR = 1
        private const val SYNC_WINDOW_MS = 300_000L
    }

    override fun onDestroy() {
        handler.removeCallbacks(syncTick)
        hidePanel()
        super.onDestroy()
    }
}
