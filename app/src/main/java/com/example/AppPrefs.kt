package com.example

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object AppPrefs {
    private const val PREFS_NAME = "yt_music_prefs"
    private const val KEY_AD_BLOCK = "ad_block_enabled"
    private const val KEY_BG_PLAYBACK = "background_playback_enabled"

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    var adBlockEnabled: Boolean = true
        private set

    @Volatile
    var backgroundPlaybackEnabled: Boolean = true
        private set

    private val _adBlockEnabledFlow = MutableStateFlow(true)
    val adBlockEnabledFlow: StateFlow<Boolean> = _adBlockEnabledFlow.asStateFlow()

    private val _backgroundPlaybackEnabledFlow = MutableStateFlow(true)
    val backgroundPlaybackEnabledFlow: StateFlow<Boolean> = _backgroundPlaybackEnabledFlow.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val adBlock = sp.getBoolean(KEY_AD_BLOCK, true)
            val bgPlayback = sp.getBoolean(KEY_BG_PLAYBACK, true)
            adBlockEnabled = adBlock
            backgroundPlaybackEnabled = bgPlayback
            _adBlockEnabledFlow.value = adBlock
            _backgroundPlaybackEnabledFlow.value = bgPlayback
        }
    }

    fun setAdBlockEnabled(context: Context, enabled: Boolean) {
        init(context)
        adBlockEnabled = enabled
        _adBlockEnabledFlow.value = enabled
        prefs?.edit()?.putBoolean(KEY_AD_BLOCK, enabled)?.apply()
    }

    fun setBackgroundPlaybackEnabled(context: Context, enabled: Boolean) {
        init(context)
        backgroundPlaybackEnabled = enabled
        _backgroundPlaybackEnabledFlow.value = enabled
        prefs?.edit()?.putBoolean(KEY_BG_PLAYBACK, enabled)?.apply()
    }
}
