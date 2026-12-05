package com.nini.commentary

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/**
 * Delays decoded PCM audio by a configurable amount (up to MAX_DELAY_MS).
 *
 * Every chunk that comes in is appended to a FIFO, and the same number of bytes
 * is taken from the FIFO head — so playback runs in real time, just shifted.
 * Raising the delay inserts silence at the head; lowering it drops bytes.
 */
class DelayAudioProcessor : BaseAudioProcessor() {

    companion object {
        const val MAX_DELAY_MS = 300_000 // 5 minutes
    }

    @Volatile
    var targetDelayMs: Int = 0
        set(value) {
            field = value.coerceIn(0, MAX_DELAY_MS)
        }

    private var bytesPerFrame = 0
    private var bytesPerSecond = 0
    private var ring = ByteRing(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET // Leave unsupported formats untouched.
        }
        bytesPerFrame = inputAudioFormat.bytesPerFrame
        bytesPerSecond = inputAudioFormat.sampleRate * bytesPerFrame
        ring = ByteRing(bytesPerSecond * 10) // grows on demand
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val count = inputBuffer.remaining()
        if (count == 0) return
        applyTargetDelay()
        ring.ensureCapacity(ring.size + count)
        ring.write(inputBuffer)
        val out = replaceOutputBuffer(count)
        ring.read(out, count)
        out.flip()
    }

    private fun applyTargetDelay() {
        val target = msToBytes(targetDelayMs)
        val diff = target - ring.size
        if (diff > 0) {
            ring.ensureCapacity(target + bytesPerSecond)
            ring.prependZeros(diff)
        } else if (diff < 0) {
            ring.drop(-diff)
        }
    }

    private fun msToBytes(ms: Int): Int {
        if (bytesPerFrame == 0) return 0
        val frames = (ms.toLong() * bytesPerSecond / 1000L) / bytesPerFrame
        return (frames * bytesPerFrame).toInt()
    }

    override fun onFlush() {
        ring.clear() // Silence is re-inserted on the next input.
    }

    override fun onReset() {
        ring = ByteRing(0)
        bytesPerFrame = 0
        bytesPerSecond = 0
    }
}

/** Circular byte buffer that supports writing at the tail, reading/dropping at the head, and inserting zeros at the head. */
class ByteRing(initialCapacity: Int) {
    private var buf = ByteArray(initialCapacity)
    private var head = 0
    var size = 0
        private set

    private val cap get() = buf.size

    fun clear() {
        head = 0
        size = 0
    }

    fun ensureCapacity(needed: Int) {
        if (needed <= cap) return
        var newCap = maxOf(cap, 1)
        while (newCap < needed) newCap *= 2
        val n = ByteArray(newCap)
        copyOut(n, 0, size)
        buf = n
        head = 0
    }

    fun write(src: ByteBuffer) {
        var n = src.remaining()
        var tail = (head + size) % cap
        while (n > 0) {
            val chunk = minOf(n, cap - tail)
            src.get(buf, tail, chunk)
            tail = (tail + chunk) % cap
            n -= chunk
            size += chunk
        }
    }

    fun read(dst: ByteBuffer, count: Int) {
        var n = count
        while (n > 0) {
            val chunk = minOf(n, cap - head)
            dst.put(buf, head, chunk)
            head = (head + chunk) % cap
            n -= chunk
            size -= chunk
        }
    }

    fun drop(count: Int) {
        val n = minOf(count, size)
        if (cap > 0) head = (head + n) % cap
        size -= n
    }

    fun prependZeros(count: Int) {
        val newHead = ((head - count) % cap + cap) % cap
        var pos = newHead
        var n = count
        while (n > 0) {
            val chunk = minOf(n, cap - pos)
            java.util.Arrays.fill(buf, pos, pos + chunk, 0)
            pos = (pos + chunk) % cap
            n -= chunk
        }
        head = newHead
        size += count
    }

    private fun copyOut(dst: ByteArray, dstPos: Int, count: Int) {
        var n = count
        var src = head
        var d = dstPos
        while (n > 0) {
            val chunk = minOf(n, cap - src)
            System.arraycopy(buf, src, dst, d, chunk)
            src = (src + chunk) % cap
            d += chunk
            n -= chunk
        }
    }
}
