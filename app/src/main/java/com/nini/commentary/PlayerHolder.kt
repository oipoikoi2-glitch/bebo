package com.nini.commentary

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/** Single audio-only player shared by the screen and the background service. */
object PlayerHolder {

    val delay = DelayAudioProcessor()
    var current: Channel? = null
        private set

    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var wantPlaying = false

    fun get(context: Context): ExoPlayer {
        player?.let { return it }
        val app = context.applicationContext

        val sink = DefaultAudioSink.Builder(app)
            .setAudioProcessors(arrayOf<AudioProcessor>(delay))
            .build()

        // Audio renderer only: no video decoder, so it stays light on the TV.
        val renderers = RenderersFactory { eventHandler, _, audioListener, _, _ ->
            arrayOf(MediaCodecAudioRenderer(app, MediaCodecSelector.DEFAULT, eventHandler, audioListener, sink))
        }

        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("Mozilla/5.0")
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)

        val p = ExoPlayer.Builder(app, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(app, http)))
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(15_000, 60_000, 2_500, 5_000)
                    .build()
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // false = don't take audio focus, so the video app keeps playing alongside us.
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                false
            )
            .setHandleAudioBecomingNoisy(false)
            .build()

        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Network drop or stream hiccup: reconnect after 3 seconds.
                if (!wantPlaying) return
                handler.postDelayed({
                    if (wantPlaying) {
                        p.prepare()
                        p.play()
                    }
                }, 3000)
            }
        })
        player = p
        return p
    }

    fun play(context: Context, channel: Channel) {
        val p = get(context)
        current = channel
        wantPlaying = true
        val builder = MediaItem.Builder().setUri(channel.url)
        if (channel.url.contains(".m3u8", ignoreCase = true)) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        p.setMediaItem(builder.build())
        p.prepare()
        p.play()
        ContextCompat.startForegroundService(context, Intent(context, PlaybackService::class.java))
    }

    /** Play a channel from the hidden panel (the app may be in the background). */
    fun playFromBackground(context: Context, ch: Channel) {
        ChannelStore(context).lastChannelUrl = ch.url
        try {
            play(context, ch)
        } catch (e: Exception) {
            // Starting the service can be refused in rare background cases; keep playing anyway.
            val p = get(context)
            current = ch
            wantPlaying = true
            p.setMediaItem(MediaItem.fromUri(ch.url))
            p.prepare()
            p.play()
        }
    }

    fun stop(context: Context) {
        wantPlaying = false
        handler.removeCallbacksAndMessages(null)
        player?.stop()
        current = null
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    /** True while the main screen is learning remote keys. */
    @Volatile
    var learningKeys = false

    /** Called on the main thread whenever the delay changes (so the screen can update). */
    var onDelayChanged: (() -> Unit)? = null

    fun setDelay(ms: Int) {
        delay.targetDelayMs = ms
        onDelayChanged?.invoke()
    }
}
