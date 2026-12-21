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
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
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
    private var audioFocusRequest: AudioFocusRequest? = null

    private var noisyReceiverRegistered = false
    private var isForegroundStarted = false
    private var hasAudioFocus = false
    private var resumeOnFocusGain = false

    private var currentMetadata = TrackMetadata()
    private var cachedArtworkUrl: String = ""
    private var cachedArtworkBitmap: Bitmap? = null
    private var artworkJob: Job? = null

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                hasAudioFocus = false
                if (currentMetadata.isPlaying) {
                    MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
                    updatePlaybackStateOnly(false)
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (currentMetadata.isPlaying) {
                    resumeOnFocusGain = true
                    MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
                    updatePlaybackStateOnly(false)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                if (resumeOnFocusGain && AppPrefs.backgroundPlaybackEnabled) {
                    resumeOnFocusGain = false
                    MediaPlaybackHub.dispatch(MediaCommand.PLAY)
                    updatePlaybackStateOnly(true)
                }
            }
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                resumeOnFocusGain = false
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
                    requestAudioFocusIfNeeded()
                    MediaPlaybackHub.dispatch(MediaCommand.PLAY)
                    updatePlaybackStateOnly(true)
                }

                override fun onPause() {
                    resumeOnFocusGain = false
                    MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
                    updatePlaybackStateOnly(false)
                }

                override fun onSkipToNext() {
                    MediaPlaybackHub.dispatch(MediaCommand.NEXT)
                }

                override fun onSkipToPrevious() {
                    MediaPlaybackHub.dispatch(MediaCommand.PREVIOUS)
                }

                override fun onStop() {
                    shutdownPlaybackAndStop()
                }
            })
            isActive = true
        }

        registerNoisyReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREV -> {
                ensureForeground()
                MediaPlaybackHub.dispatch(MediaCommand.PREVIOUS)
            }
            ACTION_PLAY_PAUSE -> {
                ensureForeground()
                if (currentMetadata.isPlaying) {
                    resumeOnFocusGain = false
                    MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
                    updatePlaybackStateOnly(false)
                } else {
                    requestAudioFocusIfNeeded()
                    MediaPlaybackHub.dispatch(MediaCommand.PLAY)
                    updatePlaybackStateOnly(true)
                }
            }
            ACTION_NEXT -> {
                ensureForeground()
                MediaPlaybackHub.dispatch(MediaCommand.NEXT)
            }
            ACTION_CLOSE -> {
                shutdownPlaybackAndStop()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_ONLY -> {
                resumeOnFocusGain = false
                MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
                updatePlaybackStateOnly(false)
            }
            ACTION_UPDATE_METADATA -> {
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                val artist = intent.getStringExtra(EXTRA_ARTIST).orEmpty()
                val artworkUrl = intent.getStringExtra(EXTRA_ARTWORK_URL).orEmpty()
                val isPlaying = intent.getBooleanExtra(EXTRA_IS_PLAYING, false)
                handleMetadataUpdate(
                    TrackMetadata(
                        title = title,
                        artist = artist,
                        artworkUrl = artworkUrl,
                        isPlaying = isPlaying,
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
        artworkJob?.cancel()
        serviceScope.cancel()
        unregisterNoisyReceiver()
        releaseWakeLock()
        abandonAudioFocus()
        mediaSession.isActive = false
        mediaSession.release()
        isForegroundStarted = false
        isRunning = false
        super.onDestroy()
    }

    private fun handleMetadataUpdate(newMetadata: TrackMetadata) {
        val wasPlaying = currentMetadata.isPlaying
        currentMetadata = newMetadata

        if (newMetadata.isPlaying && AppPrefs.backgroundPlaybackEnabled) {
            requestAudioFocusIfNeeded()
            acquireWakeLock()
        } else {
            releaseWakeLock()
            if (!newMetadata.isPlaying && wasPlaying && !resumeOnFocusGain) {
                abandonAudioFocus()
            }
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

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackStateCompat.ACTION_STOP,
            )
            .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, if (metadata.isPlaying) 1f else 0f)
            .build()
        mediaSession.setPlaybackState(playbackState)

        val metaBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, displayTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, displayArtist)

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

    private fun requestAudioFocusIfNeeded() {
        if (hasAudioFocus) return
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
            audioFocusRequest = request
            audioManager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            )
        }
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusChangeListener)
        }
        hasAudioFocus = false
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

    private fun shutdownPlaybackAndStop() {
        resumeOnFocusGain = false
        MediaPlaybackHub.dispatch(MediaCommand.PAUSE)
        currentMetadata = currentMetadata.copy(isPlaying = false)
        MediaPlaybackHub.updateMetadata(currentMetadata)
        releaseWakeLock()
        abandonAudioFocus()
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
        const val ACTION_CLOSE = "com.example.action.CLOSE"
        const val ACTION_PAUSE_ONLY = "com.example.action.PAUSE_ONLY"

        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_ARTIST = "extra_artist"
        private const val EXTRA_ARTWORK_URL = "extra_artwork_url"
        private const val EXTRA_IS_PLAYING = "extra_is_playing"

        private const val REQUEST_OPEN_APP = 10
        private const val REQUEST_PREV = 11
        private const val REQUEST_PLAY_PAUSE = 12
        private const val REQUEST_NEXT = 13
        private const val REQUEST_CLOSE = 14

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
