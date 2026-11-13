package com.videodownloader.app.data.sniffer

import com.videodownloader.app.data.model.RequestHeaders

/** What kind of media a sniffed URL points to. [label] is shown in the UI and stored on the detection. */
enum class SniffedKind(val label: String, val isManifest: Boolean) {
    HLS("HLS", true),
    DASH("DASH", true),
    SMOOTH("Smooth", true),
    PROGRESSIVE("Video", false),
}

/**
 * Browser-based media detection (replaces the old DNS-only VPN sniffer, which could only
 * see hostnames and never the actual .m3u8 / .mpd URL).
 *
 * Two complementary signal sources feed [classify]:
 *  1. `WebViewClient.shouldInterceptRequest` — every network request made by the page and
 *     all its iframes (URL + request headers, no response info).
 *  2. [HOOK_SCRIPT], injected at document start into every frame — hooks fetch / XHR /
 *     `<video>` and scans page HTML / JSON so it can also report extension-less manifests
 *     (via Content-Type or `#EXTM3U` / `<MPD` body sniffing) and manifest URLs embedded in
 *     the page before the user even presses play.
 */
object MediaSniffer {

    private val PROGRESSIVE_EXTENSIONS = listOf(".mp4", ".webm", ".mkv", ".mov", ".m4v", ".flv")
    private val SEGMENT_EXTENSIONS = listOf(".ts", ".m4s", ".m4f", ".cmfv", ".cmfa", ".aac", ".vtt", ".key")

    /** fMP4/CMAF segment & init-file names that would otherwise look like progressive .mp4. */
    private val SEGMENT_NAME = Regex("""(?i)(^|[_\-.])(seg|segment|chunk|frag|fragment|init|part)[_\-.]?\d*""")
    private val HLS_QUERY_HINT = Regex("""(?i)(^|&)(format|type|ext|output|protocol)=(m3u8|hls)(&|$)""")
    private val DASH_QUERY_HINT = Regex("""(?i)(^|&)(format|type|ext|output|protocol)=(mpd|dash)(&|$)""")

    /**
     * @param contentType response Content-Type if known (JS hook path only)
     * @param bodyHint "hls" / "dash" / "smooth" when the JS hook sniffed the response body
     * @param fromMediaElement URL was assigned to a `<video>` element, so it's media even
     *        without a recognizable extension
     */
    fun classify(
        url: String,
        contentType: String? = null,
        bodyHint: String? = null,
        fromMediaElement: Boolean = false,
    ): SniffedKind? {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return null

        when (bodyHint) {
            "hls" -> return SniffedKind.HLS
            "dash" -> return SniffedKind.DASH
            "smooth" -> return SniffedKind.SMOOTH
        }

        val ct = contentType?.lowercase().orEmpty()
        when {
            "mpegurl" in ct -> return SniffedKind.HLS
            "dash+xml" in ct -> return SniffedKind.DASH
            "vnd.ms-sstr" in ct -> return SniffedKind.SMOOTH
        }

        val path = url.substringBefore('#').substringBefore('?').lowercase()
        val query = url.substringBefore('#').substringAfter('?', "")
        when {
            path.endsWith(".m3u8") -> return SniffedKind.HLS
            path.endsWith(".mpd") -> return SniffedKind.DASH
            path.endsWith(".ism/manifest") || path.endsWith(".isml/manifest") ||
                path.endsWith(".ism") -> return SniffedKind.SMOOTH
            HLS_QUERY_HINT.containsMatchIn(query) -> return SniffedKind.HLS
            DASH_QUERY_HINT.containsMatchIn(query) -> return SniffedKind.DASH
        }

        if (SEGMENT_EXTENSIONS.any { path.endsWith(it) }) return null
        if ("mp2t" in ct || "iso.segment" in ct) return null

        val looksProgressive = PROGRESSIVE_EXTENSIONS.any { path.endsWith(it) } ||
            ct.startsWith("video/") || fromMediaElement
        if (!looksProgressive) return null
        if (SEGMENT_NAME.containsMatchIn(path.substringAfterLast('/'))) return null
        return SniffedKind.PROGRESSIVE
    }

