package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Tartarus Portal CHAIN (1.0.16 test): Sweden Xray » SoftEther/FreeGate
 * and Aether » SoftEther, exit Japan.
 *
 * ## Why a local forwarder
 *
 * The SoftEther module has NO proxy support: its [vn.unlimit.softether.model.ConnectionConfig]
 * has no proxy fields and the native client dials `serverHost:443`
 * directly (verified against the vendored submodule source). So the
 * chain is built around it instead of inside it:
 *
 * 1. The transport engine (selected Servers profile, or the Aether
 *    gool profile) runs in PROXY-ONLY mode: Xray core, no TUN, local
 *    SOCKS5 on 127.0.0.1:[SettingsManager.getSocksPort].
 * 2. This forwarder listens on an ephemeral 127.0.0.1 port. Every
 *    connection it accepts is relayed through that SOCKS5 to the real
 *    FreeGate host:443.
 * 3. SoftEther is told `serverHost=127.0.0.1, serverPort=<forwarder>`.
 *    Its TLS handshake therefore travels phone » Xray/Aether »
 *    FreeGate, and SoftEther alone owns the TUN. The native client
 *    does not verify the TLS hostname (VPN Gate certs are self-signed),
 *    so dialing loopback does not break the handshake.
 * 4. The app itself is in SoftEther's `excludedApps`, so the transport
 *    engine's own sockets bypass the SoftEther TUN — no routing loop,
 *    and the two engines never fight over the TUN (only SoftEther has
 *    one; the transport is proxy-only).
 *
 * ## No-leak rule
 *
 * If the transport dies, the forwarder's SOCKS connects fail and
 * SoftEther cannot (re)connect; user traffic stays inside the
 * SoftEther TUN or nowhere — it never falls back to a direct
 * connection. Stopping is reverse order: SoftEther first, then the
 * forwarder, then the transport (MainActivity owns that sequence).
 */
object TartarusChain {

    /** Chain transport choices shown in the FreeGate tab. */
    enum class Mode { OFF, VIA_SERVER, VIA_AETHER }

    private const val PREF_CHAIN_MODE = "tartarus_chain_mode"

    /** The persisted chain mode; unknown/absent = OFF. */
    fun mode(): Mode = modeOf(MmkvManager.decodeSettingsString(PREF_CHAIN_MODE))

    fun setMode(mode: Mode) {
        MmkvManager.encodeSettings(PREF_CHAIN_MODE, mode.name)
    }

    /** Normalizes a persisted/UI mode value. Pure, unit-tested. */
    internal fun modeOf(value: String?): Mode =
        Mode.entries.firstOrNull { it.name == value?.trim()?.uppercase() } ?: Mode.OFF

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptThread: Thread? = null

    private val openSockets = CopyOnWriteArrayList<Socket>()

    /** True while the forwarder is listening. */
    val isForwarderRunning: Boolean get() = serverSocket?.isClosed == false

