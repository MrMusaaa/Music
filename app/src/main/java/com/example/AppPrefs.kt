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
    private const val KEY_KEEP_PLAYING_OVER_APPS = "keep_playing_over_apps"
    private const val KEY_PAUSE_ON_CALL = "pause_on_call_enabled"
    private const val KEY_VOLUME_BOOST = "volume_boost_percent"

    const val MIN_VOLUME_BOOST = -50
    const val MAX_VOLUME_BOOST = 100
    const val DEFAULT_VOLUME_BOOST = 25

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    var adBlockEnabled: Boolean = true
        private set

    @Volatile
    var backgroundPlaybackEnabled: Boolean = true
        private set

    @Volatile
    var keepPlayingOverOtherApps: Boolean = false
        private set

    @Volatile
    var pauseOnPhoneCall: Boolean = true
        private set

    @Volatile
    var volumeBoostPercent: Int = DEFAULT_VOLUME_BOOST
        private set

    private val _adBlockEnabledFlow = MutableStateFlow(true)
    val adBlockEnabledFlow: StateFlow<Boolean> = _adBlockEnabledFlow.asStateFlow()

    private val _backgroundPlaybackEnabledFlow = MutableStateFlow(true)
    val backgroundPlaybackEnabledFlow: StateFlow<Boolean> = _backgroundPlaybackEnabledFlow.asStateFlow()

    private val _keepPlayingOverOtherAppsFlow = MutableStateFlow(false)
    val keepPlayingOverOtherAppsFlow: StateFlow<Boolean> = _keepPlayingOverOtherAppsFlow.asStateFlow()

    private val _pauseOnPhoneCallFlow = MutableStateFlow(true)
    val pauseOnPhoneCallFlow: StateFlow<Boolean> = _pauseOnPhoneCallFlow.asStateFlow()

    private val _volumeBoostPercentFlow = MutableStateFlow(DEFAULT_VOLUME_BOOST)
    val volumeBoostPercentFlow: StateFlow<Int> = _volumeBoostPercentFlow.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val adBlock = sp.getBoolean(KEY_AD_BLOCK, true)
            val bgPlayback = sp.getBoolean(KEY_BG_PLAYBACK, true)
            val keepPlaying = sp.getBoolean(KEY_KEEP_PLAYING_OVER_APPS, false)
            val pauseOnCall = sp.getBoolean(KEY_PAUSE_ON_CALL, true)
            val boost = sp.getInt(KEY_VOLUME_BOOST, DEFAULT_VOLUME_BOOST)
                .coerceIn(MIN_VOLUME_BOOST, MAX_VOLUME_BOOST)

            adBlockEnabled = adBlock
            backgroundPlaybackEnabled = bgPlayback
            keepPlayingOverOtherApps = keepPlaying
            pauseOnPhoneCall = pauseOnCall
            volumeBoostPercent = boost

            _adBlockEnabledFlow.value = adBlock
            _backgroundPlaybackEnabledFlow.value = bgPlayback
            _keepPlayingOverOtherAppsFlow.value = keepPlaying
            _pauseOnPhoneCallFlow.value = pauseOnCall
            _volumeBoostPercentFlow.value = boost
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

    fun setKeepPlayingOverOtherApps(context: Context, enabled: Boolean) {
        init(context)
        keepPlayingOverOtherApps = enabled
        _keepPlayingOverOtherAppsFlow.value = enabled
        prefs?.edit()?.putBoolean(KEY_KEEP_PLAYING_OVER_APPS, enabled)?.apply()
    }

    fun setPauseOnPhoneCall(context: Context, enabled: Boolean) {
        init(context)
        pauseOnPhoneCall = enabled
        _pauseOnPhoneCallFlow.value = enabled
        prefs?.edit()?.putBoolean(KEY_PAUSE_ON_CALL, enabled)?.apply()
    }

    fun setVolumeBoostPercent(context: Context, percent: Int) {
        init(context)
        val clamped = percent.coerceIn(MIN_VOLUME_BOOST, MAX_VOLUME_BOOST)
        volumeBoostPercent = clamped
        _volumeBoostPercentFlow.value = clamped
        prefs?.edit()?.putInt(KEY_VOLUME_BOOST, clamped)?.apply()
    }
}
