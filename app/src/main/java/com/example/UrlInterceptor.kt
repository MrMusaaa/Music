package com.example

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

    /**
     * Intercepts external app redirects so music.youtube.com, accounts.google.com,
     * youtube.com, and youtu.be always stay inside the app WebView.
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
            // Keep YouTube Music, YouTube, youtu.be, Google accounts, and web pages inside WebView.
            return false
        }

        if (scheme == "about" || scheme == "blob" || scheme == "data" || scheme == "javascript") {
            return false
        }

        if (scheme in BLOCKED_SCHEMES) {
            val fallbackWebUrl = resolveWebFallback(rawUrl, uri, scheme)
            if (fallbackWebUrl != null) {
                view.loadUrl(fallbackWebUrl)
            }
            // Never launch official YouTube/YT Music app, Play Store, or Chrome.
            return true
        }

        // Block any other unknown app-scheme redirects from pulling the user out of the player.
        return true
    }

    private fun resolveWebFallback(rawUrl: String, uri: Uri, scheme: String): String? {
        return when (scheme) {
            "intent" -> parseIntentFallback(rawUrl)
            "vnd.youtube", "vnd.youtube.music", "youtube", "ytmusic" -> parseYouTubeScheme(uri)
            "market" -> {
                // Only redirect back to YouTube Music if it tries to push the YouTube Music app listing.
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

        // Handle vnd.youtube://VIDEO_ID format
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
}
