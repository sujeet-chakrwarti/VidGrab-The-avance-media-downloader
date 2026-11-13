package com.videodownloader.app.data.vpn

import android.net.VpnService
import android.util.Log
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

// ─── TCP flags ──────────────────────────────────────────────────────────────────
private const val TCP_FIN = 0x01
private const val TCP_SYN = 0x02
private const val TCP_RST = 0x04
private const val TCP_PSH = 0x08
private const val TCP_ACK = 0x10
private const val IP4_HEADER_LEN = 20
private const val TCP_HEADER_LEN = 20
private const val TCP_MSS = 1400          // max payload per segment
private const val WINDOW_SIZE = 65535
private const val SESSION_TIMEOUT_MS = 120_000L

/**
 * Manages a pool of user-space TCP sessions bridging the TUN interface with real
 * protected sockets.
 *
 * Flow:
 *  1. App sends SYN → TUN.
 *  2. We parse it, open a protected [SocketChannel] to the real destination,
 *     and write SYN-ACK back into the TUN.
 *  3. Data from TUN is forwarded to the [SocketChannel]; data read from the
 *     [SocketChannel] is written as TCP DATA back into the TUN.
 *  4. FIN/RST cleanly close both sides.
 *
 * A single [Selector] multiplexes reads from all remote sockets so we don't
 * create a thread per connection.
 */
