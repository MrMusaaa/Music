package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import com.example.ui.theme.YTMusicTheme

class MainActivity : ComponentActivity() {

    private var webView: BackgroundWebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        AppPrefs.init(this)
        window.decorView.post {
            VolumeBoostManager.apply(AppPrefs.volumeBoostPercent)
        }

        val darkBarColor = Color.parseColor("#030303")
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(darkBarColor),
            navigationBarStyle = SystemBarStyle.dark(darkBarColor),
        )
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        setContent {
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
                onResult = { /* Handled gracefully; media notification posts when permitted. */ },
            )

            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            YTMusicTheme {
                MusicScreen(
                    onMoveToBack = { moveTaskToBack(true) },
                    onWebViewReady = { wv -> webView = wv },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        webView?.resumeTimers()
    }

    override fun onPause() {
        // Intentionally do NOT call webView.onPause() or webView.pauseTimers()
        // when background playback is enabled so audio never stops on screen off or app switch.
        if (!AppPrefs.backgroundPlaybackEnabled) {
            webView?.onPause()
        }
        super.onPause()
    }

    override fun onStop() {
        // Keep WebView JS timers and media playback alive when background playback is active.
        try {
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) {
            webView?.let { wv ->
                MediaPlaybackHub.detachWebView(wv)
                wv.releaseScripts()
                wv.destroy()
            }
            webView = null
            MusicService.stop(this)
            VolumeBoostManager.release()
        }
        super.onDestroy()
    }
}
