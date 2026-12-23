package com.example

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

data class TrackMetadata(
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isLiked: Boolean = false,
)

enum class MediaCommand {
    PLAY,
    PAUSE,
    NEXT,
    PREVIOUS,
    TOGGLE_LIKE,
}

object MediaPlaybackHub {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var webViewRef: WeakReference<BackgroundWebView>? = null

    private val _trackMetadata = MutableStateFlow(TrackMetadata())
    val trackMetadata: StateFlow<TrackMetadata> = _trackMetadata.asStateFlow()

    fun attachWebView(webView: BackgroundWebView) {
        webViewRef = WeakReference(webView)
    }

    fun detachWebView(webView: BackgroundWebView) {
        if (webViewRef?.get() === webView) {
            webViewRef = null
        }
    }

    fun updateMetadata(metadata: TrackMetadata) {
        _trackMetadata.value = metadata
    }

    fun resetMetadata() {
        _trackMetadata.value = TrackMetadata()
    }

    fun dispatch(command: MediaCommand) {
        mainHandler.post {
            val webView = webViewRef?.get() ?: return@post
            when (command) {
                MediaCommand.PLAY -> webView.mediaPlay()
                MediaCommand.PAUSE -> webView.mediaPause()
                MediaCommand.NEXT -> webView.mediaNext()
                MediaCommand.PREVIOUS -> webView.mediaPrevious()
                MediaCommand.TOGGLE_LIKE -> webView.mediaToggleLike()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        mainHandler.post {
            val webView = webViewRef?.get() ?: return@post
            webView.mediaSeekTo(safePos)
        }
    }

    fun setInPhoneCall(inCall: Boolean) {
        mainHandler.post {
            val webView = webViewRef?.get() ?: return@post
            webView.updateInPhoneCallFlag(inCall)
        }
    }
}

class MediaBridge(
    private val onMetadataUpdated: (TrackMetadata) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onMediaStateFull(
        title: String?,
        artist: String?,
        artworkUrl: String?,
        isPlaying: Boolean,
        positionMs: Double,
        durationMs: Double,
        isLiked: Boolean,
    ) {
        val safePosition = if (positionMs.isFinite() && positionMs >= 0.0) positionMs.toLong() else 0L
        val safeDuration = if (durationMs.isFinite() && durationMs > 0.0) durationMs.toLong() else 0L
        val clampedPos = if (safeDuration > 0L) safePosition.coerceAtMost(safeDuration) else safePosition

        val metadata = TrackMetadata(
            title = title.orEmpty().trim(),
            artist = artist.orEmpty().trim(),
            artworkUrl = artworkUrl.orEmpty().trim(),
            isPlaying = isPlaying,
            positionMs = clampedPos,
            durationMs = safeDuration,
            isLiked = isLiked,
        )
        MediaPlaybackHub.updateMetadata(metadata)
        mainHandler.post {
            onMetadataUpdated(metadata)
        }
    }

    @JavascriptInterface
    fun onMediaState(
        title: String?,
        artist: String?,
        artworkUrl: String?,
        isPlaying: Boolean,
    ) {
        val current = MediaPlaybackHub.trackMetadata.value
        onMediaStateFull(
            title = title,
            artist = artist,
            artworkUrl = artworkUrl,
            isPlaying = isPlaying,
            positionMs = current.positionMs.toDouble(),
            durationMs = current.durationMs.toDouble(),
            isLiked = current.isLiked,
        )
    }

    @JavascriptInterface
    fun onPlaybackStateChanged(isPlaying: Boolean) {
        val current = MediaPlaybackHub.trackMetadata.value
        val updated = current.copy(isPlaying = isPlaying)
        MediaPlaybackHub.updateMetadata(updated)
        mainHandler.post {
            onMetadataUpdated(updated)
        }
    }

    companion object {
        const val JS_INTERFACE_NAME = "YTMusicBridge"

        fun buildObserverScript(keepPlayingOverApps: Boolean): String {
            val keepFlag = if (keepPlayingOverApps) "true" else "false"
            return """
                (function() {
                  window.__ytmKeepPlaying = $keepFlag;
                  if (window.__ytmMediaBridgeInstalled) {
                    if (typeof window.__ytmCollectMediaState === 'function') {
                      window.__ytmCollectMediaState();
                    }
                    return;
                  }
                  window.__ytmMediaBridgeInstalled = true;
                  window.__ytmUserPaused = false;
                  window.__ytmInPhoneCall = false;

                  var lastKey = '';
                  var lastSyncTime = 0;
                  var lastPosMs = 0;
                  var boundVideos = new WeakSet();
                  var hasEverPlayed = false;
                  var resumeTimestamps = [];
                  var resumeTimer = null;

                  function cleanText(value) {
                    if (!value) return '';
                    return String(value).replace(/\s+/g, ' ').trim();
                  }

                  function parseTimeStr(text) {
                    if (!text) return 0;
                    var parts = String(text).trim().split(':');
                    if (parts.length < 2 || parts.length > 3) return 0;
                    var secs = 0;
                    for (var i = 0; i < parts.length; i++) {
                      var n = parseInt(parts[i], 10);
                      if (isNaN(n)) return 0;
                      secs = secs * 60 + n;
                    }
                    return secs * 1000;
                  }

                  function pickBestArtwork(artworkList) {
                    if (!artworkList || !artworkList.length) return '';
                    var best = artworkList[artworkList.length - 1];
                    var bestScore = -1;
                    for (var i = 0; i < artworkList.length; i++) {
                      var item = artworkList[i];
                      if (!item || !item.src) continue;
                      var sizeStr = item.sizes || '';
                      var match = sizeStr.match(/(\d+)x(\d+)/i);
                      var score = match ? (parseInt(match[1], 10) * parseInt(match[2], 10)) : i;
                      if (score >= bestScore) {
                        bestScore = score;
                        best = item;
                      }
                    }
                    return best && best.src ? String(best.src) : '';
                  }

                  function findLikeButton() {
                    var selectors = [
                      'ytmusic-player-bar like-button-view-model button',
                      'ytmusic-player-bar ytmusic-like-button-renderer #button-shape-like button',
                      'ytmusic-player-bar ytmusic-like-button-renderer .like button',
                      'ytmusic-player-bar #like-button-renderer button',
                      'like-button-view-model button',
                      'ytmusic-like-button-renderer .like button'
                    ];
                    for (var i = 0; i < selectors.length; i++) {
                      var nodes = document.querySelectorAll(selectors[i]);
                      for (var j = 0; j < nodes.length; j++) {
                        var btn = nodes[j];
                        var label = (btn.getAttribute('aria-label') || '').toLowerCase();
                        if (label.indexOf('dislike') === -1 && label.indexOf('beğenme') === -1 && label.indexOf('beğenmedi') === -1) {
                          return btn;
                        }
                      }
                    }
                    var fallbackBtns = document.querySelectorAll('ytmusic-player-bar button[aria-label]');
                    for (var k = 0; k < fallbackBtns.length; k++) {
                      var fb = fallbackBtns[k];
                      var fl = (fb.getAttribute('aria-label') || '').toLowerCase();
                      var isLike = fl.indexOf('beğen') !== -1 || fl.indexOf('like') !== -1;
                      var isDislike = fl.indexOf('beğenme') !== -1 || fl.indexOf('dislike') !== -1;
                      if (isLike && !isDislike) {
                        return fb;
                      }
                    }
                    return null;
                  }
                  window.__ytmFindLikeButton = findLikeButton;

                  function isTrackLiked() {
                    var btn = findLikeButton();
                    if (!btn) return false;
                    var pressed = btn.getAttribute('aria-pressed');
                    if (pressed === 'true') return true;
                    if (pressed === 'false') {
                      var renderer = btn.closest ? btn.closest('ytmusic-like-button-renderer') : null;
                      if (renderer && renderer.getAttribute('like-status') === 'LIKE') return true;
                      return false;
                    }
                    var label = (btn.getAttribute('aria-label') || '').toLowerCase();
                    if (label.indexOf('unlike') !== -1 ||
                        label.indexOf('beğenilenlerden kaldır') !== -1 ||
                        label.indexOf('beğenmekten vazgeç') !== -1 ||
                        label.indexOf('remove from liked') !== -1) {
                      return true;
                    }
                    var parentRenderer = btn.closest ? btn.closest('ytmusic-like-button-renderer') : null;
                    if (parentRenderer && parentRenderer.getAttribute('like-status') === 'LIKE') {
                      return true;
                    }
                    return false;
                  }

                  function isVideoPlaying() {
                    var video = document.querySelector('video');
                    if (video) {
                      return !video.paused && !video.ended && video.readyState >= 2;
                    }
                    if (navigator.mediaSession && navigator.mediaSession.playbackState) {
                      return navigator.mediaSession.playbackState === 'playing';
                    }
                    var ppBtn = document.querySelector('.play-pause-button, #play-pause-button');
                    if (ppBtn) {
                      var label = (ppBtn.getAttribute('aria-label') || '').toLowerCase();
                      if (label.indexOf('pause') !== -1 || label.indexOf('duraklat') !== -1) {
                        return true;
                      }
                    }
                    return false;
                  }

                  function getPositionAndDuration() {
                    var posMs = 0;
                    var durMs = 0;
                    var video = document.querySelector('video');
                    if (video) {
                      if (typeof video.currentTime === 'number' && isFinite(video.currentTime) && video.currentTime >= 0) {
                        posMs = Math.round(video.currentTime * 1000);
                      }
                      if (typeof video.duration === 'number' && isFinite(video.duration) && video.duration > 0) {
                        durMs = Math.round(video.duration * 1000);
                      }
                    }
                    if (durMs <= 0) {
                      var timeEl = document.querySelector('.time-info.ytmusic-player-bar, ytmusic-player-bar .time-info');
                      if (timeEl && timeEl.textContent) {
                        var parts = timeEl.textContent.split('/');
                        if (parts.length === 2) {
                          posMs = parseTimeStr(parts[0]);
                          durMs = parseTimeStr(parts[1]);
                        }
                      }
                    }
                    if (durMs > 0 && posMs > durMs) {
                      posMs = durMs;
                    }
                    return { posMs: posMs, durMs: durMs };
                  }

                  function collectAndSend(force) {
                    if (!window.YTMusicBridge) return;

                    var title = '';
                    var artist = '';
                    var artworkUrl = '';

                    if (navigator.mediaSession && navigator.mediaSession.metadata) {
                      var md = navigator.mediaSession.metadata;
                      title = cleanText(md.title);
                      artist = cleanText(md.artist);
                      artworkUrl = pickBestArtwork(md.artwork);
                    }

                    if (!title) {
                      var titleEl = document.querySelector('.title.ytmusic-player-bar, ytmusic-player-bar .title');
                      if (titleEl) title = cleanText(titleEl.textContent);
                    }
                    if (!artist) {
                      var artistEl = document.querySelector('.byline.ytmusic-player-bar, ytmusic-player-bar .byline');
                      if (artistEl) artist = cleanText(artistEl.textContent);
                    }
                    if (!artworkUrl) {
                      var imgEl = document.querySelector('img.image.ytmusic-player-bar, ytmusic-player-bar img.image');
                      if (imgEl && imgEl.src && imgEl.src.indexOf('data:') !== 0) {
                        artworkUrl = String(imgEl.src);
                      }
                    }

                    var playing = isVideoPlaying();
                    var liked = isTrackLiked();
                    var timing = getPositionAndDuration();
                    var posMs = timing.posMs;
                    var durMs = timing.durMs;
                    var now = Date.now();

                    var key = title + '\u0001' + artist + '\u0001' + artworkUrl + '\u0001' +
                      (playing ? '1' : '0') + '\u0001' + (liked ? '1' : '0') + '\u0001' + durMs;
                    var posJumped = Math.abs(posMs - lastPosMs) >= 1800;
                    var periodicDue = playing && (now - lastSyncTime >= 2500);

                    if (!force && key === lastKey && !posJumped && !periodicDue) return;

                    lastKey = key;
                    lastPosMs = posMs;
                    lastSyncTime = now;

                    try {
                      if (typeof window.YTMusicBridge.onMediaStateFull === 'function') {
                        window.YTMusicBridge.onMediaStateFull(
                          title,
                          artist,
                          artworkUrl,
                          playing,
                          posMs,
                          durMs,
                          liked
                        );
                      } else if (typeof window.YTMusicBridge.onMediaState === 'function') {
                        window.YTMusicBridge.onMediaState(title, artist, artworkUrl, playing);
                      }
                    } catch (e) {}
                  }
                  window.__ytmCollectMediaState = function() { collectAndSend(true); };

                  function canAutoResume() {
                    var now = Date.now();
                    resumeTimestamps = resumeTimestamps.filter(function(ts) {
                      return now - ts < 6000;
                    });
                    if (resumeTimestamps.length >= 8) {
                      return false;
                    }
                    resumeTimestamps.push(now);
                    return true;
                  }

                  function scheduleKeepPlayingResume(video) {
                    if (!window.__ytmKeepPlaying || !hasEverPlayed || window.__ytmUserPaused || window.__ytmInPhoneCall) return;
                    if (!video || video.ended) return;
                    if (resumeTimer) clearTimeout(resumeTimer);
                    resumeTimer = setTimeout(function() {
                      resumeTimer = null;
                      if (!window.__ytmKeepPlaying || !hasEverPlayed || window.__ytmUserPaused || window.__ytmInPhoneCall) return;
                      if (!video || !video.paused || video.ended) return;
                      if (!canAutoResume()) return;
                      try {
                        var p = video.play();
                        if (p && typeof p.catch === 'function') {
                          p.catch(function() {});
                        }
                      } catch (e) {}
                    }, 220);
                  }

                  // Distinguish intentional user clicks in the YT Music UI from OS audio-focus pauses.
                  document.addEventListener('click', function(e) {
                    var target = e.target;
                    if (!target || typeof target.closest !== 'function') return;
                    var ppBtn = target.closest('.play-pause-button, #play-pause-button, tp-yt-paper-icon-button.play-pause-button');
                    if (ppBtn) {
                      var video = document.querySelector('video');
                      if (video && !video.paused) {
                        window.__ytmUserPaused = true;
                        if (resumeTimer) { clearTimeout(resumeTimer); resumeTimer = null; }
                      } else {
                        window.__ytmUserPaused = false;
                      }
                      return;
                    }
                    if (target.closest('.next-button, .previous-button, tp-yt-paper-icon-button.next-button, tp-yt-paper-icon-button.previous-button')) {
                      window.__ytmUserPaused = false;
                      return;
                    }
                    if (target.closest('like-button-view-model, ytmusic-like-button-renderer, #like-button-renderer')) {
                      setTimeout(function() { collectAndSend(true); }, 200);
                    }
                  }, true);

                  function bindVideoListeners() {
                    var videos = document.querySelectorAll('video');
                    for (var i = 0; i < videos.length; i++) {
                      var v = videos[i];
                      if (boundVideos.has(v)) continue;
                      boundVideos.add(v);

                      v.addEventListener('playing', function() {
                        hasEverPlayed = true;
                        resumeTimestamps = [];
                        setTimeout(function() { collectAndSend(true); }, 80);
                      }, { passive: true });

                      v.addEventListener('play', function() {
                        setTimeout(function() { collectAndSend(true); }, 80);
                      }, { passive: true });

                      v.addEventListener('pause', function(ev) {
                        var videoEl = ev.target;
                        if (window.__ytmKeepPlaying && hasEverPlayed && !window.__ytmUserPaused && !window.__ytmInPhoneCall && videoEl && !videoEl.ended) {
                          scheduleKeepPlayingResume(videoEl);
                        }
                        setTimeout(function() { collectAndSend(true); }, 100);
                      }, { passive: true });

                      v.addEventListener('ended', function() {
                        setTimeout(function() { collectAndSend(true); }, 80);
                      }, { passive: true });

                      v.addEventListener('loadedmetadata', function() {
                        setTimeout(function() { collectAndSend(true); }, 80);
                      }, { passive: true });

                      v.addEventListener('durationchange', function() {
                        setTimeout(function() { collectAndSend(true); }, 80);
                      }, { passive: true });

                      v.addEventListener('seeked', function() {
                        setTimeout(function() { collectAndSend(true); }, 50);
                      }, { passive: true });
                    }
                  }

                  setInterval(function() {
                    bindVideoListeners();
                    collectAndSend(false);
                  }, 1000);

                  bindVideoListeners();
                  collectAndSend(true);
                })();
            """.trimIndent()
        }
    }
}
