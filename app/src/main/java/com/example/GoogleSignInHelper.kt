package com.example

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent

object GoogleSignInHelper {
    const val GOOGLE_SIGN_IN_URL =
        "https://accounts.google.com/AccountChooser?service=youtube&uilel=3&passive=false&hl=tr&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26hl%3Dtr%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F"

    const val IN_APP_SIGN_IN_URL =
        "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=false&hl=tr&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26hl%3Dtr%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F"

    /**
     * Opens Google's Account Chooser inside a dark Chrome Custom Tab matching the native
     * "Google ile oturum açın — Bir hesap seçin" experience from the user's device accounts.
     */
    fun openChromeAccountPicker(context: Context, url: String = GOOGLE_SIGN_IN_URL) {
        val uri = Uri.parse(url)
        val darkBar = Color.parseColor("#030303")
        val colorScheme = CustomTabColorSchemeParams.Builder()
            .setToolbarColor(darkBar)
            .setNavigationBarColor(darkBar)
            .setSecondaryToolbarColor(darkBar)
            .build()

        val customTabsIntent = CustomTabsIntent.Builder()
            .setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
            .setDefaultColorSchemeParams(colorScheme)
            .setShowTitle(true)
            .setUrlBarHidingEnabled(false)
            .build()

        // Prefer Chrome so the user's saved Google accounts appear directly.
        try {
            customTabsIntent.intent.setPackage("com.android.chrome")
            customTabsIntent.launchUrl(context, uri)
            return
        } catch (_: ActivityNotFoundException) {
            customTabsIntent.intent.setPackage(null)
        } catch (_: Exception) {
            customTabsIntent.intent.setPackage(null)
        }

        // Fall back to default Custom Tab provider or browser.
        try {
            customTabsIntent.launchUrl(context, uri)
        } catch (_: Exception) {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Opens Google Account Chooser inside the app WebView so session cookies persist for YT Music.
     */
    fun openInAppGoogleSignIn(webView: BackgroundWebView?) {
        webView?.loadUrl(IN_APP_SIGN_IN_URL)
    }
}
