package com.example

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import java.net.URISyntaxException
import java.util.Locale

object UrlInterceptor {
    const val HOME_URL = "https://music.youtube.com"

    private val INTERNAL_HOSTS = setOf(
        "music.youtube.com",
        "accounts.google.com",
        "youtube.com",
        "m.youtube.com",
        "www.youtube.com",
        "youtu.be",
        "consent.youtube.com",
        "accounts.youtube.com",
        "myaccount.google.com",
        "gds.google.com",
    )

    private val BLOCKED_SCHEMES = setOf(
        "intent",
        "market",
        "vnd.youtube",
        "vnd.youtube.music",
        "youtube",
        "ytmusic",
    )

    private val GOOGLE_AUTH_PACKAGES = setOf(
        "com.google.android.gms",
        "com.google.android.googlequicksearchbox",
        "com.google.android.apps.auth",
        "com.google.android.apps.authenticator2",
    )

    private val GOOGLE_AUTH_SCHEMES = setOf(
        "fido",
        "googleauth",
        "google.accounts",
    )

    /**
     * Keeps music.youtube.com, accounts.google.com, youtube.com, and youtu.be inside the WebView.
     * Blocks official YouTube/YT Music/Play Store redirects while allowing Google Play Services /
     * Google App authentication intents (2FA, device prompts, passkeys) to open natively.
     *
     * @return true if the navigation was handled/blocked, false to let WebView load the URL.
     */
    fun shouldOverrideUrlLoading(view: WebView, rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return true

        val uri = try {
            Uri.parse(rawUrl)
        } catch (_: Exception) {
            return true
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return true

        if (scheme == "http" || scheme == "https") {
            return false
        }

        if (scheme == "about" || scheme == "blob" || scheme == "data" || scheme == "javascript") {
            return false
        }

        if (scheme in GOOGLE_AUTH_SCHEMES) {
            return launchExternalAuthIntent(view, Intent(Intent.ACTION_VIEW, uri))
        }

        if (scheme in BLOCKED_SCHEMES) {
            if (scheme == "intent" && tryLaunchGoogleAuthIntent(view, rawUrl)) {
                return true
            }
            val fallbackWebUrl = resolveWebFallback(rawUrl, uri, scheme)
            if (fallbackWebUrl != null) {
                view.loadUrl(fallbackWebUrl)
            }
            return true
        }

        return true
    }

    private fun tryLaunchGoogleAuthIntent(view: WebView, rawUrl: String): Boolean {
        val intent = try {
            Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
        } catch (_: URISyntaxException) {
            return false
        }

        val targetPackage = intent.`package`?.lowercase(Locale.ROOT)
        val isGoogleAuthPackage = targetPackage != null && targetPackage in GOOGLE_AUTH_PACKAGES

        if (!isGoogleAuthPackage) {
            return false
        }

        // Harden intent before handing off to Google app / Play Services.
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        return launchExternalAuthIntent(view, intent)
    }

    private fun launchExternalAuthIntent(view: WebView, intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            view.context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun resolveWebFallback(rawUrl: String, uri: Uri, scheme: String): String? {
        return when (scheme) {
            "intent" -> parseIntentFallback(rawUrl)
            "vnd.youtube", "vnd.youtube.music", "youtube", "ytmusic" -> parseYouTubeScheme(uri)
            "market" -> {
                if (rawUrl.contains("youtube.music", ignoreCase = true)) {
                    HOME_URL
                } else {
                    null
                }
            }
            else -> null
        }
    }

    private fun parseIntentFallback(rawUrl: String): String? {
        return try {
            val intent = Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
            val fallbackUrl = intent.getStringExtra("browser_fallback_url")
            if (!fallbackUrl.isNullOrBlank() &&
                (fallbackUrl.startsWith("https://", ignoreCase = true) ||
                    fallbackUrl.startsWith("http://", ignoreCase = true))
            ) {
                return fallbackUrl
            }

            val dataUri = intent.data ?: return null
            val dataScheme = dataUri.scheme?.lowercase(Locale.ROOT)
            if (dataScheme == "http" || dataScheme == "https") {
                return dataUri.toString()
            }

            val host = dataUri.host?.lowercase(Locale.ROOT)
            if (host != null && isInternalHost(host)) {
                val path = dataUri.encodedPath.orEmpty()
                val query = dataUri.encodedQuery?.let { "?$it" }.orEmpty()
                return "https://$host$path$query"
            }

            null
        } catch (_: URISyntaxException) {
            null
        }
    }

    private fun parseYouTubeScheme(uri: Uri): String? {
        val schemeSpecific = uri.schemeSpecificPart?.trimStart('/') ?: return HOME_URL
        if (schemeSpecific.isEmpty()) return HOME_URL

        val host = uri.host?.lowercase(Locale.ROOT)
        if (host != null && isInternalHost(host)) {
            val path = uri.encodedPath.orEmpty()
            val query = uri.encodedQuery?.let { "?$it" }.orEmpty()
            return "https://$host$path$query"
        }

        val videoId = uri.getQueryParameter("v")
        if (!videoId.isNullOrBlank()) {
            return "$HOME_URL/watch?v=${Uri.encode(videoId)}"
        }

        if (schemeSpecific.startsWith("watch", ignoreCase = true)) {
            return "$HOME_URL/$schemeSpecific"
        }

        val cleanId = schemeSpecific.substringBefore('?').substringBefore('/')
        if (cleanId.matches(Regex("^[A-Za-z0-9_-]{11}$"))) {
            return "$HOME_URL/watch?v=$cleanId"
        }

        return HOME_URL
    }

    fun isInternalHost(host: String): Boolean {
        val normalized = host.lowercase(Locale.ROOT)
        return INTERNAL_HOSTS.any { normalized == it || normalized.endsWith(".$it") }
    }

    fun isAuthUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = try {
            Uri.parse(rawUrl)
        } catch (_: Exception) {
            return false
        }
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        val path = uri.encodedPath.orEmpty().lowercase(Locale.ROOT)
        return host == "accounts.google.com" ||
            host.endsWith(".accounts.google.com") ||
            host == "accounts.youtube.com" ||
            host == "myaccount.google.com" ||
            host == "gds.google.com" ||
            host == "consent.youtube.com" ||
            path.contains("/signin") ||
            path.contains("/accountchooser")
    }
}
