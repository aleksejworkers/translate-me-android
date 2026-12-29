package app.translateme.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.translateme.pipeline.MicrophoneException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

private const val RATE = 16_000
private const val CHUNK = RATE / 10

/** 100 ms portions of 16 kHz mono sound. The caller has already obtained RECORD_AUDIO. */
@SuppressLint("MissingPermission")
fun microphone(): Flow<FloatArray> = flow {
    val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), CHUNK * 2 * 5)
    val record = try {
        AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
    } catch (e: IllegalArgumentException) {
        throw MicrophoneException("not available: ${e.message}")
    }
    try {
        if (record.state != AudioRecord.STATE_INITIALIZED) throw MicrophoneException("not initialized")
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicrophoneException("busy")
        val buffer = ShortArray(CHUNK)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = record.read(buffer, 0, CHUNK)
            if (count < 0) throw MicrophoneException("read error $count")
            emit(FloatArray(count) { buffer[it] / 32768f })
        }
    } finally {
        record.release()
    }
    // Nothing is lost while the engine is still loading.
}.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)
