package com.example

import android.media.audiofx.LoudnessEnhancer

/**
 * Manages audio output boost using Android's native LoudnessEnhancer (CORS-free)
 * for values above 0% and provides the HTML5 media volume scale for -50%..0%.
 */
object VolumeBoostManager {
    private var loudnessEnhancer: LoudnessEnhancer? = null

    /**
     * Converts boost percent (-50..+100) into HTML5 element volume scale (0.50..1.00).
     * Positive boost keeps element volume at 1.0 and applies native gain via LoudnessEnhancer.
     */
    fun htmlVolumeScaleFor(percent: Int): Float {
        val clamped = percent.coerceIn(AppPrefs.MIN_VOLUME_BOOST, AppPrefs.MAX_VOLUME_BOOST)
        return if (clamped >= 0) {
            1.0f
        } else {
            ((100 + clamped) / 100f).coerceIn(0.5f, 1.0f)
        }
    }

    /**
     * Maps +1%..+100% into millibels (mB).
     * +25% -> +300 mB (+3.0 dB), +50% -> +600 mB (+6.0 dB), +100% -> +1200 mB (+12.0 dB).
     */
    private fun gainMbFor(percent: Int): Int {
        val clamped = percent.coerceIn(0, AppPrefs.MAX_VOLUME_BOOST)
        return clamped * 12
    }

    @Synchronized
    fun apply(percent: Int) {
        val clamped = percent.coerceIn(AppPrefs.MIN_VOLUME_BOOST, AppPrefs.MAX_VOLUME_BOOST)
        if (clamped <= 0) {
            try {
                loudnessEnhancer?.setTargetGain(0)
                loudnessEnhancer?.enabled = false
            } catch (_: Exception) {
            }
            return
        }

        val gainMb = gainMbFor(clamped)
        try {
            val enhancer = loudnessEnhancer ?: LoudnessEnhancer(0).also {
                loudnessEnhancer = it
            }
            enhancer.setTargetGain(gainMb)
            enhancer.enabled = true
        } catch (_: Exception) {
            // Device/emulator audio HAL may not support global session 0; fail gracefully.
            release()
        }
    }

    @Synchronized
    fun release() {
        try {
            loudnessEnhancer?.enabled = false
            loudnessEnhancer?.release()
        } catch (_: Exception) {
        } finally {
            loudnessEnhancer = null
        }
    }
}