class TcpSessionHandler(
    private val vpnService: VpnService,
    private val tunOutput: FileOutputStream,
    private val onHttpRequest: ((session: TcpSessionInfo) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "TcpSessionHandler"
        private val seqSeed = AtomicLong(System.nanoTime() and 0x7FFFFFFFL)
    }

    private val sessions = ConcurrentHashMap<String, TcpSession>()
    val selector: Selector = Selector.open()

    // DNS-cache maintained by the relay: IP → hostname.
    val dnsCache = ConcurrentHashMap<String, String>()

    /** Look up the hostname for a destination IP via the DNS cache. */
    fun hostnameFor(ip: ByteArray): String? =
        dnsCache[InetAddress.getByAddress(ip).hostAddress]

    /** Called from the TUN-read thread for every TCP packet. */
    fun handleTcpPacket(packet: ByteArray) {
        val ip = parseIpHeader(packet) ?: return
        val tcp = parseTcpHeader(packet, ip.ihl) ?: return
        val key = sessionKey(ip.srcIp, tcp.srcPort, ip.dstIp, tcp.dstPort)

        when {
            tcp.isSyn && !tcp.isAck -> handleSyn(key, ip, tcp)
            tcp.isRst               -> handleRst(key)
            tcp.isFin               -> handleFin(key, ip, tcp)
            tcp.isAck               -> handleAck(key, ip, tcp, packet)
        }
    }

    // ── SYN → open real socket, reply SYN-ACK ────────────────────────────────

    private fun handleSyn(key: String, ip: IpHeader, tcp: TcpHeader) {
        sessions[key]?.cleanup()

        val dstAddr = InetAddress.getByAddress(ip.dstIp)
        val dstHost = hostnameFor(ip.dstIp) ?: dstAddr.hostAddress ?: dstAddr.toString()
        val dstPort = tcp.dstPort

        val channel = SocketChannel.open()
        channel.configureBlocking(false)
        vpnService.protect(channel.socket())

        val session = TcpSession(
            key        = key,
            srcIp      = ip.srcIp.copyOf(),
            srcPort    = tcp.srcPort,
            dstIp      = ip.dstIp.copyOf(),
            dstPort    = dstPort,
            dstHost    = dstHost,
            channel    = channel,
            localSeq   = seqSeed.getAndIncrement(),
            remoteSeq  = tcp.seqNumber + 1,  // SYN consumes one seq
        )
        sessions[key] = session

        try {
            channel.connect(InetSocketAddress(dstAddr, dstPort))
        } catch (e: Exception) {
            Log.w(TAG, "connect() failed for $dstHost:$dstPort: ${e.message}")
            sendRst(session, ip, tcp)
            session.cleanup()
            sessions.remove(key)
            return
        }

        // Register for connect-finish + read events
        channel.register(selector, SelectionKey.OP_CONNECT or SelectionKey.OP_READ, session)
        selector.wakeup()

        // SYN-ACK back to the app
        session.state = TcpState.SYN_RECEIVED
        sendPacket(
            session.dstIp, session.srcIp,
            session.dstPort, session.srcPort,
            session.localSeq, session.remoteSeq,
            TCP_SYN or TCP_ACK, WINDOW_SIZE,
        )
        session.localSeq++ // SYN-ACK consumes one seq
    }

    // ── ACK / DATA ───────────────────────────────────────────────────────────

    private fun handleAck(key: String, ip: IpHeader, tcp: TcpHeader, raw: ByteArray) {
        val session = sessions[key] ?: return
        session.lastActivity = System.currentTimeMillis()

        if (session.state == TcpState.SYN_RECEIVED) {
            session.state = TcpState.ESTABLISHED
        }

        if (tcp.payloadLength > 0 && session.state == TcpState.ESTABLISHED) {
            val payload = raw.copyOfRange(tcp.payloadOffset, tcp.payloadOffset + tcp.payloadLength)
            session.remoteSeq += tcp.payloadLength

            // ACK immediately
            sendPacket(
                session.dstIp, session.srcIp,
                session.dstPort, session.srcPort,
                session.localSeq, session.remoteSeq,
                TCP_ACK, WINDOW_SIZE,
            )

            // Inspect first data packet for HTTP / video URLs
            if (!session.firstPayloadSeen) {
                session.firstPayloadSeen = true
                inspectPayload(session, payload)
            }

            // Queue for writing to the remote socket
            session.pendingToRemote.offer(payload)
            val selKey = session.channel.keyFor(selector)
            selKey?.interestOpsOr(SelectionKey.OP_WRITE)
            selector.wakeup()
        }
    }

    // ── FIN ───────────────────────────────────────────────────────────────────

    private fun handleFin(key: String, ip: IpHeader, tcp: TcpHeader) {
        val session = sessions[key] ?: return
        session.remoteSeq = tcp.seqNumber + 1 // FIN consumes 1

        sendPacket(
            session.dstIp, session.srcIp,
            session.dstPort, session.srcPort,
            session.localSeq, session.remoteSeq,
            TCP_FIN or TCP_ACK, WINDOW_SIZE,
        )
        session.localSeq++
        session.cleanup()
        sessions.remove(key)
    }

    // ── RST ──────────────────────────────────────────────────────────────────

    private fun handleRst(key: String) {
        sessions.remove(key)?.cleanup()
    }

    // ── NIO selector loop (runs on its own thread) ───────────────────────────

    fun runSelectorLoop() {
        val buf = ByteBuffer.allocate(TCP_MSS + 256)
        while (selector.isOpen) {
            try {
                selector.select(2000)
            } catch (_: Exception) {
                break
            }
            val iter = selector.selectedKeys().iterator()
            while (iter.hasNext()) {
                val selKey = iter.next()
                iter.remove()
                val session = selKey.attachment() as? TcpSession ?: continue
                try {
                    if (selKey.isConnectable) finishConnect(session, selKey)
                    if (selKey.isValid && selKey.isWritable) flushToRemote(session, selKey)
                    if (selKey.isValid && selKey.isReadable) readFromRemote(session, buf)
                } catch (e: Exception) {
                    Log.w(TAG, "selector event error for ${session.key}: ${e.message}")
                    sendRstToApp(session)
                    session.cleanup()
                    sessions.remove(session.key)
                    selKey.cancel()
                }
            }
            reapStale()
        }
    }

    private fun finishConnect(session: TcpSession, selKey: SelectionKey) {
        if (session.channel.isConnectionPending) {
            session.channel.finishConnect()
        }
        selKey.interestOps(SelectionKey.OP_READ)
    }

    private fun flushToRemote(session: TcpSession, selKey: SelectionKey) {
        while (true) {
            val data = session.pendingToRemote.poll() ?: break
            val wrote = session.channel.write(ByteBuffer.wrap(data))
            if (wrote < data.size) {
                // Partial write – re-queue remainder
                session.pendingToRemote.addFirst(data.copyOfRange(wrote, data.size))
                return
            }
        }
        selKey.interestOps(selKey.interestOps() and SelectionKey.OP_WRITE.inv())
    }

    private fun readFromRemote(session: TcpSession, buf: ByteBuffer) {
        buf.clear()
        val read = session.channel.read(buf)
        if (read <= 0) {
            if (read == -1) {
                // Remote closed → FIN to app
                sendPacket(
                    session.dstIp, session.srcIp,
                    session.dstPort, session.srcPort,
                    session.localSeq, session.remoteSeq,
                    TCP_FIN or TCP_ACK, WINDOW_SIZE,
                )
                session.localSeq++
                session.cleanup()
                sessions.remove(session.key)
                session.channel.keyFor(selector)?.cancel()
            }
            return
        }
        buf.flip()
        val data = ByteArray(read)
        buf.get(data)

        // Split into MSS-sized segments and send through TUN
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + TCP_MSS, data.size)
            val segment = data.copyOfRange(offset, end)
            sendPacket(
                session.dstIp, session.srcIp,
                session.dstPort, session.srcPort,
                session.localSeq, session.remoteSeq,
                TCP_PSH or TCP_ACK, WINDOW_SIZE,
                segment,
            )
            session.localSeq += segment.size
            offset = end
        }
    }

    // ── Cleanup / helpers ────────────────────────────────────────────────────

    fun shutdown() {
        for ((_, s) in sessions) s.cleanup()
        sessions.clear()
        runCatching { selector.close() }
    }

    private fun reapStale() {
        val now = System.currentTimeMillis()
        val stale = sessions.entries.filter { now - it.value.lastActivity > SESSION_TIMEOUT_MS }
        for ((k, s) in stale) {
            sendRstToApp(s)
            s.cleanup()
            sessions.remove(k)
        }
    }

    private fun sendRst(session: TcpSession, ip: IpHeader, tcp: TcpHeader) {
        sendPacket(
            ip.dstIp, ip.srcIp,
            tcp.dstPort, tcp.srcPort,
            tcp.ackNumber, tcp.seqNumber + 1,
            TCP_RST or TCP_ACK, 0,
        )
    }

    private fun sendRstToApp(session: TcpSession) {
        sendPacket(
            session.dstIp, session.srcIp,
            session.dstPort, session.srcPort,
            session.localSeq, session.remoteSeq,
            TCP_RST or TCP_ACK, 0,
        )
    }

    /** Inspect the first data payload for HTTP method + Host/path → video URL detection. */
    private fun inspectPayload(session: TcpSession, payload: ByteArray) {
        try {
            val text = String(payload, 0, minOf(payload.size, 4096), Charsets.ISO_8859_1)
            // Check for plain-text HTTP (GET /path HTTP/1.1 + Host header)
            if (text.startsWith("GET ") || text.startsWith("POST ") ||
                text.startsWith("HEAD ") || text.startsWith("PUT ")) {
                val firstLine = text.substringBefore('\n').trim()
                val pathPart = firstLine.split(' ').getOrNull(1) ?: return
                val hostLine = Regex("(?i)Host:\\s*(.+)").find(text)?.groupValues?.get(1)?.trim()
                if (hostLine != null) {
                    val fullUrl = "http://$hostLine$pathPart"
                    session.detectedUrl = fullUrl
                    onHttpRequest?.invoke(session.toInfo())
                }
                return
            }

            // TLS ClientHello → extract SNI
            if (payload.size > 5 && payload[0] == 0x16.toByte()) {
                extractSni(payload)?.let { sni ->
                    session.detectedSni = sni
                    // We can't see the path for HTTPS without MITM,
                    // but we emit the SNI for domain-level detection
                    onHttpRequest?.invoke(session.toInfo())
                }
            }
        } catch (_: Exception) {}
    }

    /** Extract Server Name Indication (SNI) from a TLS ClientHello. */
    private fun extractSni(data: ByteArray): String? {
        try {
            if (data.size < 43) return null
            if (data[0] != 0x16.toByte()) return null // ContentType: Handshake
            if (data[5] != 0x01.toByte()) return null // HandshakeType: ClientHello

            var pos = 43 // skip fixed fields
            // Session ID
            if (pos >= data.size) return null
            val sidLen = data[pos].toInt() and 0xFF
            pos += 1 + sidLen

            // Cipher suites
            if (pos + 2 > data.size) return null
            val csLen = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            pos += 2 + csLen

            // Compression methods
            if (pos >= data.size) return null
            val cmLen = data[pos].toInt() and 0xFF
            pos += 1 + cmLen

            // Extensions
            if (pos + 2 > data.size) return null
            val extLen = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            pos += 2
            val extEnd = pos + extLen

            while (pos + 4 < extEnd && pos + 4 < data.size) {
                val extType = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
                val eLen = ((data[pos + 2].toInt() and 0xFF) shl 8) or (data[pos + 3].toInt() and 0xFF)
                pos += 4
                if (extType == 0x0000) { // server_name
                    // SNI list length (2 bytes) + type (1 byte) + name length (2 bytes)
                    if (pos + 5 > data.size) return null
                    val nameLen = ((data[pos + 3].toInt() and 0xFF) shl 8) or (data[pos + 4].toInt() and 0xFF)
                    if (pos + 5 + nameLen > data.size) return null
                    return String(data, pos + 5, nameLen, Charsets.US_ASCII)
                }
                pos += eLen
            }
        } catch (_: Exception) {}
        return null
    }

    // ── IP/TCP Packet parsing and building ───────────────────────────────────

    data class IpHeader(
        val ihl: Int, val totalLength: Int, val protocol: Int,
        val srcIp: ByteArray, val dstIp: ByteArray,
    )

    data class TcpHeader(
        val srcPort: Int, val dstPort: Int,
        val seqNumber: Long, val ackNumber: Long,
        val dataOffset: Int, val flags: Int, val windowSize: Int,
        val payloadOffset: Int, val payloadLength: Int,
    ) {
        val isSyn get() = flags and TCP_SYN != 0
        val isAck get() = flags and TCP_ACK != 0
        val isFin get() = flags and TCP_FIN != 0
        val isRst get() = flags and TCP_RST != 0
    }

    private fun parseIpHeader(p: ByteArray): IpHeader? {
        if (p.size < IP4_HEADER_LEN) return null
        if ((p[0].toInt() and 0xFF) shr 4 != 4) return null
        val ihl = (p[0].toInt() and 0x0F) * 4
        val total = ((p[2].toInt() and 0xFF) shl 8) or (p[3].toInt() and 0xFF)
        val proto = p[9].toInt() and 0xFF
        return IpHeader(ihl, total, proto, p.copyOfRange(12, 16), p.copyOfRange(16, 20))
    }

    private fun parseTcpHeader(p: ByteArray, ipLen: Int): TcpHeader? {
        if (p.size < ipLen + TCP_HEADER_LEN) return null
        val buf = ByteBuffer.wrap(p, ipLen, p.size - ipLen)
        val sp = buf.short.toInt() and 0xFFFF
        val dp = buf.short.toInt() and 0xFFFF
        val seq = buf.int.toLong() and 0xFFFFFFFFL
        val ack = buf.int.toLong() and 0xFFFFFFFFL
        val dof = buf.short.toInt() and 0xFFFF
        val off = ((dof shr 12) and 0xF) * 4
        val flags = dof and 0x3F
        val win = buf.short.toInt() and 0xFFFF
        val po = ipLen + off
        val pl = (p.size - po).coerceAtLeast(0)
        return TcpHeader(sp, dp, seq, ack, off, flags, win, po, pl)
    }

    /** Builds an IPv4+TCP packet and writes it to the TUN output. */
    private fun sendPacket(
        srcIp: ByteArray, dstIp: ByteArray,
        srcPort: Int, dstPort: Int,
        seq: Long, ack: Long,
        flags: Int, windowSize: Int,
        payload: ByteArray = ByteArray(0),
    ) {
        val tcpLen = TCP_HEADER_LEN + payload.size
        val totalLen = IP4_HEADER_LEN + tcpLen
        val buf = ByteBuffer.allocate(totalLen)

        // ── IP header ──
        buf.put(0x45.toByte())          // v4, IHL 5
        buf.put(0)                      // TOS
        buf.putShort(totalLen.toShort())
        buf.putShort(0)                 // id
        buf.putShort(0x4000.toShort())  // DF
        buf.put(64)                     // TTL
        buf.put(6)                      // TCP
        buf.putShort(0)                 // checksum placeholder
        buf.put(srcIp)
        buf.put(dstIp)

        val arr = buf.array()
        // IP checksum
        var ipSum = 0L
        for (i in 0 until IP4_HEADER_LEN step 2)
            ipSum += ((arr[i].toInt() and 0xFF) shl 8) or (arr[i + 1].toInt() and 0xFF)
        while (ipSum shr 16 != 0L) ipSum = (ipSum and 0xFFFF) + (ipSum shr 16)
        buf.putShort(10, (ipSum.inv() and 0xFFFF).toShort())

        // ── TCP header ──
        buf.position(IP4_HEADER_LEN)
        buf.putShort(srcPort.toShort())
        buf.putShort(dstPort.toShort())
        buf.putInt(seq.toInt())
        buf.putInt(ack.toInt())
        buf.putShort((((TCP_HEADER_LEN / 4) shl 12) or flags).toShort())
        buf.putShort(windowSize.toShort())
        buf.putShort(0) // checksum placeholder
        buf.putShort(0) // urgent
        if (payload.isNotEmpty()) buf.put(payload)

        // TCP checksum with pseudo-header
        var tcpSum = 0L
        for (i in 0 until 4 step 2) {
            tcpSum += ((srcIp[i].toInt() and 0xFF) shl 8) or (srcIp[i + 1].toInt() and 0xFF)
            tcpSum += ((dstIp[i].toInt() and 0xFF) shl 8) or (dstIp[i + 1].toInt() and 0xFF)
        }
        tcpSum += 6     // protocol
        tcpSum += tcpLen
        val ts = IP4_HEADER_LEN
        var i = ts
        while (i < ts + tcpLen - 1) {
            tcpSum += ((arr[i].toInt() and 0xFF) shl 8) or (arr[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (tcpLen % 2 != 0) tcpSum += (arr[ts + tcpLen - 1].toInt() and 0xFF) shl 8
        while (tcpSum shr 16 != 0L) tcpSum = (tcpSum and 0xFFFF) + (tcpSum shr 16)
        val cs = (tcpSum.inv() and 0xFFFF).toShort()
        arr[ts + 16] = (cs.toInt() shr 8).toByte()
        arr[ts + 17] = (cs.toInt() and 0xFF).toByte()

        try {
            synchronized(tunOutput) { tunOutput.write(arr) }
        } catch (e: Exception) {
            Log.w(TAG, "TUN write failed: ${e.message}")
        }
    }

    private fun sessionKey(srcIp: ByteArray, srcPort: Int, dstIp: ByteArray, dstPort: Int): String =
        "${ipStr(srcIp)}:$srcPort-${ipStr(dstIp)}:$dstPort"

    private fun ipStr(ip: ByteArray): String =
        "${ip[0].toInt() and 0xFF}.${ip[1].toInt() and 0xFF}.${ip[2].toInt() and 0xFF}.${ip[3].toInt() and 0xFF}"
}

// ── TCP session state ────────────────────────────────────────────────────────

enum class TcpState { SYN_RECEIVED, ESTABLISHED, FIN_WAIT, CLOSE_WAIT, CLOSED }

/** Info passed to the HTTP detection callback. */
data class TcpSessionInfo(
    val srcIp: String, val srcPort: Int,
    val dstIp: String, val dstPort: Int,
    val dstHost: String,
    val detectedUrl: String?,
    val detectedSni: String?,
)

class TcpSession(
    val key: String,
    val srcIp: ByteArray,
    val srcPort: Int,
    val dstIp: ByteArray,
    val dstPort: Int,
    val dstHost: String,
    val channel: SocketChannel,
    var localSeq: Long,
    var remoteSeq: Long,
) {
    var state: TcpState = TcpState.SYN_RECEIVED
    var lastActivity: Long = System.currentTimeMillis()
    var firstPayloadSeen = false
    var detectedUrl: String? = null
    var detectedSni: String? = null
    val pendingToRemote = java.util.concurrent.LinkedBlockingDeque<ByteArray>()

    fun toInfo() = TcpSessionInfo(
        srcIp = ipStr(srcIp), srcPort = srcPort,
        dstIp = ipStr(dstIp), dstPort = dstPort,
        dstHost = dstHost,
        detectedUrl = detectedUrl,
        detectedSni = detectedSni,
    )

    fun cleanup() {
        state = TcpState.CLOSED
        pendingToRemote.clear()
        runCatching { channel.close() }
    }

    private fun ipStr(ip: ByteArray): String =
        "${ip[0].toInt() and 0xFF}.${ip[1].toInt() and 0xFF}.${ip[2].toInt() and 0xFF}.${ip[3].toInt() and 0xFF}"
}
