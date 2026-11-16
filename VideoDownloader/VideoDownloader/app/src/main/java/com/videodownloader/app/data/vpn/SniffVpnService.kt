package com.videodownloader.app.data.vpn

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import com.videodownloader.app.data.model.RequestHeaders
import com.videodownloader.app.data.notification.CHANNEL_VPN_SERVICE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-app VPN that routes traffic from monitored apps through [LocalProxyServer]
 * (HTTP/HTTPS MITM proxy) and [TunPacketRelay] (DNS + TCP).
 *
 * It terminates TLS locally using the root CA installed in the Android certificate store,
 * intercepts full video page URLs and streaming manifests/files, and emits them to
 * [VideoDetectionBus] for instant parsing and notification.
 */
class SniffVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var proxyJob: Job? = null
    private var localProxy: LocalProxyServer? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private var relay: TunPacketRelay? = null
    private var relayThread: Thread? = null
    private var monitoredPackages: Set<String> = emptySet()

    /** key = "url" → last emit time, to avoid spamming the same detection. */
    private val recentDetections = ConcurrentHashMap<String, Long>()

    companion object {
        private const val TAG = "SniffVpnService"
        const val EXTRA_MONITORED_PACKAGES = "monitored_packages"
        private const val NOTIF_ID = 4201
        private const val TUN_ADDRESS = "10.0.0.2"
        private const val DETECTION_COOLDOWN_MS = 15_000L

        /** True while a tunnel is established in this process. */
        @Volatile
        var isRunning: Boolean = false
            private set
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val packages = intent?.getStringArrayListExtra(EXTRA_MONITORED_PACKAGES).orEmpty()
        if (packages.isEmpty()) {
            Log.w(TAG, "No monitored packages provided, stopping service")
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIF_ID, buildForegroundNotification())
        teardown()

        val certManager = CertificateManager(this)
        certManager.ensureCaGenerated()

        // Start in-process local HTTP/HTTPS MITM proxy server
        val proxy = LocalProxyServer(
            certificateManager = certManager,
            vpnService = this,
            onMediaRequestDetected = { req -> handleDetection(req) }
        )
        localProxy = proxy
        proxyJob = serviceScope.launch {
            proxy.start()
        }

        val builder = Builder()
            .setSession("VidGrab")
            .addAddress(TUN_ADDRESS, 32)
            .addRoute("0.0.0.0", 0)
            .setMtu(1500)
            .setBlocking(true)

        // Set HTTP/HTTPS proxy for the VPN interface (Android 10+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", proxy.port))
            Log.i(TAG, "Configured HTTP proxy for VPN: 127.0.0.1:${proxy.port}")
        }

        // Add real active DNS servers
        val dnsList = getActiveDnsServers()
        for (dns in dnsList) {
            builder.addDnsServer(dns)
        }

        // Apps with strict certificate pinning (e.g. native YouTube) fail or stall when routed
        // through a TUN MITM relay. YouTube is monitored with 100% accuracy via
        // MediaDetectionAccessibilityService instead of VPN network interception.
        val vpnPackages = packages.filterNot {
            it == "com.google.android.youtube" || it == "com.google.android.apps.youtube.music"
        }

        // Add allowed monitored apps
        val added = mutableSetOf<String>()
        for (pkg in vpnPackages) {
            try {
                builder.addAllowedApplication(pkg)
                added += pkg
            } catch (_: PackageManager.NameNotFoundException) {
                Log.w(TAG, "Package not found, skipping: $pkg")
            }
        }
        if (added.isEmpty()) {
            Log.i(TAG, "No proxy-compatible apps to route via VPN (handled by Accessibility service)")
            // Return START_STICKY so service stays in foreground state for notification/lifecycle
            return START_STICKY
        }
        monitoredPackages = added

        val tun = try {
            builder.establish()
        } catch (e: Exception) {
            Log.e(TAG, "VPN establish() failed: ${e.message}", e)
            null
        }
        if (tun == null) {
            Log.w(TAG, "VPN not established")
            stopSelf()
            return START_NOT_STICKY
        }
        tunInterface = tun

        val r = TunPacketRelay(
            tunFd = tun,
            vpnService = this,
            onVideoDomain = { domain, _ -> handleDnsVideoDomain(domain) },
            onHttpDetection = { info -> handleTcpInfo(info) },
        )
        relay = r
        relayThread = Thread({ r.start() }, "VidGrab-TunRelay").apply {
            isDaemon = true
            start()
        }

        isRunning = true
        Log.i(TAG, "VPN started: monitoring ${added.size} apps with proxy port ${proxy.port}")
        return START_STICKY
    }

    private fun getActiveDnsServers(): List<InetAddress> {
        val servers = mutableListOf<InetAddress>()
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val activeNetwork = cm?.activeNetwork
            val linkProps = cm?.getLinkProperties(activeNetwork)
            linkProps?.dnsServers?.forEach { addr ->
                if (addr is Inet4Address) servers.add(addr)
            }
        } catch (_: Exception) {}

        if (servers.isEmpty()) {
            runCatching { servers.add(InetAddress.getByName("10.0.2.3")) }
            runCatching { servers.add(InetAddress.getByName("1.1.1.1")) }
            runCatching { servers.add(InetAddress.getByName("8.8.8.8")) }
        }
        return servers
    }

    private fun handleDetection(request: DetectedMediaRequest) {
        val now = System.currentTimeMillis()
        val key = request.url
        val last = recentDetections[key]
        if (last != null && now - last < DETECTION_COOLDOWN_MS) return
        recentDetections[key] = now
        recentDetections.entries.removeIf { now - it.value > 5 * 60_000 }

        VideoDetectionBus.emit(request)
        Log.i(TAG, "Emitted media detection: ${request.url} (${request.sourceAppLabel})")
    }

    private fun handleDnsVideoDomain(domain: String) {
        Log.d(TAG, "DNS lookup for video domain: $domain")
    }

    private fun handleTcpInfo(info: TcpSessionInfo) {
        val url = info.detectedUrl ?: return
        handleDetection(
            DetectedMediaRequest(
                sourcePackageName = guessPackage(info.dstHost),
                sourceAppLabel = guessAppLabel(info.dstHost),
                videoTitle = null,
                url = url,
                headers = RequestHeaders(),
            )
        )
    }

    private fun guessAppLabel(domain: String): String = when {
        domain.contains("youtube") || domain.contains("youtu.be") || domain.contains("googlevideo") -> "YouTube"
        domain.contains("instagram") -> "Instagram"
        domain.contains("facebook") || domain.contains("fb.watch") || domain.contains("fbcdn") -> "Facebook"
        domain.contains("twitter") || domain.contains("x.com") || domain.contains("twimg") -> "Twitter/X"
        domain.contains("threads.net") -> "Threads"
        domain.contains("tiktok") -> "TikTok"
        else -> "Chrome"
    }

    private fun guessPackage(domain: String): String = when {
        domain.contains("youtube") || domain.contains("youtu.be") || domain.contains("googlevideo") -> "com.google.android.youtube"
        domain.contains("instagram") -> "com.instagram.android"
        domain.contains("facebook") || domain.contains("fb.watch") || domain.contains("fbcdn") -> "com.facebook.katana"
        domain.contains("twitter") || domain.contains("x.com") || domain.contains("twimg") -> "com.twitter.android"
        domain.contains("threads.net") -> "com.instagram.barcelona"
        else -> "com.android.chrome"
    }

    private fun teardown() {
        isRunning = false
        relay?.stop()
        relay = null
        relayThread?.interrupt()
        relayThread = null

        localProxy?.stop()
        localProxy = null
        proxyJob?.cancel()
        proxyJob = null

        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    override fun onDestroy() {
        Log.i(TAG, "VPN service stopping")
        teardown()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onRevoke() {
        Log.i(TAG, "VPN permission revoked")
        teardown()
        stopSelf()
        super.onRevoke()
    }

    private fun buildForegroundNotification() =
        NotificationCompat.Builder(this, CHANNEL_VPN_SERVICE)
            .setContentTitle("VidGrab Background Detection")
            .setContentText("Monitoring apps for video streams")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .build()
}
