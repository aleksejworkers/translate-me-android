package app.translateme.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import app.translateme.engine.Pcm
import kotlinx.coroutines.delay

class Speaker(context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    /** Returns when the sound has really ended; cancelling stops it at once. */
    suspend fun play(pcm: Pcm) {
        if (pcm.samples.isEmpty()) return
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(pcm.sampleRate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.samples.size * Float.SIZE_BYTES)
            .build()
        try {
            manager.requestAudioFocus(focus)
            track.write(pcm.samples, 0, pcm.samples.size, AudioTrack.WRITE_BLOCKING)
            track.play()
            // The position may stall when the output is taken away, so the wait is limited.
            var left = (pcm.seconds * 1000).toLong() + 2_000
            while (track.playbackHeadPosition < pcm.samples.size && left > 0) {
                delay(STEP_MS)
                left -= STEP_MS
            }
        } finally {
            track.release()
            manager.abandonAudioFocusRequest(focus)
        }
    }

    private companion object {
        const val STEP_MS = 30L
    }
}