    /**
     * Starts the forwarder: 127.0.0.1:<ephemeral> » SOCKS5
     * 127.0.0.1:[socksPort] » [targetHost]:[targetPort].
     * Returns the listening port, or -1 on failure. Idempotent: a
     * running forwarder is stopped first so a stale target never leaks
     * into a new chain.
     */
    fun startForwarder(targetHost: String, targetPort: Int, socksPort: Int): Int {
        stopForwarder()
        return try {
            val ss = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
            serverSocket = ss
            LogUtil.i(
                AppConfig.TAG,
                "TartarusChain: forwarder 127.0.0.1:${ss.localPort} -> socks 127.0.0.1:$socksPort -> $targetHost:$targetPort"
            )
            acceptThread = thread(name = "tartarus-chain-accept", isDaemon = true) {
                while (!ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    openSockets.add(client)
                    thread(name = "tartarus-chain-conn", isDaemon = true) {
                        relay(client, targetHost, targetPort, socksPort)
                    }
                }
            }
            ss.localPort
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "TartarusChain: forwarder start failed", e)
            -1
        }
    }

    /** Stops the forwarder and every relayed connection. */
    fun stopForwarder() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        acceptThread = null
        openSockets.forEach {
            try {
                it.close()
            } catch (_: Exception) {
            }
        }
        openSockets.clear()
    }

    private fun relay(client: Socket, targetHost: String, targetPort: Int, socksPort: Int) {
        var upstream: Socket? = null
        try {
            upstream = socks5Connect(socksPort, targetHost, targetPort)
            openSockets.add(upstream)
            LogUtil.i(AppConfig.TAG, "TartarusChain: relay established to $targetHost:$targetPort via socks $socksPort")
            val up = upstream
            val t = thread(name = "tartarus-chain-pump", isDaemon = true) {
                pump(up.getInputStream(), client.getOutputStream())
                closeQuietly(client)
            }
            pump(client.getInputStream(), up.getOutputStream())
            closeQuietly(up)
            t.join(2_000)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "TartarusChain: relay to $targetHost:$targetPort failed (transport down?)", e)
        } finally {
            closeQuietly(client)
            upstream?.let { closeQuietly(it) }
            openSockets.remove(client)
            upstream?.let { openSockets.remove(it) }
        }
    }

    private fun pump(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Exception) {
            // Peer closed; the other pump ends via socket close.
        }
    }

    private fun closeQuietly(socket: Socket) {
        try {
            socket.close()
        } catch (_: Exception) {
        }
    }

    /**
     * Opens a SOCKS5 CONNECT through 127.0.0.1:[socksPort] to
     * [targetHost]:[targetPort] (domain form, so DNS resolves at the
     * transport exit, not on the phone). No auth: the local Xray SOCKS
     * inbound is loopback-only.
     */
    internal fun socks5Connect(socksPort: Int, targetHost: String, targetPort: Int): Socket {
        val socket = Socket()
        socket.tcpNoDelay = true
        socket.connect(java.net.InetSocketAddress("127.0.0.1", socksPort), 10_000)
        socket.soTimeout = 15_000
        val out = socket.getOutputStream()
        val input = socket.getInputStream()
        out.write(byteArrayOf(0x05, 0x01, 0x00)) // VER, NMETHODS=1, NO-AUTH
        out.flush()
        val greeting = readFully(input, 2)
        require(greeting[0].toInt() == 0x05 && greeting[1].toInt() == 0x00) {
            "socks5 greeting refused"
        }
        out.write(socks5ConnectRequest(targetHost, targetPort))
        out.flush()
        val head = readFully(input, 4)
        require(head[0].toInt() == 0x05 && head[1].toInt() == 0x00) {
            "socks5 connect refused rep=${head[1].toInt()}"
        }
        // Consume BND.ADDR + BND.PORT per ATYP.
        val addrLen = when (head[3].toInt()) {
            0x01 -> 4
            0x04 -> 16
            0x03 -> readFully(input, 1)[0].toInt() and 0xFF
            else -> throw IllegalStateException("socks5 bad atyp=${head[3].toInt()}")
        }
        readFully(input, addrLen + 2)
        socket.soTimeout = 0
        return socket
    }

    /** SOCKS5 CONNECT request bytes (domain form). Pure, unit-tested. */
    internal fun socks5ConnectRequest(host: String, port: Int): ByteArray {
        val hostBytes = host.toByteArray(Charsets.US_ASCII)
        require(hostBytes.size in 1..255) { "host too long" }
        require(port in 1..65535) { "bad port" }
        return byteArrayOf(0x05, 0x01, 0x00, 0x03, hostBytes.size.toByte()) +
            hostBytes +
            byteArrayOf((port shr 8).toByte(), (port and 0xFF).toByte())
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buf, read, count - read)
            require(n >= 0) { "socks5 eof" }
            read += n
        }
        return buf
    }

    /**
     * Waits until 127.0.0.1:[port] accepts a TCP connection (the
     * transport SOCKS is up) or [timeoutMs] passes. Blocking; call off
     * the main thread.
     */
    fun waitForSocks(port: Int, timeoutMs: Long = 30_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            try {
                Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 1_000) }
                LogUtil.i(AppConfig.TAG, "TartarusChain: transport socks 127.0.0.1:$port is up")
                return true
            } catch (_: Exception) {
                Thread.sleep(500)
            }
        }
        LogUtil.e(AppConfig.TAG, "TartarusChain: transport socks 127.0.0.1:$port never came up")
        return false
    }
}
