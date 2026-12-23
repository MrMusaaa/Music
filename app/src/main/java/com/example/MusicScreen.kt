package com.example

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.os.Message
import android.provider.Settings
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.YtmGearOverlay
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MusicScreen(
    onMoveToBack: () -> Unit,
    onWebViewReady: (BackgroundWebView) -> Unit,
) {
    val context = LocalContext.current
    val adBlockEnabled by AppPrefs.adBlockEnabledFlow.collectAsStateWithLifecycle()
    val bgPlaybackEnabled by AppPrefs.backgroundPlaybackEnabledFlow.collectAsStateWithLifecycle()
    val keepPlayingOverApps by AppPrefs.keepPlayingOverOtherAppsFlow.collectAsStateWithLifecycle()
    val pauseOnPhoneCall by AppPrefs.pauseOnPhoneCallFlow.collectAsStateWithLifecycle()
    val volumeBoostPercent by AppPrefs.volumeBoostPercentFlow.collectAsStateWithLifecycle()

    var webViewRef by remember { mutableStateOf<BackgroundWebView?>(null) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showSplash by remember { mutableStateOf(true) }
    var isOfflineError by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isPageLoading by remember { mutableStateOf(true) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(Unit) {
        delay(1600L)
        showSplash = false
    }

    val mediaBridge = remember {
        MediaBridge { metadata ->
            if (AppPrefs.backgroundPlaybackEnabled && (metadata.isPlaying || MusicService.isRunning)) {
                MusicService.startOrUpdate(context, metadata)
            } else if (!AppPrefs.backgroundPlaybackEnabled && !metadata.isPlaying) {
                MusicService.stop(context)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                MediaPlaybackHub.detachWebView(wv)
            }
        }
    }

    BackHandler(enabled = true) {
        when {
            showClearDialog -> showClearDialog = false
            showSettingsSheet -> showSettingsSheet = false
            webViewRef?.canGoBack() == true -> webViewRef?.goBack()
            else -> onMoveToBack()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("music_webview"),
            factory = { ctx ->
                BackgroundWebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    configureForYouTubeMusic(mediaBridge)

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString()
                            if (AdBlocker.shouldBlockRequest(reqUrl)) {
                                return AdBlocker.emptyResponse()
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            if (view == null) return false
                            return UrlInterceptor.shouldOverrideUrlLoading(
                                view,
                                request?.url?.toString(),
                            )
                        }

                        @Deprecated("Deprecated in Java")
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            url: String?,
                        ): Boolean {
                            if (view == null) return false
                            return UrlInterceptor.shouldOverrideUrlLoading(view, url)
                        }

                        override fun onPageStarted(
                            view: WebView?,
                            url: String?,
                            favicon: Bitmap?,
                        ) {
                            super.onPageStarted(view, url, favicon)
                            AdBlocker.isAuthFlowActive = UrlInterceptor.isAuthUrl(url)
                            isPageLoading = true
                            isOfflineError = false
                            (view as? BackgroundWebView)?.injectFallbackScripts(url)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            val inAuth = UrlInterceptor.isAuthUrl(url)
                            AdBlocker.isAuthFlowActive = inAuth
                            isPageLoading = false
                            showSplash = false
                            if (!inAuth) {
                                (view as? BackgroundWebView)?.injectFallbackScripts(url)
                            }
                            CookieManager.getInstance().flush()
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                val code = error?.errorCode ?: 0
                                if (code == ERROR_HOST_LOOKUP ||
                                    code == ERROR_CONNECT ||
                                    code == ERROR_TIMEOUT ||
                                    code == ERROR_IO
                                ) {
                                    isOfflineError = true
                                    isPageLoading = false
                                    showSplash = false
                                }
                            }
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            super.onProgressChanged(view, newProgress)
                            loadProgress = newProgress
                            if (newProgress >= 100) {
                                isPageLoading = false
                            }
                        }

                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: Message?,
                        ): Boolean {
                            val href = view?.hitTestResult?.extra
                            if (!href.isNullOrBlank() && !UrlInterceptor.shouldOverrideUrlLoading(view, href)) {
                                view.loadUrl(href)
                            }
                            return false
                        }
                    }

                    webViewRef = this
                    MediaPlaybackHub.attachWebView(this)
                    onWebViewReady(this)
                    loadUrl(UrlInterceptor.HOME_URL)
                }
            },
        )

        if (isPageLoading && loadProgress in 1..99 && !showSplash) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .align(Alignment.TopCenter),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.background.copy(alpha = 0f),
            )
        }

        AnimatedVisibility(
            visible = isOfflineError,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(180)),
        ) {
            OfflineOverlay(
                onRetry = {
                    isOfflineError = false
                    webViewRef?.let { wv ->
                        if (wv.url.isNullOrBlank()) {
                            wv.loadUrl(UrlInterceptor.HOME_URL)
                        } else {
                            wv.reload()
                        }
                    }
                },
            )
        }

        IconButton(
            onClick = { showSettingsSheet = true },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 4.dp, end = 4.dp)
                .testTag("settings_button"),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(YtmGearOverlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = stringResource(R.string.settings_content_description),
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = showSplash,
            enter = fadeIn(tween(0)),
            exit = fadeOut(tween(320)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_yt_music_logo),
                    contentDescription = stringResource(R.string.splash_logo_desc),
                    modifier = Modifier.size(88.dp),
                )
            }
        }
    }

    if (showSettingsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSettingsSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            modifier = Modifier.testTag("settings_sheet"),
        ) {
            SettingsSheetContent(
                adBlockEnabled = adBlockEnabled,
                backgroundPlaybackEnabled = bgPlaybackEnabled,
                keepPlayingOverApps = keepPlayingOverApps,
                pauseOnPhoneCall = pauseOnPhoneCall,
                volumeBoostPercent = volumeBoostPercent,
                onAdBlockToggle = { enabled ->
                    AppPrefs.setAdBlockEnabled(context, enabled)
                    webViewRef?.let { wv ->
                        wv.updateAdBlockFlag(enabled)
                        wv.reload()
                    }
                },
                onBackgroundPlaybackToggle = { enabled ->
                    AppPrefs.setBackgroundPlaybackEnabled(context, enabled)
                    webViewRef?.updateBackgroundPlaybackFlag(enabled)
                    val meta = MediaPlaybackHub.trackMetadata.value
                    if (enabled && meta.isPlaying) {
                        MusicService.startOrUpdate(context, meta)
                    } else if (!enabled) {
                        MusicService.stop(context)
                    }
                },
                onPauseOnCallToggle = { enabled ->
                    AppPrefs.setPauseOnPhoneCall(context, enabled)
                },
                onKeepPlayingToggle = { enabled ->
                    AppPrefs.setKeepPlayingOverOtherApps(context, enabled)
                    webViewRef?.updateKeepPlayingFlag(enabled)
                },
                onOpenSoundSettings = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
                    } catch (_: Exception) {
                        try {
                            context.startActivity(Intent(Settings.ACTION_SETTINGS))
                        } catch (_: Exception) {
                        }
                    }
                },
                onVolumeBoostChange = { percent ->
                    AppPrefs.setVolumeBoostPercent(context, percent)
                    webViewRef?.updateVolumeBoost(percent)
                    VolumeBoostManager.apply(percent)
                },
                onRequestGoogleSignIn = {
                    showSettingsSheet = false
                    isOfflineError = false
                    GoogleSignInHelper.openInAppGoogleSignIn(webViewRef)
                },
                onReloadPage = {
                    showSettingsSheet = false
                    isOfflineError = false
                    webViewRef?.reload()
                },
                onRequestClearData = {
                    showClearDialog = true
                },
            )
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = stringResource(R.string.clear_data_dialog_title),
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.clear_data_dialog_message),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        showSettingsSheet = false
                        isOfflineError = false
                        clearCacheAndSession(webViewRef) {
                            MediaPlaybackHub.resetMetadata()
                            MusicService.stop(context)
                        }
                    },
                    modifier = Modifier.testTag("confirm_clear_data_button"),
                ) {
                    Text(
                        text = stringResource(R.string.clear_data_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearDialog = false },
                    modifier = Modifier.testTag("cancel_clear_data_button"),
                ) {
                    Text(
                        text = stringResource(R.string.clear_data_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }
}

@Composable
private fun SettingsSheetContent(
    adBlockEnabled: Boolean,
    backgroundPlaybackEnabled: Boolean,
    keepPlayingOverApps: Boolean,
    pauseOnPhoneCall: Boolean,
    volumeBoostPercent: Int,
    onAdBlockToggle: (Boolean) -> Unit,
    onBackgroundPlaybackToggle: (Boolean) -> Unit,
    onPauseOnCallToggle: (Boolean) -> Unit,
    onKeepPlayingToggle: (Boolean) -> Unit,
    onOpenSoundSettings: () -> Unit,
    onVolumeBoostChange: (Int) -> Unit,
    onRequestGoogleSignIn: () -> Unit,
    onReloadPage: () -> Unit,
    onRequestClearData: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(id = R.drawable.ic_yt_music_logo),
                    contentDescription = stringResource(R.string.splash_logo_desc),
                    modifier = Modifier.size(28.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(100.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_sheet_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(8.dp))

        SettingsSwitchRow(
            icon = Icons.Rounded.Shield,
            title = stringResource(R.string.setting_ad_block_title),
            description = stringResource(R.string.setting_ad_block_desc),
            checked = adBlockEnabled,
            switchTestTag = "ad_block_switch",
            onCheckedChange = onAdBlockToggle,
        )

        SettingsSwitchRow(
            icon = Icons.Rounded.Headphones,
            title = stringResource(R.string.setting_background_playback_title),
            description = stringResource(R.string.setting_background_playback_desc),
            checked = backgroundPlaybackEnabled,
            switchTestTag = "background_playback_switch",
            onCheckedChange = onBackgroundPlaybackToggle,
        )

        SettingsSwitchRow(
            icon = Icons.Rounded.PhoneInTalk,
            title = stringResource(R.string.setting_pause_on_call_title),
            description = stringResource(R.string.setting_pause_on_call_desc),
            checked = pauseOnPhoneCall,
            switchTestTag = "pause_on_call_switch",
            onCheckedChange = onPauseOnCallToggle,
        )

        SettingsSwitchRow(
            icon = Icons.Rounded.MusicNote,
            title = stringResource(R.string.setting_keep_playing_title),
            description = stringResource(R.string.setting_keep_playing_desc),
            checked = keepPlayingOverApps,
            switchTestTag = "keep_playing_switch",
            onCheckedChange = onKeepPlayingToggle,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpenSoundSettings)
                .padding(vertical = 12.dp, horizontal = 4.dp)
                .testTag("open_sound_settings_button"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = stringResource(R.string.setting_multi_sound_title),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.setting_multi_sound_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.setting_multi_sound_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(12.dp))

        VolumeBoostSection(
            percent = volumeBoostPercent,
            onPercentChange = onVolumeBoostChange,
        )

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(8.dp))

        SettingsActionRow(
            icon = Icons.AutoMirrored.Rounded.Login,
            title = stringResource(R.string.setting_google_sign_in),
            tint = MaterialTheme.colorScheme.onSurface,
            testTag = "google_sign_in_button",
            onClick = onRequestGoogleSignIn,
        )

        SettingsActionRow(
            icon = Icons.Rounded.Refresh,
            title = stringResource(R.string.setting_reload_page),
            tint = MaterialTheme.colorScheme.onSurface,
            testTag = "reload_page_button",
            onClick = onReloadPage,
        )

        SettingsActionRow(
            icon = Icons.Rounded.DeleteOutline,
            title = stringResource(R.string.setting_clear_data),
            tint = MaterialTheme.colorScheme.error,
            testTag = "clear_data_button",
            onClick = onRequestClearData,
        )
    }
}

@Composable
private fun VolumeBoostSection(
    percent: Int,
    onPercentChange: (Int) -> Unit,
) {
    val labelText = when {
        percent > 0 -> "+%$percent"
        percent < 0 -> "-%${-percent}"
        else -> "%0"
    }
    val volumeIcon = if (percent < 0) Icons.Rounded.VolumeDown else Icons.Rounded.VolumeUp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = volumeIcon,
                contentDescription = stringResource(R.string.setting_volume_boost_title),
                tint = if (percent > 0) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(24.dp),
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.setting_volume_boost_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.setting_volume_boost_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Surface(
                color = if (percent > 0) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                shape = RoundedCornerShape(100.dp),
            ) {
                Text(
                    text = labelText,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = if (percent > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Slider(
            value = percent.toFloat(),
            onValueChange = { raw ->
                val snapped = (raw / 5f).roundToInt() * 5
                val clamped = snapped.coerceIn(AppPrefs.MIN_VOLUME_BOOST, AppPrefs.MAX_VOLUME_BOOST)
                if (clamped != percent) {
                    onPercentChange(clamped)
                }
            },
            valueRange = AppPrefs.MIN_VOLUME_BOOST.toFloat()..AppPrefs.MAX_VOLUME_BOOST.toFloat(),
            steps = 29,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("volume_boost_slider"),
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                activeTickColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.4f),
                inactiveTickColor = MaterialTheme.colorScheme.outline,
            ),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.setting_volume_min),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (percent != AppPrefs.DEFAULT_VOLUME_BOOST) {
                TextButton(
                    onClick = { onPercentChange(AppPrefs.DEFAULT_VOLUME_BOOST) },
                    modifier = Modifier.testTag("volume_boost_reset_button"),
                ) {
                    Text(
                        text = stringResource(R.string.setting_volume_reset),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.setting_volume_normal),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = stringResource(R.string.setting_volume_max),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (percent > 50) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.setting_volume_high_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    switchTestTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTestTag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                uncheckedBorderColor = MaterialTheme.colorScheme.outline,
            ),
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    tint: androidx.compose.ui.graphics.Color,
    testTag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = tint,
        )
    }
}

@Composable
private fun OfflineOverlay(onRetry: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.WifiOff,
                contentDescription = stringResource(R.string.offline_title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(48.dp),
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.offline_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.offline_desc),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = onRetry,
                shape = RoundedCornerShape(100.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier.testTag("retry_button"),
            ) {
                Text(
                    text = stringResource(R.string.retry),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private fun clearCacheAndSession(
    webView: BackgroundWebView?,
    onCleared: () -> Unit,
) {
    try {
        WebStorage.getInstance().deleteAllData()
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies {
            cookieManager.flush()
            onCleared()
            webView?.let { wv ->
                wv.clearCache(true)
                wv.clearHistory()
                wv.clearFormData()
                wv.loadUrl(UrlInterceptor.HOME_URL)
            }
        }
    } catch (_: Exception) {
        onCleared()
        webView?.let { wv ->
            wv.clearCache(true)
            wv.clearHistory()
            wv.clearFormData()
            wv.loadUrl(UrlInterceptor.HOME_URL)
        }
    }
}
