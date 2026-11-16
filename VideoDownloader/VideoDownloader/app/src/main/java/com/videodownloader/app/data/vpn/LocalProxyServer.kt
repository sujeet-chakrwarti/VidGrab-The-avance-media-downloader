package com.videodownloader.app.data.vpn

import android.net.Uri
import android.net.VpnService
import android.util.Log
import com.videodownloader.app.data.model.CustomHeader
import com.videodownloader.app.data.model.RequestHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509ExtendedKeyManager

/** A "video detected" event (§3.1.5) — becomes the §4.5 notification. */
data class DetectedMediaRequest(
    val sourcePackageName: String = "",
    val sourceAppLabel: String,
    val videoTitle: String?,
    val url: String,
    val headers: RequestHeaders,
    /** Stream type label from sniffer, e.g. "HLS", "DASH", "MP4". */
    val kind: String? = null,
    /** Page (or iframe) the media was requested from. */
    val pageUrl: String? = null,
    val thumbnailUrl: String? = null,
)

/** App-wide stream of detections, since VpnService and UI/notification layer are decoupled. */
object VideoDetectionBus {
    private const val MAX_HISTORY = 100

    private val _events = MutableSharedFlow<DetectedMediaRequest>(extraBufferCapacity = 16)
    val events: SharedFlow<DetectedMediaRequest> = _events.asSharedFlow()

    /** Newest-first history, kept for process lifetime. */
    private val _history = MutableStateFlow<List<DetectedMediaRequest>>(emptyList())
    val history: StateFlow<List<DetectedMediaRequest>> = _history

    fun emit(request: DetectedMediaRequest) {
        _history.update { current ->
            val withoutDup = current.filterNot {
                it.url == request.url && it.sourcePackageName == request.sourcePackageName
            }
            (listOf(request) + withoutDup).take(MAX_HISTORY)
        }
        _events.tryEmit(request)
        Log.i("VideoDetectionBus", "Emitted detection: ${request.url} (${request.sourceAppLabel})")
    }

    /**
     * Updates an existing entry in history (e.g. adding fetched title and thumbnail)
     * WITHOUT emitting a new event on [events], preventing recursive fetch loops.
     */
    fun updateHistory(request: DetectedMediaRequest) {
        _history.update { current ->
            val index = current.indexOfFirst {
                it.url == request.url && it.sourcePackageName == request.sourcePackageName
            }
            if (index >= 0) {
                current.toMutableList().apply {
                    this[index] = request
                }
            } else {
                (listOf(request) + current).take(MAX_HISTORY)
            }
        }
        Log.i("VideoDetectionBus", "Updated history for: ${request.url} (${request.videoTitle})")
    }

    fun clear() { _history.value = emptyList() }

    fun remove(request: DetectedMediaRequest) {
        _history.update { current ->
            current.filterNot { it.url == request.url && it.sourcePackageName == request.sourcePackageName }
        }
    }
}

/**
 * High-performance HTTP and HTTPS MITM proxy listening on 127.0.0.1.
 *
 * Configured via VpnService.Builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", port)),
 * so all HTTP and HTTPS traffic from monitored apps (like Chrome) routes here.
 *
 * It terminates TLS locally using dynamically-generated certificates signed by
 * [CertificateManager], inspects HTTP request URLs and headers for video streams,
 * emits [DetectedMediaRequest] to [VideoDetectionBus], and proxies traffic to the
 * upstream server via sockets protected with [VpnService.protect].
 */
