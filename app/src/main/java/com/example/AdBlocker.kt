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
        return shouldBlockRequest(uri)
    }

    fun shouldBlockRequest(uri: Uri?): Boolean {
        if (!AppPrefs.adBlockEnabled || isAuthFlowActive || uri == null) return false

        val rawHost = uri.host ?: return false
        val host = rawHost.lowercase(Locale.ROOT)

        // Fastest path: never block googlevideo.com media segments.
        if (host == "googlevideo.com" || host.endsWith(".googlevideo.com")) {
            return false
        }

        // Never interfere with Google Sign-In / account / cookie handshake endpoints.
        if (isAuthHost(host)) {
            return false
        }

        if (isBlockedHost(host)) {
            return true
        }

        val path = uri.encodedPath ?: return false
        if (path.contains("/signin", ignoreCase = true) ||
            path.contains("/accountchooser", ignoreCase = true)
        ) {
            return false
        }

        val query = uri.encodedQuery
        if (query != null && query.contains("setsid", ignoreCase = true)) {
            return false
        }

        val isPlayerEndpoint = path.contains("/youtubei/v1/player", ignoreCase = true)
        val pathBlocked = isBlockedPath(path) || (query != null && isBlockedPath(query))

        // Never block normal player API requests at the network layer.
        if (isPlayerEndpoint && !pathBlocked) {
            return false
        }

        return pathBlocked
    }

    private fun isAuthHost(host: String): Boolean {
        return AUTH_HOSTS.any { authHost -> host == authHost || host.endsWith(".$authHost") }
    }

    private fun isBlockedHost(host: String): Boolean {
        return BLOCKED_HOSTS.any { blocked ->
            host == blocked || host.endsWith(".$blocked")
        }
    }

    private fun isBlockedPath(text: String): Boolean {
        return BLOCKED_PATHS.any { marker -> text.contains(marker, ignoreCase = true) }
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

              var cssApplied = null;
              function applyCss(active) {
                if (cssApplied === active) return;
                try {
                  var existing = document.getElementById(CSS_ID);
                  if (!active) {
                    if (existing && existing.parentNode) {
                      existing.parentNode.removeChild(existing);
                    }
                    cssApplied = false;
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
                  cssApplied = true;
                } catch (e) {}
              }
              window.__ytmApplyAdBlockCss = applyCss;
              applyCss(window.__ytmAdBlockEnabled);

              if (window.__ytmAdBlockerInstalled) {
                return;
              }
              window.__ytmAdBlockerInstalled = true;

              function stripAdsFromObject(obj, depth) {
                if (!obj || typeof obj !== 'object' || depth > 4 || Array.isArray(obj)) return obj;
                if (obj.adPlacements !== undefined) obj.adPlacements = [];
                if (obj.playerAds !== undefined) obj.playerAds = [];
                if (obj.adSlots !== undefined) obj.adSlots = [];
                if (obj.playerResponse && typeof obj.playerResponse === 'object') {
                  stripAdsFromObject(obj.playerResponse, depth + 1);
                }
                return obj;
              }

              var origJsonParse = JSON.parse;
              JSON.parse = function() {
                var parsed = origJsonParse.apply(this, arguments);
                if (window.__ytmAdBlockEnabled && parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
                  try {
                    if (parsed.adPlacements !== undefined ||
                        parsed.playerAds !== undefined ||
                        parsed.adSlots !== undefined ||
                        parsed.playerResponse !== undefined) {
                      stripAdsFromObject(parsed, 0);
                    }
                  } catch (e) {}
                }
                return parsed;
              };

              if (typeof Response !== 'undefined' && Response.prototype && Response.prototype.json) {
                var origRespJson = Response.prototype.json;
                Response.prototype.json = function() {
                  return origRespJson.apply(this, arguments).then(function(data) {
                    if (window.__ytmAdBlockEnabled && data && typeof data === 'object' && !Array.isArray(data)) {
                      try {
                        if (data.adPlacements !== undefined ||
                            data.playerAds !== undefined ||
                            data.adSlots !== undefined ||
                            data.playerResponse !== undefined) {
                          stripAdsFromObject(data, 0);
                        }
                      } catch (e) {}
                    }
                    return data;
                  });
                };
              }

              var SKIP_QUERY = '.ytp-ad-skip-button,.ytp-skip-ad-button,.ytp-ad-skip-button-modern,.ytp-ad-overlay-close-button,.ytp-ad-skip-button-slot button';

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
              var cachedPlayer = null;
              var cachedVideo = null;
              var lastIdleCheck = 0;
              var sweepTimer = null;
              var playerObserver = null;
              var docObserver = null;

              function getPlayer() {
                if (cachedPlayer && cachedPlayer.isConnected) return cachedPlayer;
                cachedPlayer = document.querySelector('#movie_player, .html5-video-player');
                if (cachedPlayer) {
                  attachPlayerObserver(cachedPlayer);
                }
                return cachedPlayer;
              }

              function getVideo() {
                if (cachedVideo && cachedVideo.isConnected) return cachedVideo;
                cachedVideo = document.querySelector('video');
                return cachedVideo;
              }

              function clickSkipButtons() {
                var buttons = document.querySelectorAll(SKIP_QUERY);
                for (var j = 0; j < buttons.length; j++) {
                  var btn = buttons[j];
                  if (btn && typeof btn.click === 'function') {
                    btn.click();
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
                  var text = (dlg.textContent || '').toLowerCase();
                  if (!text) continue;
                  for (var p = 0; p < IDLE_PHRASES.length; p++) {
                    if (text.indexOf(IDLE_PHRASES[p]) !== -1) {
                      var okBtn = dlg.querySelector(
                        '#confirm-button button, #confirm-button, yt-button-renderer#confirm-button button, button[aria-label*="Evet"], button[aria-label*="Yes"], yt-button-shape button'
                      );
                      if (okBtn && typeof okBtn.click === 'function') {
                        okBtn.click();
                      }
                      break;
                    }
                  }
                }
              }

              function scheduleNextSweep(delayMs) {
                if (sweepTimer) clearTimeout(sweepTimer);
                sweepTimer = setTimeout(runAdSweep, delayMs);
              }

              function runAdSweep() {
                sweepTimer = null;
                if (!window.__ytmAdBlockEnabled) {
                  applyCss(false);
                  if (wasAdActive) {
                    var restoreVideo = getVideo();
                    if (restoreVideo) {
                      restoreVideo.muted = savedMuted;
                      restoreVideo.playbackRate = savedPlaybackRate || 1;
                    }
                    wasAdActive = false;
                  }
                  scheduleNextSweep(1500);
                  return;
                }

                applyCss(true);

                var player = getPlayer();
                var adShowing = false;
                if (player && player.classList) {
                  adShowing = player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting');
                }

                var video = getVideo();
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
                  scheduleNextSweep(200);
                  return;
                } else if (wasAdActive) {
                  if (video) {
                    video.muted = savedMuted;
                    video.playbackRate = savedPlaybackRate || 1;
                  }
                  wasAdActive = false;
                }

                var now = Date.now();
                if (now - lastIdleCheck >= 4000) {
                  lastIdleCheck = now;
                  clickSkipButtons();
                  dismissIdlePopups();
                }

                scheduleNextSweep(1000);
              }

              function attachPlayerObserver(playerEl) {
                if (playerObserver) playerObserver.disconnect();
                playerObserver = new MutationObserver(function() {
                  if (!window.__ytmAdBlockEnabled) return;
                  var cls = playerEl.classList;
                  if (cls && (cls.contains('ad-showing') || cls.contains('ad-interrupting'))) {
                    scheduleNextSweep(20);
                  }
                });
                playerObserver.observe(playerEl, {
                  attributes: true,
                  attributeFilter: ['class']
                });
                // Once watching #movie_player directly, drop the heavy full-document observer.
                if (docObserver) {
                  docObserver.disconnect();
                  docObserver = null;
                }
              }

              function attachInitialObserver() {
                var existingPlayer = document.querySelector('#movie_player, .html5-video-player');
                if (existingPlayer) {
                  cachedPlayer = existingPlayer;
                  attachPlayerObserver(existingPlayer);
                  return;
                }
                if (document.documentElement) {
                  var checkScheduled = false;
                  docObserver = new MutationObserver(function() {
                    if (checkScheduled) return;
                    checkScheduled = true;
                    setTimeout(function() {
                      checkScheduled = false;
                      getPlayer();
                    }, 500);
                  });
                  docObserver.observe(document.documentElement, {
                    childList: true,
                    subtree: true
                  });
                } else {
                  setTimeout(attachInitialObserver, 100);
                }
              }

              attachInitialObserver();
              runAdSweep();
            })();
        """.trimIndent()
    }
}
