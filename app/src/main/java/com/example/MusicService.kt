package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

class MusicService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var notificationManager: NotificationManager
    private lateinit var audioManager: AudioManager
    private lateinit var mediaSession: MediaSessionCompat
    private var wakeLock: PowerManager.WakeLock? = null

    private var noisyReceiverRegistered = false
    private var isForegroundStarted = false
    private var pausedByPhoneCall = false
    private var lastObservedCallState = false
    private var modeChangedListener: Any? = null
    private var callModePollJob: Job? = null

    private var currentMetadata = TrackMetadata()
    private var cachedArtworkUrl: String = ""
    private var cachedArtworkBitmap: Bitmap? = null
    private var artworkJob: Job? = null

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (currentMetadata.isPlaying) {
                    MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
                    updatePlaybackStateOnly(false)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        AppPrefs.init(this)
        VolumeBoostManager.apply(AppPrefs.volumeBoostPercent)
        notificationManager = getSystemService(NotificationManager::class.java)
        audioManager = getSystemService(AudioManager::class.java)
        createNotificationChannel()

        val powerManager = getSystemService(PowerManager::class.java)
        wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "ytmusic:playback_wakelock",
        )?.apply {
            setReferenceCounted(false)
        }

        mediaSession = MediaSessionCompat(this, "YTMusicMediaSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    pausedByPhoneCall = false
                    MediaPlaybackHub.dispatch(MediaCommand.PLAY)
                    updatePlaybackStateOnly(true)
                }

                override fun onPause() {
                    pausedByPhoneCall = false
                    MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
                    updatePlaybackStateOnly(false)
                }

                override fun onSkipToNext() {
                    MediaPlaybackHub.dispatch(MediaCommand.NEXT)
                }

                override fun onSkipToPrevious() {
                    MediaPlaybackHub.dispatch(MediaCommand.PREVIOUS)
                }

                override fun onSeekTo(pos: Long) {
                    val safePos = if (currentMetadata.durationMs > 0L) {
                        pos.coerceIn(0L, currentMetadata.durationMs)
                    } else {
                        pos.coerceAtLeast(0L)
                    }
                    currentMetadata = currentMetadata.copy(positionMs = safePos)
                    MediaPlaybackHub.updateMetadata(currentMetadata)
                    updateMediaSession(currentMetadata, cachedArtworkBitmap)
                    MediaPlaybackHub.seekTo(safePos)
                }

                override fun onCustomAction(action: String?, extras: Bundle?) {
                    if (action == CUSTOM_ACTION_LIKE) {
                        toggleLikeFromNotification()
                    }
                }

                override fun onStop() {
                    shutdownPlaybackAndStop()
                }
            })
            isActive = true
        }

        registerNoisyReceiver()
        startCallModeMonitor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREV -> {
                ensureForeground()
                MediaPlaybackHub.dispatch(MediaCommand.PREVIOUS)
            }
            ACTION_PLAY_PAUSE -> {
                ensureForeground()
                pausedByPhoneCall = false
                if (currentMetadata.isPlaying) {
                    MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
                    updatePlaybackStateOnly(false)
                } else {
                    MediaPlaybackHub.dispatch(MediaCommand.PLAY)
                    updatePlaybackStateOnly(true)
                }
            }
            ACTION_NEXT -> {
                ensureForeground()
                MediaPlaybackHub.dispatch(MediaCommand.NEXT)
            }
            ACTION_LIKE -> {
                ensureForeground()
                toggleLikeFromNotification()
            }
            ACTION_CLOSE -> {
                shutdownPlaybackAndStop()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_ONLY -> {
                pausedByPhoneCall = false
                MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
                updatePlaybackStateOnly(false)
            }
            ACTION_UPDATE_METADATA -> {
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                val artist = intent.getStringExtra(EXTRA_ARTIST).orEmpty()
                val artworkUrl = intent.getStringExtra(EXTRA_ARTWORK_URL).orEmpty()
                val isPlaying = intent.getBooleanExtra(EXTRA_IS_PLAYING, false)
                val positionMs = intent.getLongExtra(EXTRA_POSITION_MS, 0L)
                val durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L)
                val isLiked = intent.getBooleanExtra(EXTRA_IS_LIKED, false)
                handleMetadataUpdate(
                    TrackMetadata(
                        title = title,
                        artist = artist,
                        artworkUrl = artworkUrl,
                        isPlaying = isPlaying,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        isLiked = isLiked,
                    )
                )
            }
            else -> {
                handleMetadataUpdate(MediaPlaybackHub.trackMetadata.value)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopCallModeMonitor()
        MediaPlaybackHub.setInPhoneCall(false)
        artworkJob?.cancel()
        serviceScope.cancel()
        unregisterNoisyReceiver()
        releaseWakeLock()
        mediaSession.isActive = false
        mediaSession.release()
        isForegroundStarted = false
        isRunning = false
        super.onDestroy()
    }

    private fun handleMetadataUpdate(newMetadata: TrackMetadata) {
        currentMetadata = newMetadata

        if (newMetadata.isPlaying && AppPrefs.backgroundPlaybackEnabled) {
            acquireWakeLock()
        } else {
            releaseWakeLock()
        }

        val effectiveArtwork = if (newMetadata.artworkUrl == cachedArtworkUrl) cachedArtworkBitmap else null
        updateMediaSession(newMetadata, effectiveArtwork)
        val notification = buildNotification(newMetadata, effectiveArtwork)
        promoteOrNotify(notification)

        if (newMetadata.artworkUrl.isNotBlank() && newMetadata.artworkUrl != cachedArtworkUrl) {
            fetchArtworkAsync(newMetadata.artworkUrl)
        } else if (newMetadata.artworkUrl.isBlank()) {
            cachedArtworkUrl = ""
            cachedArtworkBitmap = null
        }
    }

    private fun updatePlaybackStateOnly(isPlaying: Boolean) {
        val updated = currentMetadata.copy(isPlaying = isPlaying)
        MediaPlaybackHub.updateMetadata(updated)
        currentMetadata = updated

        if (isPlaying && AppPrefs.backgroundPlaybackEnabled) {
            acquireWakeLock()
        } else {
            releaseWakeLock()
        }

        updateMediaSession(updated, cachedArtworkBitmap)
        val notification = buildNotification(updated, cachedArtworkBitmap)
        promoteOrNotify(notification)
    }

    private fun toggleLikeFromNotification() {
        val updated = currentMetadata.copy(isLiked = !currentMetadata.isLiked)
        currentMetadata = updated
        MediaPlaybackHub.updateMetadata(updated)
        updateMediaSession(updated, cachedArtworkBitmap)
        val notification = buildNotification(updated, cachedArtworkBitmap)
        promoteOrNotify(notification)
        MediaPlaybackHub.dispatch(MediaCommand.TOGGLE_LIKE)
    }

    private fun ensureForeground() {
        if (!isForegroundStarted) {
            val notification = buildNotification(currentMetadata, cachedArtworkBitmap)
            promoteOrNotify(notification)
        }
    }

    private fun promoteOrNotify(notification: Notification) {
        if (!isForegroundStarted) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                isForegroundStarted = true
            } catch (_: Exception) {
                // Fallback safely if foreground promotion is restricted by OS state.
                notificationManager.notify(NOTIFICATION_ID, notification)
            }
        } else {
            notificationManager.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun updateMediaSession(metadata: TrackMetadata, artwork: Bitmap?) {
        val displayTitle = metadata.title.ifBlank { getString(R.string.default_track_title) }
        val displayArtist = metadata.artist.ifBlank { getString(R.string.default_track_artist) }

        val state = if (metadata.isPlaying) {
            PlaybackStateCompat.STATE_PLAYING
        } else {
            PlaybackStateCompat.STATE_PAUSED
        }

        val likeIcon = if (metadata.isLiked) {
            R.drawable.ic_thumb_up_filled
        } else {
            R.drawable.ic_thumb_up_outline
        }
        val likeLabel = if (metadata.isLiked) {
            getString(R.string.action_unlike)
        } else {
            getString(R.string.action_like)
        }

        val statePosition = if (metadata.positionMs >= 0L) {
            metadata.positionMs
        } else {
            PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN
        }

        val likeCustomAction = PlaybackStateCompat.CustomAction.Builder(
            CUSTOM_ACTION_LIKE,
            likeLabel,
            likeIcon,
        ).build()

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackStateCompat.ACTION_SEEK_TO or
                    PlaybackStateCompat.ACTION_STOP,
            )
            .addCustomAction(likeCustomAction)
            .setState(
                state,
                statePosition,
                if (metadata.isPlaying) 1f else 0f,
                SystemClock.elapsedRealtime(),
            )
            .build()
        mediaSession.setPlaybackState(playbackState)

        val metaBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, displayTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, displayArtist)

        if (metadata.durationMs > 0L) {
            metaBuilder.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, metadata.durationMs)
        }

        if (artwork != null) {
            metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artwork)
            metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, artwork)
        }
        mediaSession.setMetadata(metaBuilder.build())
    }

    private fun buildNotification(metadata: TrackMetadata, artwork: Bitmap?): Notification {
        val displayTitle = metadata.title.ifBlank { getString(R.string.default_track_title) }
        val displayArtist = metadata.artist.ifBlank { getString(R.string.default_track_artist) }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val prevPending = serviceActionPendingIntent(ACTION_PREV, REQUEST_PREV)
        val playPausePending = serviceActionPendingIntent(ACTION_PLAY_PAUSE, REQUEST_PLAY_PAUSE)
        val nextPending = serviceActionPendingIntent(ACTION_NEXT, REQUEST_NEXT)
        val likePending = serviceActionPendingIntent(ACTION_LIKE, REQUEST_LIKE)
        val closePending = serviceActionPendingIntent(ACTION_CLOSE, REQUEST_CLOSE)

        val playPauseIcon = if (metadata.isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val playPauseLabel = if (metadata.isPlaying) {
            getString(R.string.action_pause)
        } else {
            getString(R.string.action_play)
        }

        val likeIcon = if (metadata.isLiked) {
            R.drawable.ic_thumb_up_filled
        } else {
            R.drawable.ic_thumb_up_outline
        }
        val likeLabel = if (metadata.isLiked) {
            getString(R.string.action_unlike)
        } else {
            getString(R.string.action_like)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_notification)
            .setContentTitle(displayTitle)
            .setContentText(displayArtist)
            .setContentIntent(openAppPendingIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(metadata.isPlaying)
            .setShowWhen(false)
            .setColor(ContextCompat.getColor(this, R.color.ytm_red))
            .setDeleteIntent(closePending)
            .addAction(android.R.drawable.ic_media_previous, getString(R.string.action_previous), prevPending)
            .addAction(playPauseIcon, playPauseLabel, playPausePending)
            .addAction(android.R.drawable.ic_media_next, getString(R.string.action_next), nextPending)
            .addAction(likeIcon, likeLabel, likePending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.action_close), closePending)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2),
            )

        if (artwork != null) {
            builder.setLargeIcon(artwork)
        }

        return builder.build()
    }

    private fun serviceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, MusicService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun fetchArtworkAsync(urlString: String) {
        artworkJob?.cancel()
        artworkJob = serviceScope.launch {
            val bitmap = downloadBitmap(urlString) ?: return@launch
            withContext(Dispatchers.Main) {
                if (currentMetadata.artworkUrl == urlString) {
                    cachedArtworkUrl = urlString
                    cachedArtworkBitmap = bitmap
                    updateMediaSession(currentMetadata, bitmap)
                    val updated = buildNotification(currentMetadata, bitmap)
                    if (isForegroundStarted) {
                        notificationManager.notify(NOTIFICATION_ID, updated)
                    }
                }
            }
        }
    }

    private fun downloadBitmap(urlString: String): Bitmap? {
        if (!urlString.startsWith("https://", ignoreCase = true) &&
            !urlString.startsWith("http://", ignoreCase = true)
        ) {
            return null
        }

        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                instanceFollowRedirects = true
                doInput = true
            }
            connection.connect()
            if (connection.responseCode !in 200..299) {
                return null
            }
            connection.inputStream.use { stream ->
                val raw = BitmapFactory.decodeStream(stream) ?: return null
                scaleBitmapIfNeeded(raw, 512)
            }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun scaleBitmapIfNeeded(source: Bitmap, maxDimension: Int): Bitmap {
        val maxCurrent = maxOf(source.width, source.height)
        if (maxCurrent <= maxDimension) return source
        val ratio = maxDimension.toFloat() / maxCurrent.toFloat()
        val targetW = (source.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true).also {
            if (it !== source) source.recycle()
        }
    }

    private fun acquireWakeLock() {
        val lock = wakeLock ?: return
        if (!lock.isHeld) {
            // Timeout safety cap of 12 hours to avoid indefinite lock leaks.
            lock.acquire(12L * 60L * 60L * 1000L)
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        if (lock.isHeld) {
            try {
                lock.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        ContextCompat.registerReceiver(
            this,
            becomingNoisyReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        noisyReceiverRegistered = true
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        try {
            unregisterReceiver(becomingNoisyReceiver)
        } catch (_: Exception) {
        }
        noisyReceiverRegistered = false
    }

    private fun startCallModeMonitor() {
        // Initialize current state without pausing immediately unless already ringing/in call.
        handleAudioModeChanged(audioManager.mode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = AudioManager.OnModeChangedListener { mode ->
                handleAudioModeChanged(mode)
            }
            modeChangedListener = listener
            try {
                audioManager.addOnModeChangedListener(
                    ContextCompat.getMainExecutor(this),
                    listener,
                )
            } catch (_: Exception) {
                modeChangedListener = null
                startLegacyCallModePolling()
            }
        } else {
            startLegacyCallModePolling()
        }
    }

    private fun startLegacyCallModePolling() {
        callModePollJob?.cancel()
        callModePollJob = serviceScope.launch {
            while (isActive) {
                val mode = audioManager.mode
                withContext(Dispatchers.Main) {
                    handleAudioModeChanged(mode)
                }
                delay(1000L)
            }
        }
    }

    private fun stopCallModeMonitor() {
        callModePollJob?.cancel()
        callModePollJob = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = modeChangedListener as? AudioManager.OnModeChangedListener
            if (listener != null) {
                try {
                    audioManager.removeOnModeChangedListener(listener)
                } catch (_: Exception) {
                }
            }
        }
        modeChangedListener = null
    }

    private fun handleAudioModeChanged(mode: Int) {
        val inCall = mode == AudioManager.MODE_RINGTONE ||
            mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION

        if (inCall == lastObservedCallState) return
        lastObservedCallState = inCall

        MediaPlaybackHub.setInPhoneCall(inCall)

        if (!AppPrefs.pauseOnPhoneCall) {
            pausedByPhoneCall = false
            return
        }

        if (inCall) {
            if (currentMetadata.isPlaying) {
                pausedByPhoneCall = true
                MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
                updatePlaybackStateOnly(false)
            }
        } else {
            if (pausedByPhoneCall) {
                pausedByPhoneCall = false
                MediaPlaybackHub.dispatch(MediaCommand.PLAY)
                updatePlaybackStateOnly(true)
            }
        }
    }

    private fun shutdownPlaybackAndStop() {
        pausedByPhoneCall = false
        MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
        currentMetadata = currentMetadata.copy(isPlaying = false)
        MediaPlaybackHub.updateMetadata(currentMetadata)
        releaseWakeLock()
        mediaSession.isActive = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        isForegroundStarted = false
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "yt_music_playback"
        const val NOTIFICATION_ID = 1001

        const val ACTION_UPDATE_METADATA = "com.example.action.UPDATE_METADATA"
        const val ACTION_PREV = "com.example.action.PREV"
        const val ACTION_PLAY_PAUSE = "com.example.action.PLAY_PAUSE"
        const val ACTION_NEXT = "com.example.action.NEXT"
        const val ACTION_LIKE = "com.example.action.LIKE"
        const val ACTION_CLOSE = "com.example.action.CLOSE"
        const val ACTION_PAUSE_ONLY = "com.example.action.PAUSE_ONLY"
        const val CUSTOM_ACTION_LIKE = "com.example.custom.LIKE"

        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_ARTIST = "extra_artist"
        private const val EXTRA_ARTWORK_URL = "extra_artwork_url"
        private const val EXTRA_IS_PLAYING = "extra_is_playing"
        private const val EXTRA_POSITION_MS = "extra_position_ms"
        private const val EXTRA_DURATION_MS = "extra_duration_ms"
        private const val EXTRA_IS_LIKED = "extra_is_liked"

        private const val REQUEST_OPEN_APP = 10
        private const val REQUEST_PREV = 11
        private const val REQUEST_PLAY_PAUSE = 12
        private const val REQUEST_NEXT = 13
        private const val REQUEST_CLOSE = 14
        private const val REQUEST_LIKE = 15

        @Volatile
        var isRunning: Boolean = false
            private set

        fun startOrUpdate(context: Context, metadata: TrackMetadata) {
            if (!metadata.isPlaying && !isRunning) return
            val intent = Intent(context, MusicService::class.java).apply {
                action = ACTION_UPDATE_METADATA
                putExtra(EXTRA_TITLE, metadata.title)
                putExtra(EXTRA_ARTIST, metadata.artist)
                putExtra(EXTRA_ARTWORK_URL, metadata.artworkUrl)
                putExtra(EXTRA_IS_PLAYING, metadata.isPlaying)
                putExtra(EXTRA_POSITION_MS, metadata.positionMs)
                putExtra(EXTRA_DURATION_MS, metadata.durationMs)
                putExtra(EXTRA_IS_LIKED, metadata.isLiked)
            }
            try {
                if (metadata.isPlaying) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                // Ignore if OS rejects background service launch while app is not visible.
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, MusicService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