    /** UI label: "HLS" / "DASH" / "MP4" / "WEBM" … */
    fun labelFor(kind: SniffedKind, url: String): String {
        if (kind != SniffedKind.PROGRESSIVE) return kind.label
        val path = url.substringBefore('#').substringBefore('?').lowercase()
        return PROGRESSIVE_EXTENSIONS.firstOrNull { path.endsWith(it) }?.removePrefix(".")?.uppercase()
            ?: kind.label
    }

    /**
     * Headers needed to replay the request outside the browser. Many CDNs reject manifest
     * requests without the original Referer/Origin, and signed URLs often need cookies.
     */
    fun buildHeaders(
        frameUrl: String?,
        requestHeaders: Map<String, String>?,
        userAgent: String?,
        cookie: String?,
    ): RequestHeaders {
        val h = requestHeaders.orEmpty().mapKeys { it.key.lowercase() }
        val referer = h["referer"]?.takeIf { it.isNotBlank() } ?: frameUrl?.takeIf { it.startsWith("http") }
        val origin = h["origin"]?.takeIf { it.isNotBlank() && it != "null" } ?: referer?.let(::originOf)
        return RequestHeaders(
            origin = origin,
            referer = referer,
            userAgent = h["user-agent"]?.takeIf { it.isNotBlank() } ?: userAgent,
            cookie = cookie?.takeIf { it.isNotBlank() },
        )
    }

    fun originOf(url: String): String? = runCatching {
        val uri = java.net.URI(url)
        val scheme = uri.scheme ?: return null
        val host = uri.host ?: return null
        if (uri.port == -1) "$scheme://$host" else "$scheme://$host:${uri.port}"
    }.getOrNull()

    fun hostOf(url: String?): String? = url?.let { runCatching { java.net.URI(it).host }.getOrNull() }
        ?.removePrefix("www.")

    /** Name of the JS object exposed to every frame via WebViewCompat.addWebMessageListener. */
    const val BRIDGE_NAME = "VidGrabBridge"

