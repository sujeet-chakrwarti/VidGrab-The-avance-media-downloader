package com.videodownloader.app.data.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer

/**
 * Full-traffic TUN relay handling DNS (UDP port 53), QUIC (UDP port 443), and TCP.
 *
 * DNS queries are forwarded to the device's real upstream resolvers (via ConnectivityManager)
 * and the resolved hostnames are mapped in [tcpHandler.dnsCache].
 *
 * QUIC (UDP port 443) packets receive an immediate ICMP Port Unreachable reply, which
 * forces Chrome and media players to fall back to TCP/TLS so traffic can be inspected.
 *
 * TCP connections are delegated to [TcpSessionHandler] which maintains per-connection
 * state and relays data via protected sockets.
 */
class TunPacketRelay(
    private val tunFd: ParcelFileDescriptor,
    private val vpnService: VpnService,
    private val onVideoDomain: (domain: String, ownerUid: Int) -> Unit,
    private val onHttpDetection: ((TcpSessionInfo) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "TunPacketRelay"
        private const val BUFFER_SIZE = 32767
        private const val DNS_PORT = 53

        /** Known video CDN / platform domain suffixes. */
        val VIDEO_DOMAIN_PATTERNS = listOf(
            "googlevideo.com", "youtube.com", "youtu.be", "ytimg.com",
            "music.youtube.com",
            "fbcdn.net", "fbvideo.com", "cdninstagram.com", "instagram.com",
            "facebook.com", "fb.watch",
            "tiktokcdn.com", "tiktokv.com", "tiktokcdn-us.com", "byteoversea.com", "musical.ly",
            "video.twimg.com", "pscp.tv", "twitter.com", "x.com",
            "threads.net",
            "vimeocdn.com", "vimeo.com",
            "dailymotion.com", "dmcdn.net",
            "v.redd.it", "redditmedia.com",
            "nflxvideo.net", "hotstar.com", "jiocinema.com", "mxplay.com",
            "bilivideo.com", "bilibili.com", "nicovideo.jp",
            "soundcloud.com", "bandcamp.com",
        )

        private val EXCLUDED_LABEL_PREFIXES = listOf(
            "pagead", "googleads", "doubleclick", "analytics", "tracking", "pixel", "beacon",
        )

        fun matchesVideoDomain(domain: String): Boolean {
            val labels = domain.split('.')
            if (labels.any { label -> EXCLUDED_LABEL_PREFIXES.any { label.startsWith(it) } }) return false
            return VIDEO_DOMAIN_PATTERNS.any { domain == it || domain.endsWith(".$it") }
        }
    }

    @Volatile private var running = false
    private lateinit var tcpHandler: TcpSessionHandler
    private var selectorThread: Thread? = null

    fun isRunning() = running

    fun start() {
        running = true
        val input = FileInputStream(tunFd.fileDescriptor)
        val output = FileOutputStream(tunFd.fileDescriptor)

        tcpHandler = TcpSessionHandler(vpnService, output) { info ->
            onHttpDetection?.invoke(info)
        }

        // Start NIO selector loop on its own thread
        selectorThread = Thread({
            try {
                tcpHandler.runSelectorLoop()
            } catch (e: Exception) {
                if (running) Log.w(TAG, "Selector loop error: ${e.message}")
            }
        }, "VidGrab-TcpSelector").apply { isDaemon = true; start() }

        val buffer = ByteArray(BUFFER_SIZE)
        Log.i(TAG, "TUN relay started (DNS + TCP + QUIC reject)")

        while (running) {
            val length = try {
                input.read(buffer)
            } catch (e: Exception) {
                if (running) Log.w(TAG, "TUN read failed: ${e.message}")
                break
            }
            if (length <= 0) continue
            val packet = buffer.copyOf(length)

            try {
                val version = (packet[0].toInt() and 0xFF) shr 4
                if (version != 4) continue // IPv4 only

                val ihl = (packet[0].toInt() and 0x0F) * 4
                val protocol = packet[9].toInt() and 0xFF

                when (protocol) {
                    17 -> handleUdp(packet, ihl, output)
                    6  -> tcpHandler.handleTcpPacket(packet)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Packet processing error: ${e.message}")
            }
        }
        Log.i(TAG, "TUN relay stopped")
    }

    fun stop() {
        running = false
        tcpHandler.shutdown()
        selectorThread?.interrupt()
    }

    // ── UDP Handler ──────────────────────────────────────────────────────────

    private fun handleUdp(packet: ByteArray, ihl: Int, output: FileOutputStream) {
        if (packet.size < ihl + 8) return
        val buf = ByteBuffer.wrap(packet, ihl, packet.size - ihl)
        val srcIp = packet.copyOfRange(12, 16)
        val dstIp = packet.copyOfRange(16, 20)
        buf.position(0)
        val srcPort = buf.short.toInt() and 0xFFFF
        val dstPort = buf.short.toInt() and 0xFFFF

        // QUIC (port 443) -> send ICMP Port Unreachable to trigger instant TCP fallback
        if (dstPort == 443) {
            sendIcmpPortUnreachable(packet, output)
            return
        }

        if (dstPort != DNS_PORT) return

        val payload = packet.copyOfRange(ihl + 8, packet.size)
        if (payload.size < 12) return

        extractDomain(payload)?.let { domain ->
            if (matchesVideoDomain(domain)) {
                onVideoDomain(domain, -1)
            }
        }

        val answer = forwardDns(payload) ?: return

        extractDomain(payload)?.let { domain ->
            extractAnswerIps(answer).forEach { ip ->
                tcpHandler.dnsCache[ip] = domain
            }
        }

        val response = buildIpUdpPacket(dstIp, srcIp, DNS_PORT, srcPort, answer)
        try {
            synchronized(output) { output.write(response) }
        } catch (e: Exception) {
            if (running) Log.w(TAG, "TUN write failed: ${e.message}")
        }
    }

    private fun getUpstreamDnsServers(): List<InetAddress> {
        val servers = mutableListOf<InetAddress>()
        try {
            val cm = vpnService.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val activeNetwork = cm?.activeNetwork
            val linkProps = cm?.getLinkProperties(activeNetwork)
            linkProps?.dnsServers?.forEach { addr ->
                if (addr is java.net.Inet4Address) servers.add(addr)
            }
        } catch (_: Exception) {}

        // Fallbacks: emulator host DNS (10.0.2.3), Cloudflare, Google
        if (servers.isEmpty()) {
            runCatching { servers.add(InetAddress.getByName("10.0.2.3")) }
            runCatching { servers.add(InetAddress.getByName("1.1.1.1")) }
            runCatching { servers.add(InetAddress.getByName("8.8.8.8")) }
        }
        return servers
    }

    private fun forwardDns(query: ByteArray): ByteArray? {
        val servers = getUpstreamDnsServers()
        for (server in servers) {
            try {
                DatagramSocket().use { socket ->
                    vpnService.protect(socket)
                    socket.soTimeout = 2500
                    socket.send(DatagramPacket(query, query.size, server, DNS_PORT))
                    val resp = ByteArray(BUFFER_SIZE)
                    val pkt = DatagramPacket(resp, resp.size)
                    socket.receive(pkt)
                    return resp.copyOf(pkt.length)
                }
            } catch (_: Exception) {
                // Try next DNS server
            }
        }
        return null
    }

    /** Extract queried domain name from a DNS query payload. */
    private fun extractDomain(dns: ByteArray): String? {
        val flags = ((dns[2].toInt() and 0xFF) shl 8) or (dns[3].toInt() and 0xFF)
        if (flags and 0x8000 != 0) return null
        val sb = StringBuilder()
        var offset = 12
        while (offset < dns.size) {
            val len = dns[offset].toInt() and 0xFF
            if (len == 0) break
            if (len and 0xC0 != 0 || offset + 1 + len > dns.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(dns, offset + 1, len, Charsets.US_ASCII))
            offset += 1 + len
        }
        return sb.toString().lowercase().takeIf { it.isNotEmpty() }
    }

    /** Extract IPv4 addresses from DNS response A-records. */
    private fun extractAnswerIps(dns: ByteArray): List<String> {
        val ips = mutableListOf<String>()
        try {
            val qdCount = ((dns[4].toInt() and 0xFF) shl 8) or (dns[5].toInt() and 0xFF)
            val anCount = ((dns[6].toInt() and 0xFF) shl 8) or (dns[7].toInt() and 0xFF)
            var offset = 12

            for (q in 0 until qdCount) {
                while (offset < dns.size) {
                    val len = dns[offset].toInt() and 0xFF
                    if (len == 0) { offset++; break }
                    if (len and 0xC0 != 0) { offset += 2; break }
                    offset += 1 + len
                }
                offset += 4 // type (2) + class (2)
            }

            for (a in 0 until anCount) {
                if (offset >= dns.size) break
                if (dns[offset].toInt() and 0xC0 != 0) offset += 2
                else while (offset < dns.size && dns[offset].toInt() != 0) offset++

                if (offset + 10 > dns.size) break
                val type = ((dns[offset].toInt() and 0xFF) shl 8) or (dns[offset + 1].toInt() and 0xFF)
                val rdLen = ((dns[offset + 8].toInt() and 0xFF) shl 8) or (dns[offset + 9].toInt() and 0xFF)
                offset += 10
                if (type == 1 && rdLen == 4 && offset + 4 <= dns.size) {
                    val ip = "${dns[offset].toInt() and 0xFF}.${dns[offset + 1].toInt() and 0xFF}." +
                            "${dns[offset + 2].toInt() and 0xFF}.${dns[offset + 3].toInt() and 0xFF}"
                    ips.add(ip)
                }
                offset += rdLen
            }
        } catch (_: Exception) {}
        return ips
    }

    private fun buildIpUdpPacket(
        srcIp: ByteArray, dstIp: ByteArray, srcPort: Int, dstPort: Int, payload: ByteArray,
    ): ByteArray {
        val total = 28 + payload.size
        val buf = ByteBuffer.allocate(total)
        buf.put(0x45.toByte()).put(0)
        buf.putShort(total.toShort()).putShort(0).putShort(0x4000.toShort())
        buf.put(64).put(17).putShort(0)
        buf.put(srcIp).put(dstIp)

        val arr = buf.array()
        var sum = 0L
        for (i in 0 until 20 step 2) {
            sum += ((arr[i].toInt() and 0xFF) shl 8) or (arr[i + 1].toInt() and 0xFF)
        }
        while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        buf.putShort(10, (sum.inv() and 0xFFFF).toShort())

        buf.position(20)
        buf.putShort(srcPort.toShort()).putShort(dstPort.toShort())
        buf.putShort((8 + payload.size).toShort()).putShort(0)
        buf.put(payload)
        return arr
    }

    /**
     * Sends ICMP Port Unreachable (Type 3, Code 3) packet into the TUN.
     * Tells kernel UDP 443 is closed so QUIC immediately falls back to TCP.
     */
    private fun sendIcmpPortUnreachable(originalPacket: ByteArray, output: FileOutputStream) {
        if (originalPacket.size < 28) return
        val ipLen = (originalPacket[0].toInt() and 0x0F) * 4
        val icmpPayloadLen = minOf(originalPacket.size, ipLen + 8)

        val totalLen = 20 + 8 + icmpPayloadLen
        val buf = ByteBuffer.allocate(totalLen)

        // IP Header
        buf.put(0x45.toByte()).put(0)
        buf.putShort(totalLen.toShort()).putShort(0).putShort(0x4000.toShort())
        buf.put(64).put(1) // Protocol 1 = ICMP
        buf.putShort(0)
        buf.put(originalPacket.copyOfRange(16, 20)) // Src IP = orig Dst IP
        buf.put(originalPacket.copyOfRange(12, 16)) // Dst IP = orig Src IP

        val arr = buf.array()
        var ipSum = 0L
        for (i in 0 until 20 step 2) {
            ipSum += ((arr[i].toInt() and 0xFF) shl 8) or (arr[i + 1].toInt() and 0xFF)
        }
        while (ipSum shr 16 != 0L) ipSum = (ipSum and 0xFFFF) + (ipSum shr 16)
        buf.putShort(10, (ipSum.inv() and 0xFFFF).toShort())

        // ICMP Header (Type 3, Code 3)
        buf.position(20)
        buf.put(3) // Type: Destination Unreachable
        buf.put(3) // Code: Port Unreachable
        buf.putShort(0) // Checksum placeholder
        buf.putInt(0) // 4 unused bytes

        // ICMP Data: original IP header + 8 bytes of original payload
        buf.put(originalPacket, 0, icmpPayloadLen)

        var icmpSum = 0L
        for (i in 20 until totalLen - 1 step 2) {
            icmpSum += ((arr[i].toInt() and 0xFF) shl 8) or (arr[i + 1].toInt() and 0xFF)
        }
        if ((totalLen - 20) % 2 != 0) {
            icmpSum += (arr[totalLen - 1].toInt() and 0xFF) shl 8
        }
        while (icmpSum shr 16 != 0L) icmpSum = (icmpSum and 0xFFFF) + (icmpSum shr 16)
        buf.putShort(22, (icmpSum.inv() and 0xFFFF).toShort())

        try {
            synchronized(output) { output.write(arr) }
        } catch (_: Exception) {}
    }
}
