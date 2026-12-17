package com.stlyz.jaenal

import android.media.AudioManager
import android.media.ToneGenerator

/**
 * Audible bell (`BEL`, `0x07`).
 *
 * No asset is shipped: the platform already has a short notification beep, and
 * one line of `ToneGenerator` beats a 4 KB WAV plus a `SoundPool` to keep
 * loaded. A device with no audio route (or no audio HAL at all, which happens on
 * stripped emulator images) degrades to silence instead of throwing.
 */
class BellSound {

    private var generator: ToneGenerator? = runCatching {
        @Suppress("DEPRECATION")
        ToneGenerator(AudioManager.STREAM_NOTIFICATION, VOLUME)
    }.getOrNull()

    fun play() {
        val tone = generator ?: return
        runCatching { tone.startTone(ToneGenerator.TONE_PROP_BEEP2, DURATION_MS) }
    }

    fun release() {
        runCatching { generator?.release() }
        generator = null
    }

    private companion object {
        const val VOLUME = 60
        const val DURATION_MS = 90
    }
}