    /**
     * Injected at document start into all frames. Posts JSON messages
     * `{u: url, ct: contentType, h: hint, p: frameUrl, t: frameTitle}` to [BRIDGE_NAME].
     * hint ∈ "" | "hls" | "dash" | "smooth" | "media" | "embed".
     */
    val HOOK_SCRIPT = """
(function () {
  if (window.__vidgrabHooked) return;
  window.__vidgrabHooked = true;
  var bridge = window.$BRIDGE_NAME;
  if (!bridge || typeof bridge.postMessage !== 'function') return;

  var sent = {};
  var MANIFEST_URL = /\.(m3u8|mpd)(\?|#|${'$'})|\.isml?\/manifest/i;
  var PROGRESSIVE_URL = /\.(mp4|webm|mkv|mov|m4v)(\?|#|${'$'})/i;
  var MANIFEST_CT = /mpegurl|dash\+xml|vnd\.ms-sstr/i;
  var VIDEO_CT = /^video\/(?!mp2t|iso\.segment)/i;
  var TEXTUAL_CT = /json|text|xml|mpegurl|javascript/i;
  var EMBEDDED = /https?:(?:\\?\/){2}[^"'\s<>()\\]*(?:\\\/[^"'\s<>()\\]*)*?\.(?:m3u8|mpd)(?:\?[^"'\s<>()]*)?/gi;

  function post(url, ct, hint) {
    try {
      if (!url) return;
      url = String(url);
      if (/^(blob|data|javascript|about|mediasource):/i.test(url)) return;
      var abs = new URL(url, location.href).href;
      var key = abs + '|' + (hint || '');
      if (sent[key]) return;
      sent[key] = 1;
      bridge.postMessage(JSON.stringify({ u: abs, ct: ct || '', h: hint || '', p: location.href, t: document.title || '' }));
    } catch (e) {}
  }

  function bodyKind(text) {
    if (typeof text !== 'string' || !text) return '';
    var s = text.slice(0, 2048).replace(/^\uFEFF/, '').trim();
    if (s.indexOf('#EXTM3U') === 0) return 'hls';
    if (/<MPD[\s>]/.test(s)) return 'dash';
    if (/<SmoothStreamingMedia[\s>]/.test(s)) return 'smooth';
    return '';
  }

  function scanText(text) {
    if (typeof text !== 'string' || text.length > 4000000) return;
    var m = text.match(EMBEDDED);
    if (!m) return;
    for (var i = 0; i < m.length && i < 50; i++) {
      post(m[i].replace(/\\\//g, '/').replace(/\\u0026/gi, '&').replace(/&amp;/g, '&'), '', 'embed');
    }
  }

  function inspect(url, ct, readText) {
    ct = ct || '';
    if (MANIFEST_URL.test(url) || MANIFEST_CT.test(ct)) { post(url, ct, ''); return; }
    if (PROGRESSIVE_URL.test(url) || VIDEO_CT.test(ct)) { post(url, ct, ''); return; }
    readText(function (t) {
      var k = bodyKind(t);
      if (k) post(url, ct, k); else scanText(t);
    });
  }

  // --- fetch() ---
  var origFetch = window.fetch;
  if (typeof origFetch === 'function') {
    window.fetch = function (input) {
      var reqUrl = '';
      try { reqUrl = typeof input === 'string' ? input : (input && input.url) || String(input); } catch (e) {}
      var p = origFetch.apply(this, arguments);
      try {
        p.then(function (resp) {
          try {
            var u = resp.url || reqUrl;
            var ct = resp.headers.get('content-type') || '';
            var len = parseInt(resp.headers.get('content-length') || '0', 10) || 0;
            inspect(u, ct, function (cb) {
              if (resp.type === 'opaque' || len > 4000000) return;
              if (!TEXTUAL_CT.test(ct) && !(len > 0 && len < 1500000)) return;
              resp.clone().text().then(cb, function () {});
            });
          } catch (e) {}
        }, function () {});
      } catch (e) {}
      return p;
    };
  }

  // --- XMLHttpRequest ---
  var XHR = window.XMLHttpRequest;
  if (XHR && XHR.prototype) {
    var oOpen = XHR.prototype.open, oSend = XHR.prototype.send;
    XHR.prototype.open = function (m, u) { try { this.__vgUrl = u; } catch (e) {} return oOpen.apply(this, arguments); };
    XHR.prototype.send = function () {
      var x = this;
      try {
        x.addEventListener('load', function () {
          try {
            var u = String(x.responseURL || x.__vgUrl || '');
            var ct = x.getResponseHeader('content-type') || '';
            inspect(u, ct, function (cb) {
              if (x.responseType === '' || x.responseType === 'text') cb(x.responseText);
              else if (x.responseType === 'json' && x.response) { try { cb(JSON.stringify(x.response)); } catch (e) {} }
            });
          } catch (e) {}
        });
      } catch (e) {}
      return oSend.apply(this, arguments);
    };
  }

  // --- <video> elements (native HLS / progressive src) ---
  function scanMedia(el) {
    try {
      var s = el.currentSrc || el.src;
      if (s) post(s, '', 'media');
      var list = el.getElementsByTagName ? el.getElementsByTagName('source') : [];
      for (var i = 0; i < list.length; i++) if (list[i].src) post(list[i].src, list[i].type || '', 'media');
    } catch (e) {}
  }
  try {
    var d = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
    if (d && d.set) {
      Object.defineProperty(HTMLMediaElement.prototype, 'src', {
        configurable: true, enumerable: d.enumerable, get: d.get,
        set: function (v) { if (this.tagName === 'VIDEO') post(v, '', 'media'); return d.set.call(this, v); }
      });
    }
  } catch (e) {}
  ['loadstart', 'loadedmetadata', 'play'].forEach(function (ev) {
    document.addEventListener(ev, function (e) {
      var t = e.target;
      if (t && t.tagName === 'VIDEO') scanMedia(t);
    }, true);
  });

  // --- manifest URLs embedded in the page itself (before play is pressed) ---
  function scanPage() {
    try {
      if (document.documentElement) scanText(document.documentElement.innerHTML);
      var vids = document.getElementsByTagName('video');
      for (var i = 0; i < vids.length; i++) scanMedia(vids[i]);
    } catch (e) {}
  }
  document.addEventListener('DOMContentLoaded', scanPage);
  window.addEventListener('load', function () { scanPage(); setTimeout(scanPage, 3000); });
})();
""".trimIndent()
}
