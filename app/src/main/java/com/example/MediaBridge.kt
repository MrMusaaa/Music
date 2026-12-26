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
)

enum class MediaCommand {
    PLAY,
    PAUSE,
    NEXT,
    PREVIOUS,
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
            }
        }
    }
}

class MediaBridge(
    private val onMetadataUpdated: (TrackMetadata) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onMediaState(
        title: String?,
        artist: String?,
        artworkUrl: String?,
        isPlaying: Boolean,
    ) {
        val cleanTitle = title.orEmpty().trim()
        val cleanArtist = artist.orEmpty().trim()
        val cleanArt = artworkUrl.orEmpty().trim()
        val metadata = TrackMetadata(
            title = cleanTitle,
            artist = cleanArtist,
            artworkUrl = cleanArt,
            isPlaying = isPlaying,
        )
        MediaPlaybackHub.updateMetadata(metadata)
        mainHandler.post {
            onMetadataUpdated(metadata)
        }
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

        val OBSERVER_SCRIPT: String = """
            (function() {
              if (window.__ytmMediaBridgeInstalled) return;
              window.__ytmMediaBridgeInstalled = true;

              var lastKey = '';
              var boundVideos = new WeakSet();
              var cachedVideo = null;
              var cachedTitleEl = null;
              var cachedArtistEl = null;
              var cachedImgEl = null;
              var VIDEO_EVENTS = ['play', 'playing', 'pause', 'ended', 'loadedmetadata'];

              function cleanText(value) {
                if (!value) return '';
                return String(value).replace(/\s+/g, ' ').trim();
              }

              function getVideo() {
                if (cachedVideo && cachedVideo.isConnected) return cachedVideo;
                cachedVideo = document.querySelector('video');
                return cachedVideo;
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

              function isVideoPlaying() {
                var video = getVideo();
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

              function collectAndSend() {
                if (!window.YTMusicBridge || typeof window.YTMusicBridge.onMediaState !== 'function') {
                  return;
                }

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
                  if (!cachedTitleEl || !cachedTitleEl.isConnected) {
                    cachedTitleEl = document.querySelector('.title.ytmusic-player-bar, ytmusic-player-bar .title');
                  }
                  if (cachedTitleEl) title = cleanText(cachedTitleEl.textContent);
                }
                if (!artist) {
                  if (!cachedArtistEl || !cachedArtistEl.isConnected) {
                    cachedArtistEl = document.querySelector('.byline.ytmusic-player-bar, ytmusic-player-bar .byline');
                  }
                  if (cachedArtistEl) artist = cleanText(cachedArtistEl.textContent);
                }
                if (!artworkUrl) {
                  if (!cachedImgEl || !cachedImgEl.isConnected) {
                    cachedImgEl = document.querySelector('img.image.ytmusic-player-bar, ytmusic-player-bar img.image');
                  }
                  if (cachedImgEl && cachedImgEl.src && cachedImgEl.src.indexOf('data:') !== 0) {
                    artworkUrl = String(cachedImgEl.src);
                  }
                }

                var playing = isVideoPlaying();
                var key = title + '\u0001' + artist + '\u0001' + artworkUrl + '\u0001' + (playing ? '1' : '0');
                if (key === lastKey) return;
                lastKey = key;

                try {
                  window.YTMusicBridge.onMediaState(title, artist, artworkUrl, playing);
                } catch (e) {}
              }

              function onVideoEvent() {
                setTimeout(collectAndSend, 80);
              }

              function bindVideoListeners() {
                var v = getVideo();
                if (!v || boundVideos.has(v)) return;
                boundVideos.add(v);
                for (var j = 0; j < VIDEO_EVENTS.length; j++) {
                  v.addEventListener(VIDEO_EVENTS[j], onVideoEvent, { passive: true });
                }
              }

              setInterval(function() {
                bindVideoListeners();
                collectAndSend();
              }, 2500);

              bindVideoListeners();
              collectAndSend();
            })();
        """.trimIndent()
    }
}
