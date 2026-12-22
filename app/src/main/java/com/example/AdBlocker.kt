package com.example

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.util.Locale

object AdBlocker {

    private val BLOCKED_HOSTS = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "google-analytics.com",
        "googletagmanager.com",
    )

    private val BLOCKED_PATHS = listOf(
        "/api/stats/ads",
        "/pagead/",
        "/ptracking",
        "/get_midroll_info",
    )

    @Volatile
    var isAuthFlowActive: Boolean = false

    private val AUTH_HOSTS = setOf(
        "accounts.google.com",
        "accounts.youtube.com",
        "myaccount.google.com",
        "gds.google.com",
        "consent.youtube.com",
        "ogs.google.com",
        "ssl.gstatic.com",
        "accounts.gstatic.com",
    )

    fun shouldBlockRequest(url: String?): Boolean {
        if (!AppPrefs.adBlockEnabled || isAuthFlowActive || url.isNullOrBlank()) return false

        val uri = try {
            Uri.parse(url)
        } catch (_: Exception) {
            return false
        }

        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        val pathAndQuery = (uri.encodedPath.orEmpty() + (uri.encodedQuery?.let { "?$it" }.orEmpty()))
            .lowercase(Locale.ROOT)

        // Never interfere with Google Sign-In / account / cookie handshake endpoints.
        if (AUTH_HOSTS.any { authHost -> host == authHost || host.endsWith(".$authHost") }) {
            return false
        }
        if (pathAndQuery.contains("/signin") || pathAndQuery.contains("/accountchooser") || pathAndQuery.contains("setsid")) {
            return false
        }

        // Never block googlevideo.com media streams so playback always works.
        if (host == "googlevideo.com" || host.endsWith(".googlevideo.com")) {
            return false
        }

        // Never block normal player API requests at the network layer.
        if (pathAndQuery.contains("/youtubei/v1/player") && !isBlockedPath(pathAndQuery)) {
            return false
        }

        if (isBlockedHost(host)) {
            return true
        }

        return isBlockedPath(pathAndQuery)
    }

    private fun isBlockedHost(host: String): Boolean {
        return BLOCKED_HOSTS.any { blocked ->
            host == blocked || host.endsWith(".$blocked")
        }
    }

    private fun isBlockedPath(pathAndQuery: String): Boolean {
        return BLOCKED_PATHS.any { marker -> pathAndQuery.contains(marker) }
    }

    fun emptyResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            ByteArrayInputStream(ByteArray(0)),
        )
    }

    fun updateRuntimeFlagScript(enabled: Boolean): String {
        val flag = if (enabled) "true" else "false"
        return """
            (function() {
              window.__ytmAdBlockEnabled = $flag;
              if (typeof window.__ytmApplyAdBlockCss === 'function') {
                window.__ytmApplyAdBlockCss($flag);
              }
            })();
        """.trimIndent()
    }

    fun buildInjectionScript(enabled: Boolean): String {
        val initialFlag = if (enabled) "true" else "false"
        return """
            (function() {
              window.__ytmAdBlockEnabled = $initialFlag;

              var CSS_ID = 'ytm-adblock-style';
              var CSS_TEXT = [
                'ytmusic-mealbar-promo-renderer,',
                'ytmusic-statement-banner-renderer,',
                'ytmusic-upsell-dialog-renderer,',
                'ytmusic-promo-renderer,',
                'ytmusic-full-bleed-message-renderer,',
                '.ytp-ad-module,',
                '.advertisement,',
                '#player-ads,',
                '.ytp-ad-overlay-container,',
                '.ytp-ad-message-container,',
                '.ytp-ad-player-overlay,',
                '.ytp-ad-image-overlay,',
                '.ytp-ad-text-overlay,',
                'ytmusic-popup-container ytmusic-mealbar-promo-renderer,',
                'ytmusic-popup-container yt-upsell-dialog-renderer,',
                'ytmusic-popup-container ytmusic-upsell-dialog-renderer,',
                'ytmusic-popup-container ytmusic-statement-banner-renderer,',
                'tp-yt-paper-dialog:has(ytmusic-mealbar-promo-renderer),',
                'tp-yt-paper-dialog:has(ytmusic-upsell-dialog-renderer),',
                'tp-yt-paper-dialog:has(yt-upsell-dialog-renderer) {',
                '  display: none !important;',
                '  visibility: hidden !important;',
                '  opacity: 0 !important;',
                '  pointer-events: none !important;',
                '  height: 0 !important;',
                '  max-height: 0 !important;',
                '  overflow: hidden !important;',
                '}'
              ].join('\n');

              function applyCss(active) {
                try {
                  var existing = document.getElementById(CSS_ID);
                  if (!active) {
                    if (existing && existing.parentNode) {
                      existing.parentNode.removeChild(existing);
                    }
                    return;
                  }
                  if (!existing) {
                    var target = document.head || document.documentElement;
                    if (!target) return;
                    var style = document.createElement('style');
                    style.id = CSS_ID;
                    style.type = 'text/css';
                    style.textContent = CSS_TEXT;
                    target.appendChild(style);
                  }
                } catch (e) {}
              }
              window.__ytmApplyAdBlockCss = applyCss;
              applyCss(window.__ytmAdBlockEnabled);

              if (window.__ytmAdBlockerInstalled) {
                return;
              }
              window.__ytmAdBlockerInstalled = true;

              function stripAdsFromObject(obj, depth) {
                if (!obj || typeof obj !== 'object' || depth > 4) return obj;
                if (Array.isArray(obj)) return obj;
                if (Object.prototype.hasOwnProperty.call(obj, 'adPlacements')) {
                  obj.adPlacements = [];
                }
                if (Object.prototype.hasOwnProperty.call(obj, 'playerAds')) {
                  obj.playerAds = [];
                }
                if (Object.prototype.hasOwnProperty.call(obj, 'adSlots')) {
                  obj.adSlots = [];
                }
                if (obj.playerResponse && typeof obj.playerResponse === 'object') {
                  stripAdsFromObject(obj.playerResponse, depth + 1);
                }
                return obj;
              }

              var origJsonParse = JSON.parse;
              JSON.parse = function() {
                var parsed = origJsonParse.apply(this, arguments);
                try {
                  if (window.__ytmAdBlockEnabled && parsed && typeof parsed === 'object') {
                    stripAdsFromObject(parsed, 0);
                  }
                } catch (e) {}
                return parsed;
              };

              if (typeof Response !== 'undefined' && Response.prototype && Response.prototype.json) {
                var origRespJson = Response.prototype.json;
                Response.prototype.json = function() {
                  return origRespJson.apply(this, arguments).then(function(data) {
                    try {
                      if (window.__ytmAdBlockEnabled && data && typeof data === 'object') {
                        stripAdsFromObject(data, 0);
                      }
                    } catch (e) {}
                    return data;
                  });
                };
              }

              var SKIP_SELECTORS = [
                '.ytp-ad-skip-button',
                '.ytp-skip-ad-button',
                '.ytp-ad-skip-button-modern',
                '.ytp-ad-overlay-close-button',
                '.ytp-ad-skip-button-slot button'
              ];

              var IDLE_PHRASES = [
                'hâlâ izliyor',
                'hala izliyor',
                'hâlâ dinliyor',
                'hala dinliyor',
                'devam etmek',
                'still watching',
                'still listening',
                'continue watching',
                'are you still there'
              ];

              var wasAdActive = false;
              var savedMuted = false;
              var savedPlaybackRate = 1;

              function clickSkipButtons() {
                for (var i = 0; i < SKIP_SELECTORS.length; i++) {
                  var buttons = document.querySelectorAll(SKIP_SELECTORS[i]);
                  for (var j = 0; j < buttons.length; j++) {
                    var btn = buttons[j];
                    if (btn && typeof btn.click === 'function') {
                      btn.click();
                    }
                  }
                }
              }

              function dismissIdlePopups() {
                var youThere = document.querySelector('ytmusic-you-there-renderer');
                if (youThere) {
                  var confirmBtn = youThere.querySelector('button, tp-yt-paper-button, #confirm-button');
                  if (confirmBtn && typeof confirmBtn.click === 'function') {
                    confirmBtn.click();
                  }
                }

                var dialogs = document.querySelectorAll('tp-yt-paper-dialog');
                for (var i = 0; i < dialogs.length; i++) {
                  var dlg = dialogs[i];
                  if (!dlg || dlg.style.display === 'none' || dlg.getAttribute('aria-hidden') === 'true') {
                    continue;
                  }
                  var text = (dlg.innerText || dlg.textContent || '').toLowerCase();
                  if (!text) continue;
                  var isIdlePrompt = false;
                  for (var p = 0; p < IDLE_PHRASES.length; p++) {
                    if (text.indexOf(IDLE_PHRASES[p]) !== -1) {
                      isIdlePrompt = true;
                      break;
                    }
                  }
                  if (isIdlePrompt) {
                    var okBtn = dlg.querySelector(
                      '#confirm-button button, #confirm-button, yt-button-renderer#confirm-button button, button[aria-label*="Evet"], button[aria-label*="Yes"], yt-button-shape button'
                    );
                    if (okBtn && typeof okBtn.click === 'function') {
                      okBtn.click();
                    }
                  }
                }
              }

              function runAdSweep() {
                if (!window.__ytmAdBlockEnabled) {
                  applyCss(false);
                  if (wasAdActive) {
                    var restoreVideo = document.querySelector('video');
                    if (restoreVideo) {
                      restoreVideo.muted = savedMuted;
                      restoreVideo.playbackRate = savedPlaybackRate || 1;
                    }
                    wasAdActive = false;
                  }
                  return;
                }

                applyCss(true);

                var player = document.querySelector('#movie_player, .html5-video-player');
                var adShowing = false;
                if (player && player.classList) {
                  adShowing = player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting');
                }
                if (!adShowing) {
                  adShowing = !!document.querySelector('.ad-showing, .ad-interrupting');
                }

                var video = document.querySelector('video');
                if (adShowing && video) {
                  if (!wasAdActive) {
                    savedMuted = !!video.muted;
                    savedPlaybackRate = (video.playbackRate && video.playbackRate > 0 && video.playbackRate <= 4)
                      ? video.playbackRate
                      : 1;
                    wasAdActive = true;
                  }
                  video.muted = true;
                  try {
                    if (typeof video.duration === 'number' && isFinite(video.duration) && video.duration > 0) {
                      if (video.currentTime < video.duration - 0.1) {
                        video.currentTime = video.duration;
                      }
                    } else {
                      video.playbackRate = 16;
                    }
                  } catch (e) {
                    try { video.playbackRate = 16; } catch (e2) {}
                  }
                  clickSkipButtons();
                } else if (wasAdActive) {
                  if (video) {
                    video.muted = savedMuted;
                    video.playbackRate = savedPlaybackRate || 1;
                  }
                  wasAdActive = false;
                } else {
                  clickSkipButtons();
                }

                dismissIdlePopups();
              }

              var sweepScheduled = false;
              var observer = new MutationObserver(function() {
                if (!window.__ytmAdBlockEnabled || sweepScheduled) return;
                sweepScheduled = true;
                setTimeout(function() {
                  sweepScheduled = false;
                  if (window.__ytmAdBlockEnabled) {
                    runAdSweep();
                  }
                }, 200);
              });

              function attachObserver() {
                if (document.documentElement) {
                  observer.observe(document.documentElement, {
                    childList: true,
                    subtree: true,
                    attributes: true,
                    attributeFilter: ['class']
                  });
                } else {
                  setTimeout(attachObserver, 50);
                }
              }

              attachObserver();
              setInterval(runAdSweep, 500);
              runAdSweep();
            })();
        """.trimIndent()
    }
}
