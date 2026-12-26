package com.example

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.util.AttributeSet
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.Locale

class BackgroundWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.webViewStyle,
) : WebView(context, attrs, defStyleAttr) {

    private var adBlockScriptHandler: ScriptHandler? = null
    private var visibilityScriptHandler: ScriptHandler? = null
    private var mediaBridgeScriptHandler: ScriptHandler? = null
    private var volumeScriptHandler: ScriptHandler? = null

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (AppPrefs.backgroundPlaybackEnabled) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configureForYouTubeMusic(mediaBridge: MediaBridge) {
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
        setBackgroundColor(Color.parseColor("#030303"))
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER

        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)

            // Keep default Android mobile UA; only remove "; wv" and "Version/X.X".
            val rawUa = userAgentString.orEmpty()
            val cleanedUa = rawUa
                .replace(WV_REGEX, "")
                .replace(VERSION_REGEX, "")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
            if (cleanedUa.isNotEmpty()) {
                userAgentString = cleanedUa
            }
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(this@BackgroundWebView, true)
        }

        addJavascriptInterface(mediaBridge, MediaBridge.JS_INTERFACE_NAME)
        syncDocumentStartScripts()
    }

    fun syncDocumentStartScripts() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            return
        }

        // Strictly scope JS injections to music.youtube.com so accounts.google.com
        // JSON/Fetch/Visibility APIs and BotGuard checks remain completely untouched.
        val allowedOrigins = setOf("https://music.youtube.com")

        adBlockScriptHandler?.remove()
        adBlockScriptHandler = WebViewCompat.addDocumentStartJavaScript(
            this,
            AdBlocker.buildInjectionScript(AppPrefs.adBlockEnabled),
            allowedOrigins,
        )

        visibilityScriptHandler?.remove()
        visibilityScriptHandler = WebViewCompat.addDocumentStartJavaScript(
            this,
            buildVisibilityOverrideScript(AppPrefs.backgroundPlaybackEnabled),
            allowedOrigins,
        )

        if (mediaBridgeScriptHandler == null) {
            mediaBridgeScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                this,
                MediaBridge.OBSERVER_SCRIPT,
                allowedOrigins,
            )
        }

        volumeScriptHandler?.remove()
        volumeScriptHandler = WebViewCompat.addDocumentStartJavaScript(
            this,
            buildVolumeScaleScript(VolumeBoostManager.htmlVolumeScaleFor(AppPrefs.volumeBoostPercent)),
            allowedOrigins,
        )
    }

    fun injectFallbackScripts(currentUrl: String?) {
        // Skip duplicate compilation/execution when native document-start scripts are supported.
        if (documentStartSupported) return
        if (!isMusicOrigin(currentUrl)) return
        evaluateJavascript(AdBlocker.buildInjectionScript(AppPrefs.adBlockEnabled), null)
        evaluateJavascript(buildVisibilityOverrideScript(AppPrefs.backgroundPlaybackEnabled), null)
        evaluateJavascript(MediaBridge.OBSERVER_SCRIPT, null)
        evaluateJavascript(
            buildVolumeScaleScript(VolumeBoostManager.htmlVolumeScaleFor(AppPrefs.volumeBoostPercent)),
            null,
        )
    }

    fun updateVolumeBoost(percent: Int, syncScripts: Boolean = true) {
        VolumeBoostManager.apply(percent)
        val scale = VolumeBoostManager.htmlVolumeScaleFor(percent)
        evaluateJavascript(
            """
            (function() {
              window.__ytmVolumeScale = $scale;
              if (typeof window.__ytmApplyVolumeScale === 'function') {
                window.__ytmApplyVolumeScale();
              }
            })();
            """.trimIndent(),
            null,
        )
        if (syncScripts) {
            syncDocumentStartScripts()
        }
    }

    fun updateAdBlockFlag(enabled: Boolean) {
        evaluateJavascript(AdBlocker.updateRuntimeFlagScript(enabled), null)
        syncDocumentStartScripts()
    }

    fun updateBackgroundPlaybackFlag(enabled: Boolean) {
        val flag = if (enabled) "true" else "false"
        evaluateJavascript("window.__ytmBgPlaybackEnabled = $flag;", null)
        syncDocumentStartScripts()
    }

    fun mediaPlay() {
        evaluateJavascript(
            """
            (function() {
              var video = document.querySelector('video');
              if (video && video.paused) {
                var p = video.play();
                if (p && typeof p.catch === 'function') p.catch(function(){});
                return;
              }
              var btn = document.querySelector('.play-pause-button, #play-pause-button, tp-yt-paper-icon-button.play-pause-button');
              if (btn && btn.getAttribute('aria-label')) {
                var label = btn.getAttribute('aria-label').toLowerCase();
                if (label.indexOf('play') !== -1 || label.indexOf('oynat') !== -1) {
                  btn.click();
                }
              }
            })();
            """.trimIndent(),
            null,
        )
    }

    fun mediaPause() {
        evaluateJavascript(
            """
            (function() {
              var video = document.querySelector('video');
              if (video && !video.paused) {
                video.pause();
                return;
              }
              var btn = document.querySelector('.play-pause-button, #play-pause-button, tp-yt-paper-icon-button.play-pause-button');
              if (btn && btn.getAttribute('aria-label')) {
                var label = btn.getAttribute('aria-label').toLowerCase();
                if (label.indexOf('pause') !== -1 || label.indexOf('duraklat') !== -1) {
                  btn.click();
                }
              }
            })();
            """.trimIndent(),
            null,
        )
    }

    fun mediaNext() {
        evaluateJavascript(
            """
            (function() {
              var btn = document.querySelector('.next-button, tp-yt-paper-icon-button.next-button');
              if (btn && typeof btn.click === 'function') {
                btn.click();
              }
            })();
            """.trimIndent(),
            null,
        )
    }

    fun mediaPrevious() {
        evaluateJavascript(
            """
            (function() {
              var btn = document.querySelector('.previous-button, tp-yt-paper-icon-button.previous-button');
              if (btn && typeof btn.click === 'function') {
                btn.click();
              }
            })();
            """.trimIndent(),
            null,
        )
    }

    fun releaseScripts() {
        adBlockScriptHandler?.remove()
        adBlockScriptHandler = null
        visibilityScriptHandler?.remove()
        visibilityScriptHandler = null
        mediaBridgeScriptHandler?.remove()
        mediaBridgeScriptHandler = null
        volumeScriptHandler?.remove()
        volumeScriptHandler = null
    }

    companion object {
        private val WV_REGEX = Regex(";\\s*wv")
        private val VERSION_REGEX = Regex("\\s*Version/\\d+(?:\\.\\d+)*")
        private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

        private val documentStartSupported: Boolean by lazy {
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        }

        fun isMusicOrigin(rawUrl: String?): Boolean {
            if (rawUrl.isNullOrBlank()) return false
            val host = try {
                Uri.parse(rawUrl).host?.lowercase(Locale.ROOT)
            } catch (_: Exception) {
                null
            } ?: return false
            return host == "music.youtube.com"
        }

        fun buildVolumeScaleScript(initialScale: Float): String {
            return """
                (function() {
                  window.__ytmVolumeScale = $initialScale;
                  function syncTimer() {
                    var needsPoll = typeof window.__ytmVolumeScale === 'number' && window.__ytmVolumeScale < 0.995;
                    if (needsPoll && !window.__ytmVolumeTimer) {
                      window.__ytmVolumeTimer = setInterval(applyVolume, 2000);
                    } else if (!needsPoll && window.__ytmVolumeTimer) {
                      clearInterval(window.__ytmVolumeTimer);
                      window.__ytmVolumeTimer = null;
                    }
                  }
                  function applyVolume() {
                    var target = window.__ytmVolumeScale;
                    if (typeof target !== 'number' || !isFinite(target)) return;
                    if (target < 0.5) target = 0.5;
                    if (target > 1.0) target = 1.0;
                    var els = document.querySelectorAll('video, audio');
                    for (var i = 0; i < els.length; i++) {
                      var el = els[i];
                      if (!el) continue;
                      if (Math.abs(el.volume - target) > 0.01) {
                        try { el.volume = target; } catch (e) {}
                      }
                    }
                    syncTimer();
                  }
                  window.__ytmApplyVolumeScale = applyVolume;
                  applyVolume();
                  if (window.__ytmVolumeHooked) return;
                  window.__ytmVolumeHooked = true;
                  document.addEventListener('play', applyVolume, true);
                  document.addEventListener('loadedmetadata', applyVolume, true);
                })();
            """.trimIndent()
        }

        fun buildVisibilityOverrideScript(enabled: Boolean): String {
            val flag = if (enabled) "true" else "false"
            return """
                (function() {
                  window.__ytmBgPlaybackEnabled = $flag;
                  if (window.__ytmVisibilityHooked) return;
                  window.__ytmVisibilityHooked = true;

                  try {
                    var origHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden')
                      || Object.getOwnPropertyDescriptor(document, 'hidden');
                    Object.defineProperty(document, 'hidden', {
                      configurable: true,
                      get: function() {
                        if (window.__ytmBgPlaybackEnabled) return false;
                        return origHiddenDesc && origHiddenDesc.get ? origHiddenDesc.get.call(document) : false;
                      }
                    });
                  } catch (e) {}

                  try {
                    var origStateDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState')
                      || Object.getOwnPropertyDescriptor(document, 'visibilityState');
                    Object.defineProperty(document, 'visibilityState', {
                      configurable: true,
                      get: function() {
                        if (window.__ytmBgPlaybackEnabled) return 'visible';
                        return origStateDesc && origStateDesc.get ? origStateDesc.get.call(document) : 'visible';
                      }
                    });
                  } catch (e) {}

                  try {
                    Object.defineProperty(document, 'webkitHidden', {
                      configurable: true,
                      get: function() { return window.__ytmBgPlaybackEnabled ? false : false; }
                    });
                    Object.defineProperty(document, 'webkitVisibilityState', {
                      configurable: true,
                      get: function() { return window.__ytmBgPlaybackEnabled ? 'visible' : 'visible'; }
                    });
                  } catch (e) {}

                  var blockedEvents = ['visibilitychange', 'webkitvisibilitychange', 'pagehide'];
                  for (var i = 0; i < blockedEvents.length; i++) {
                    var evtName = blockedEvents[i];
                    document.addEventListener(evtName, function(e) {
                      if (window.__ytmBgPlaybackEnabled) {
                        e.stopImmediatePropagation();
                        e.stopPropagation();
                      }
                    }, true);
                    window.addEventListener(evtName, function(e) {
                      if (window.__ytmBgPlaybackEnabled) {
                        e.stopImmediatePropagation();
                        e.stopPropagation();
                      }
                    }, true);
                  }
                })();
            """.trimIndent()
        }
    }
}