class LocalProxyServer(
    private val certificateManager: CertificateManager,
    private val vpnService: VpnService,
    private val onMediaRequestDetected: (DetectedMediaRequest) -> Unit,
) {
    @Volatile private var running = false
    private var serverSocket: ServerSocket? = null
    val port: Int get() = serverSocket?.localPort ?: PROXY_PORT

    companion object {
        private const val TAG = "LocalProxyServer"
        const val PROXY_PORT = 8888
        private const val BUFFER_SIZE = 16384

        // ── Video page URL patterns ──────────────────────────────────────────
        private val PAGE_URL_PATTERNS = listOf(
            // YouTube / YouTube Music
            Regex("""(?:www\.|m\.)?youtube\.com/watch\?.*v=[\w-]+"""),
            Regex("""youtu\.be/[\w-]+"""),
            Regex("""(?:www\.|m\.)?youtube\.com/shorts/[\w-]+"""),
            Regex("""(?:www\.|m\.)?youtube\.com/live/[\w-]+"""),
            Regex("""music\.youtube\.com/watch\?.*v=[\w-]+"""),
            // Instagram
            Regex("""(?:www\.)?instagram\.com/(?:reel|reels|p|tv)/[\w-]+"""),
            // Facebook
            Regex("""(?:www\.|m\.)?facebook\.com/(?:watch|reel)/?\??.*"""),
            Regex("""fb\.watch/[\w-]+"""),
            Regex("""(?:www\.|m\.)?facebook\.com/.+/videos/\d+"""),
            // Twitter/X
            Regex("""(?:www\.)?(?:twitter|x)\.com/.+/status/\d+"""),
            // Threads
            Regex("""(?:www\.)?threads\.net/@[\w.]+/post/[\w-]+"""),
            // TikTok
            Regex("""(?:www\.)?tiktok\.com/@[\w.]+/video/\d+"""),
            // Vimeo / Dailymotion
            Regex("""(?:www\.)?vimeo\.com/\d+"""),
            Regex("""(?:www\.)?dailymotion\.com/video/[\w-]+"""),
        )

        private val DIRECT_MEDIA_EXTS = listOf(
            ".mp4", ".mkv", ".webm", ".m4v", ".mov", ".flv", ".3gp",
            ".m4a", ".mp3", ".aac", ".ogg", ".opus",
        )

        private val MANIFEST_EXTS = listOf(".m3u8", ".mpd", ".ism")

        private val MEDIA_CONTENT_TYPES = listOf(
            "video/", "application/vnd.apple.mpegurl", "application/dash+xml", "application/x-mpegurl"
        )

        fun shouldBypassTlsMitm(hostname: String): Boolean {
            val lower = hostname.lowercase()
            return lower.contains("googlevideo.com") ||
                    lower.contains("googleapis.com") ||
                    lower.contains("youtube.com") ||
                    lower.contains("youtu.be") ||
                    lower.contains("ytimg.com") ||
                    lower.contains("gvt1.com") ||
                    lower.contains("google.com") ||
                    lower.contains("gstatic.com") ||
                    lower.contains("googleusercontent.com") ||
                    lower.contains("doubleclick.net") ||
                    lower.contains("instagram.com") ||
                    lower.contains("cdninstagram.com") ||
                    lower.contains("facebook.com") ||
                    lower.contains("fbcdn.net") ||
                    lower.contains("fb.watch") ||
                    lower.contains("twitter.com") ||
                    lower.contains("x.com") ||
                    lower.contains("twimg.com") ||
                    lower.contains("tiktok.com") ||
                    lower.contains("tiktokcdn.com") ||
                    lower.contains("byteoversea.com") ||
                    lower.contains("netflix.com") ||
                    lower.contains("nflxvideo.net")
        }
    }

    suspend fun start() = withContext(Dispatchers.IO) {
        running = true
        try {
            val server = ServerSocket()
            server.reuseAddress = true
            server.bind(InetSocketAddress("127.0.0.1", PROXY_PORT))
            serverSocket = server
            Log.i(TAG, "Proxy server started on port ${server.localPort}")

            while (running) {
                try {
                    val clientSocket = server.accept()
                    Thread {
                        try {
                            handleConnection(clientSocket)
                        } catch (e: Exception) {
                            Log.d(TAG, "Connection handled/closed: ${e.message}")
                        } finally {
                            runCatching { clientSocket.close() }
                        }
                    }.start()
                } catch (e: Exception) {
                    if (running) Log.w(TAG, "Error accepting connection: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Proxy server startup failed: ${e.message}")
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        Log.i(TAG, "Proxy server stopped")
    }

    private fun handleConnection(clientSocket: Socket) {
        val clientInput = clientSocket.getInputStream()
        val clientOutput = clientSocket.getOutputStream()

        val requestLine = readLine(clientInput) ?: return
        val headers = readHeaders(clientInput)

        if (requestLine.startsWith("CONNECT ")) {
            handleConnectRequest(requestLine, clientSocket, clientInput, clientOutput)
        } else {
            handleHttpRequest(requestLine, headers, clientInput, clientOutput)
        }
    }

    private fun handleConnectRequest(
        requestLine: String,
        clientSocket: Socket,
        clientInput: InputStream,
        clientOutput: OutputStream,
    ) {
        val parts = requestLine.split(" ")
        if (parts.size < 2) return

        val hostPort = parts[1].split(":")
        val hostname = hostPort[0]
        val port = hostPort.getOrNull(1)?.toIntOrNull() ?: 443

        // Connect to the real destination using a protected socket
        val upstreamSocket = Socket()
        vpnService.protect(upstreamSocket)
        upstreamSocket.tcpNoDelay = true
        upstreamSocket.keepAlive = true
        clientSocket.tcpNoDelay = true
        clientSocket.keepAlive = true

        try {
            upstreamSocket.connect(InetSocketAddress(hostname, port), 10_000)
        } catch (e: Exception) {
            Log.w(TAG, "Cannot connect to $hostname:$port: ${e.message}")
            runCatching {
                clientOutput.write("HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray(Charsets.US_ASCII))
                clientOutput.flush()
            }
            return
        }

        // Acknowledge the CONNECT request
        try {
            clientOutput.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII))
            clientOutput.flush()
        } catch (e: Exception) {
            runCatching { upstreamSocket.close() }
            return
        }

        // Direct raw passthrough for domains that use certificate pinning or high-throughput CDN streaming
        // (e.g. googlevideo.com, youtube.com, googleapis.com, instagram.com). Intercepting TLS on these domains
        // triggers certificate pinning errors in apps and causes YouTube video playback to fail or stall.
        if (shouldBypassTlsMitm(hostname)) {
            Log.d(TAG, "Direct TLS passthrough for pinned/CDN host: $hostname")
            try {
                relayBidirectional(
                    clientInput, clientOutput,
                    upstreamSocket.getInputStream(), upstreamSocket.getOutputStream(),
                    clientSocket = clientSocket, serverSocket = upstreamSocket
                )
            } catch (e: Exception) {
                Log.d(TAG, "Passthrough finished for $hostname: ${e.message}")
            } finally {
                runCatching { upstreamSocket.close() }
            }
            return
        }

        // Perform TLS MITM
        try {
            val (leafCert, leafKey) = certificateManager.getOrCreateLeafCertificate(hostname)
            val rootCert = certificateManager.rootCaCert
            val certChain = if (rootCert != null) arrayOf(leafCert, rootCert) else arrayOf(leafCert)

            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(arrayOf(SingleCertKeyManager(leafKey, certChain)), null, null)

            // Wrap client socket in server mode
            val sslClientSocket = sslContext.socketFactory.createSocket(
                clientSocket, hostname, clientSocket.port, false
            ) as SSLSocket
            sslClientSocket.useClientMode = false
            sslClientSocket.startHandshake()

            // Wrap upstream socket in client mode
            val realSslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslUpstreamSocket = realSslFactory.createSocket(
                upstreamSocket, hostname, port, true
            ) as SSLSocket
            sslUpstreamSocket.useClientMode = true
            sslUpstreamSocket.startHandshake()

            val sslClientIn = sslClientSocket.inputStream
            val sslClientOut = sslClientSocket.outputStream
            val sslUpstreamIn = sslUpstreamSocket.inputStream
            val sslUpstreamOut = sslUpstreamSocket.outputStream

            // Read the decrypted HTTP request
            val httpReqLine = readLine(sslClientIn)
            val httpReqHeaders = readHeaders(sslClientIn)

            if (httpReqLine != null) {
                val path = httpReqLine.split(" ").getOrNull(1) ?: "/"
                val fullUrl = if (path.startsWith("http")) path else "https://$hostname$path"

                // Check for video or media request
                inspectAndEmitIfMedia(fullUrl, httpReqHeaders, hostname)

                // Forward request to real server
                sslUpstreamOut.write("$httpReqLine\r\n".toByteArray(Charsets.ISO_8859_1))
                httpReqHeaders.forEach { sslUpstreamOut.write("$it\r\n".toByteArray(Charsets.ISO_8859_1)) }
                sslUpstreamOut.write("\r\n".toByteArray(Charsets.ISO_8859_1))
                sslUpstreamOut.flush()

                // Read server response line and headers
                val responseLine = readLine(sslUpstreamIn)
                val responseHeaders = readHeaders(sslUpstreamIn)

                if (responseLine != null) {
                    val contentType = responseHeaders.find {
                        it.lowercase().startsWith("content-type:")
                    }?.substringAfter(":")?.trim()

                    // If Content-Type is video/stream and wasn't emitted by URL pattern, emit now
                    if (contentType != null && isMediaContentType(contentType)) {
                        inspectAndEmitIfMedia(fullUrl, httpReqHeaders, hostname, contentType)
                    }

                    // Forward response to client
                    sslClientOut.write("$responseLine\r\n".toByteArray(Charsets.ISO_8859_1))
                    responseHeaders.forEach { sslClientOut.write("$it\r\n".toByteArray(Charsets.ISO_8859_1)) }
                    sslClientOut.write("\r\n".toByteArray(Charsets.ISO_8859_1))
                    sslClientOut.flush()
                }

                // Relay the remainder bidirectionally
                relayBidirectional(sslClientIn, sslClientOut, sslUpstreamIn, sslUpstreamOut)
            }

            runCatching { sslClientSocket.close() }
            runCatching { sslUpstreamSocket.close() }
        } catch (e: Exception) {
            Log.d(TAG, "TLS MITM passthrough for $hostname: ${e.message}")
            // If TLS handshake fails (client rejects cert due to cert pinning),
            // tunnel raw bytes if sockets are still alive
            runCatching {
                relayBidirectional(clientInput, clientOutput, upstreamSocket.getInputStream(), upstreamSocket.getOutputStream())
            }
        } finally {
            runCatching { upstreamSocket.close() }
        }
    }

    private fun handleHttpRequest(
        requestLine: String,
        headers: List<String>,
        clientInput: InputStream,
        clientOutput: OutputStream,
    ) {
        val parts = requestLine.split(" ")
        if (parts.size < 2) return
        val rawUrl = parts[1]

        val hostHeader = headers.find { it.lowercase().startsWith("host:") }
            ?.substringAfter(":")?.trim()
        val hostname = hostHeader?.split(":")?.get(0) ?: "unknown"
        val port = hostHeader?.split(":")?.getOrNull(1)?.toIntOrNull() ?: 80

        val fullUrl = if (rawUrl.startsWith("http")) rawUrl else "http://$hostname$rawUrl"

        // Check for media
        inspectAndEmitIfMedia(fullUrl, headers, hostname)

        val upstreamSocket = Socket()
        vpnService.protect(upstreamSocket)

        try {
            upstreamSocket.connect(InetSocketAddress(hostname, port), 10_000)
            val upstreamOut = upstreamSocket.getOutputStream()
            val upstreamIn = upstreamSocket.getInputStream()

            upstreamOut.write("$requestLine\r\n".toByteArray(Charsets.ISO_8859_1))
            headers.forEach { upstreamOut.write("$it\r\n".toByteArray(Charsets.ISO_8859_1)) }
            upstreamOut.write("\r\n".toByteArray(Charsets.ISO_8859_1))
            upstreamOut.flush()

            relayBidirectional(clientInput, clientOutput, upstreamIn, upstreamOut)
        } catch (e: Exception) {
            Log.w(TAG, "Plain HTTP forwarding failed to $hostname: ${e.message}")
        } finally {
            runCatching { upstreamSocket.close() }
        }
    }

    private fun inspectAndEmitIfMedia(
        url: String,
        headers: List<String>,
        hostname: String,
        contentType: String? = null,
    ) {
        // Special check: YouTube videoplayback CDN stream URL
        if (url.contains("googlevideo.com/videoplayback") || url.contains("videoplayback?")) {
            val parsedUri = runCatching { Uri.parse(url) }.getOrNull()
            val docId = parsedUri?.getQueryParameter("docid") ?: parsedUri?.getQueryParameter("id")
            if (docId != null && !docId.startsWith("o-")) {
                val ytUrl = "https://www.youtube.com/watch?v=$docId"
                emitDetection(ytUrl, headers, "YouTube", "com.google.android.youtube", null)
                return
            }
        }

        // Check video page URLs
        for (pattern in PAGE_URL_PATTERNS) {
            if (pattern.containsMatchIn(url)) {
                val appLabel = guessAppLabel(hostname)
                val pkg = guessPackage(hostname)
                emitDetection(url, headers, appLabel, pkg, null)
                return
            }
        }

        // Check direct media files (.mp4, .mkv, .webm, etc.)
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
        if (DIRECT_MEDIA_EXTS.any { cleanPath.endsWith(it) } || (contentType != null && contentType.startsWith("video/"))) {
            val appLabel = guessAppLabel(hostname)
            val pkg = guessPackage(hostname)
            emitDetection(url, headers, appLabel, pkg, "MP4")
            return
        }

        // Check streaming manifests (.m3u8, .mpd)
        if (MANIFEST_EXTS.any { cleanPath.endsWith(it) } || (contentType != null && (contentType.contains("mpegurl") || contentType.contains("dash+xml")))) {
            val appLabel = guessAppLabel(hostname)
            val pkg = guessPackage(hostname)
            val kind = if (cleanPath.endsWith(".mpd") || contentType?.contains("dash") == true) "DASH" else "HLS"
            emitDetection(url, headers, appLabel, pkg, kind)
            return
        }
    }

    private fun emitDetection(
        url: String,
        headers: List<String>,
        appLabel: String,
        packageName: String,
        kind: String?,
    ) {
        val requestHeaders = parseRequestHeaders(headers)
        val request = DetectedMediaRequest(
            sourcePackageName = packageName,
            sourceAppLabel = appLabel,
            videoTitle = null,
            url = url,
            headers = requestHeaders,
            kind = kind,
        )
        onMediaRequestDetected(request)
        Log.i(TAG, "Detected video media: $url from $appLabel ($kind)")
    }

    private fun isMediaContentType(ct: String): Boolean =
        MEDIA_CONTENT_TYPES.any { ct.lowercase().contains(it) }

    private fun guessAppLabel(hostname: String): String = when {
        hostname.contains("youtube") || hostname.contains("youtu.be") || hostname.contains("googlevideo") -> "YouTube"
        hostname.contains("instagram") -> "Instagram"
        hostname.contains("facebook") || hostname.contains("fb.watch") || hostname.contains("fbcdn") -> "Facebook"
        hostname.contains("twitter") || hostname.contains("x.com") || hostname.contains("twimg") -> "Twitter/X"
        hostname.contains("threads.net") -> "Threads"
        hostname.contains("tiktok") -> "TikTok"
        hostname.contains("vimeo") -> "Vimeo"
        hostname.contains("dailymotion") -> "Dailymotion"
        else -> "Chrome"
    }

    private fun guessPackage(hostname: String): String = when {
        hostname.contains("youtube") || hostname.contains("youtu.be") || hostname.contains("googlevideo") -> "com.google.android.youtube"
        hostname.contains("instagram") -> "com.instagram.android"
        hostname.contains("facebook") || hostname.contains("fb.watch") || hostname.contains("fbcdn") -> "com.facebook.katana"
        hostname.contains("twitter") || hostname.contains("x.com") || hostname.contains("twimg") -> "com.twitter.android"
        hostname.contains("threads.net") -> "com.instagram.barcelona"
        else -> "com.android.chrome"
    }

    private fun relayBidirectional(
        clientIn: InputStream, clientOut: OutputStream,
        serverIn: InputStream, serverOut: OutputStream,
        clientSocket: Socket? = null, serverSocket: Socket? = null,
    ) {
        val clientToServer = Thread({
            try {
                val buf = ByteArray(65536)
                var n: Int
                while (clientIn.read(buf).also { n = it } > 0) {
                    serverOut.write(buf, 0, n)
                    serverOut.flush()
                }
            } catch (_: Exception) {}
            finally {
                runCatching { serverSocket?.shutdownOutput() }
            }
        }, "Proxy-C2S").apply { isDaemon = true; start() }

        try {
            val buf = ByteArray(65536)
            var n: Int
            while (serverIn.read(buf).also { n = it } > 0) {
                clientOut.write(buf, 0, n)
                clientOut.flush()
            }
        } catch (_: Exception) {}
        finally {
            runCatching { clientSocket?.shutdownOutput() }
        }

        try { clientToServer.join() } catch (_: Exception) {}
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        var b: Int
        while (input.read().also { b = it } != -1) {
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 8192) break
        }
        return if (sb.isNotEmpty()) sb.toString() else null
    }

    private fun readHeaders(input: InputStream): List<String> {
        val headers = mutableListOf<String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            headers.add(line)
            if (headers.size > 100) break
        }
        return headers
    }

    private fun parseRequestHeaders(headers: List<String>): RequestHeaders {
        var origin: String? = null
        var referer: String? = null
        var userAgent: String? = null
        var cookie: String? = null
        val custom = mutableListOf<CustomHeader>()

        for (header in headers) {
            val colonIdx = header.indexOf(':')
            if (colonIdx < 0) continue
            val key = header.substring(0, colonIdx).trim()
            val value = header.substring(colonIdx + 1).trim()
            val lowerKey = key.lowercase()
            when {
                lowerKey == "origin" -> origin = value
                lowerKey == "referer" -> referer = value
                lowerKey == "user-agent" -> userAgent = value
                lowerKey == "cookie" -> cookie = value
                lowerKey.startsWith("sec-") ||
                lowerKey in listOf("host", "accept", "accept-encoding", "accept-language", "connection", "priority", "range", "upgrade-insecure-requests") -> {}
                else -> custom.add(CustomHeader(key, value))
            }
        }
        return RequestHeaders(origin, referer, userAgent, cookie, custom)
    }
}

private class SingleCertKeyManager(
    private val privateKey: PrivateKey,
    private val certChain: Array<X509Certificate>,
) : X509ExtendedKeyManager() {
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? = null
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf("cert")
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String = "cert"
    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?): String = "cert"
    override fun getCertificateChain(alias: String?): Array<X509Certificate> = certChain
    override fun getPrivateKey(alias: String?): PrivateKey = privateKey
}
