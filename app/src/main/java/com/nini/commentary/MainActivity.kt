package com.nini.commentary

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var store: ChannelStore
    private lateinit var status: TextView
    private lateinit var delayText: TextView
    private lateinit var list: ListView
    private var channels: List<Channel> = emptyList()
    private val io = Executors.newSingleThreadExecutor()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private lateinit var pickKeyBtn: Button

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) = updateStatus()
        override fun onIsPlayingChanged(isPlaying: Boolean) = updateStatus()
        override fun onPlayerError(error: PlaybackException) {
            status.text = getString(R.string.status_error)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ChannelStore(this)
        status = findViewById(R.id.status)
        delayText = findViewById(R.id.delayText)
        list = findViewById(R.id.list)

        PlayerHolder.setDelay(store.delayMs)
        showDelay()

        findViewById<Button>(R.id.minus10).setOnClickListener { changeDelay(-10_000) }
        findViewById<Button>(R.id.minus1).setOnClickListener { changeDelay(-1_000) }
        findViewById<Button>(R.id.plus1).setOnClickListener { changeDelay(1_000) }
        findViewById<Button>(R.id.plus10).setOnClickListener { changeDelay(10_000) }
        findViewById<Button>(R.id.stopBtn).setOnClickListener { PlayerHolder.stop(this); updateStatus() }
        findViewById<Button>(R.id.refreshBtn).setOnClickListener {
            if (store.updateUrl.isEmpty()) {
                Toast.makeText(this, getString(R.string.enter_update_url), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, getString(R.string.updating), Toast.LENGTH_SHORT).show()
                autoUpdateList(showResult = true)
            }
        }
        findViewById<Button>(R.id.manageBtn).setOnClickListener {
            startActivity(Intent(this, ChannelsActivity::class.java))
        }

        val autoHideBtn = findViewById<Button>(R.id.autoHideBtn)
        fun showAutoHide() {
            autoHideBtn.text = getString(if (store.autoHide) R.string.auto_hide_on else R.string.auto_hide_off)
        }
        showAutoHide()
        autoHideBtn.setOnClickListener { store.autoHide = !store.autoHide; showAutoHide() }

        pickKeyBtn = findViewById(R.id.pickKeyBtn)
        showPickKey()
        pickKeyBtn.setOnClickListener { startLearning(0) }
        findViewById<Button>(R.id.teachKeysBtn).setOnClickListener { startLearning(1) }
        findViewById<Button>(R.id.teachSyncBtn).setOnClickListener { startLearning(5) }

        findViewById<Button>(R.id.enableCtrlBtn).setOnClickListener {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.open_settings_failed), Toast.LENGTH_LONG).show()
            }
        }

        list.setOnItemClickListener { _, _, pos, _ ->
            val ch = channels[pos]
            store.lastChannelUrl = ch.url
            PlayerHolder.play(this, ch)
            updateStatus()
            // Go back to the video app so nothing covers the picture.
            if (store.autoHide) handler.postDelayed({ moveTaskToBack(true) }, 1500)
        }

        autoUpdateList()
    }

    override fun onStart() {
        super.onStart()
        PlayerHolder.get(this).addListener(listener)
        PlayerHolder.onDelayChanged = { showDelay() }
        loadChannels()
        updateStatus()
    }

    override fun onResume() {
        super.onResume()
        showDelay() // may have changed from the hidden panel
    }

    private fun showPickKey() {
        val k = store.triggerKey
        pickKeyBtn.text = if (k == 0) getString(R.string.pick_key)
        else getString(R.string.pick_key_with, KeyEvent.keyCodeToString(k).removePrefix("KEYCODE_"))
    }

    /**
     * Key learning. learnSlot: -1 = off, 0 = hidden-panel key, 1..4 = colored keys (−10, −1, +1, +10).
     * While learning, the next key press is saved for the current slot.
     */
    private var learnSlot = -1

    private fun startLearning(slot: Int) {
        learnSlot = slot
        PlayerHolder.learningKeys = true
        promptLearning()
    }

    private fun stopLearning() {
        learnSlot = -1
        PlayerHolder.learningKeys = false
    }

    private fun promptLearning() {
        val msg = if (learnSlot == 0) getString(R.string.press_key_now)
        else getString(R.string.teach_step, getString(ACTION_NAMES[learnSlot - 1]))
        status.text = msg // stays on screen while learning
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (learnSlot >= 0) {
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return true
            val code = event.keyCode
            if (code == KeyEvent.KEYCODE_BACK) {
                stopLearning(); updateStatus(); return true
            }
            if (code in BLOCKED_KEYS) {
                Toast.makeText(this, getString(R.string.key_not_allowed), Toast.LENGTH_SHORT).show()
                return true
            }
            val keyName = KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")
            Toast.makeText(this, getString(R.string.key_received, keyName), Toast.LENGTH_SHORT).show()
            if (learnSlot == 0) {
                store.triggerKey = code
                showPickKey()
                stopLearning(); updateStatus()
            } else {
                if (learnSlot <= 4) store.setActionKey(learnSlot - 1, code)
                else store.setSyncKey(learnSlot - 5, code)
                val lastSlot = if (learnSlot <= 4) 4 else 6
                if (learnSlot < lastSlot) {
                    learnSlot++
                    promptLearning()
                } else {
                    stopLearning(); updateStatus()
                    Toast.makeText(this, getString(R.string.teach_done), Toast.LENGTH_LONG).show()
                }
            }
            return true
        }

        // Colored keys also work here when the hidden control isn't enabled.
        if (event.action == KeyEvent.ACTION_DOWN) {
            val idx = store.actionIndex(event.keyCode)
            if (idx >= 0) {
                changeDelay(ChannelStore.ACTION_DELTAS[idx])
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    companion object {
        private val ACTION_NAMES = intArrayOf(
            R.string.action_m10, R.string.action_m1, R.string.action_p1, R.string.action_p10,
            R.string.sync_see_name, R.string.sync_hear_name
        )
        private val BLOCKED_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER
        )
    }

    override fun onStop() {
        PlayerHolder.get(this).removeListener(listener)
        PlayerHolder.onDelayChanged = null
        stopLearning()
        super.onStop()
    }

    /** Refresh the list from the saved update URL each time the app opens. */
    private fun autoUpdateList(showResult: Boolean = false) {
        val url = store.updateUrl
        if (url.isEmpty()) return
        io.execute {
            try {
                val parsed = ChannelStore.parse(ChannelStore.download(url))
                if (parsed.isNotEmpty()) {
                    store.channels = parsed
                    runOnUiThread {
                        loadChannels()
                        if (showResult) Toast.makeText(this, getString(R.string.updated_count, parsed.size), Toast.LENGTH_SHORT).show()
                    }
                } else if (showResult) {
                    runOnUiThread { Toast.makeText(this, getString(R.string.no_links_found), Toast.LENGTH_SHORT).show() }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, getString(R.string.update_failed, e.message), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun loadChannels() {
        channels = store.channels
        list.adapter = ArrayAdapter(this, R.layout.item_channel, channels.map { it.name })
        findViewById<TextView>(R.id.empty).visibility =
            if (channels.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        val last = channels.indexOfFirst { it.url == store.lastChannelUrl }
        if (last >= 0) list.setSelection(last)
    }

    private fun changeDelay(deltaMs: Int) {
        val v = (store.delayMs + deltaMs).coerceIn(0, DelayAudioProcessor.MAX_DELAY_MS)
        store.delayMs = v
        PlayerHolder.setDelay(v)
        showDelay()
    }

    private fun showDelay() {
        val s = store.delayMs / 1000
        delayText.text = getString(R.string.delay_value, s / 60, s % 60)
    }

    private fun updateStatus() {
        val p = PlayerHolder.get(this)
        val name = PlayerHolder.current?.name
        status.text = when {
            name == null -> getString(R.string.status_stopped)
            p.playbackState == Player.STATE_BUFFERING -> getString(R.string.status_loading, name)
            p.isPlaying -> getString(R.string.status_playing, name)
            else -> getString(R.string.status_loading, name)
        }
    }

    // Remote shortcuts: fast-forward/rewind = ±1s.
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { changeDelay(1_000); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { changeDelay(-1_000); return true }
        }
        return super.onKeyDown(keyCode, event)
    }
}
