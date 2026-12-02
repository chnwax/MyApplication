package com.example.animelist

import android.content.Context
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pushes the lists to the "AnimeApp listy" program on a computer in the same Wi-Fi, so the PC
 * always has a fresh copy without the user touching the phone (no USB/wireless debugging).
 *
 * Protocol (tools/anime_lists_pc.pyw is the other end):
 *  1. UDP broadcast `ANIMEAPP_DISCOVER 1` to [DISCOVERY_PORT]; the PC answers
 *     `ANIMEAPP_PC 1 <tcpPort> <hostname>`.
 *  2. TCP connect to that port, send `ANIMEAPP1\n` + the backup JSON, close the write side; the PC
 *     answers `OK`.
 *
 * Raw sockets on purpose: the app's network security config forbids cleartext HTTP, and this
 * never leaves the local network. Off by default — the user switches it on once in
 * Ustawienia → Dane; after that it runs on every list change and on app start.
 */
object PcSync {
    const val DISCOVERY_PORT = 8767
    private const val DISCOVER_MSG = "ANIMEAPP_DISCOVER 1"
    private const val REPLY_PREFIX = "ANIMEAPP_PC 1 "
    private const val HEADER = "ANIMEAPP1\n"

    private const val KEY_ENABLED = "pc_sync_enabled"
    private const val KEY_STATUS  = "pc_sync_status"

    /** Last PC that answered; reused until a send to it fails. */
    @Volatile private var cached: Pair<InetSocketAddress, String>? = null

    sealed class Result {
        data class Sent(val host: String, val address: String) : Result()
        object NotFound : Result()
        object Disabled : Result()
        data class Failed(val reason: String) : Result()
    }

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(AnimeAdapter.PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (!enabled) cached = null
    }

    /** Human-readable outcome of the last attempt, for the settings card. */
    fun lastStatus(ctx: Context): String? = prefs(ctx).getString(KEY_STATUS, null)

    /** Blocking — call on IO. Never throws. */
    @Synchronized
    fun push(ctx: Context, json: String): Result {
        if (!isEnabled(ctx)) return Result.Disabled
        val result = try {
            val known = cached
            if (known != null && send(known.first, json)) {
                Result.Sent(known.second, known.first.address.hostAddress ?: "")
            } else {
                cached = null
                val found = discover()
                when {
                    found == null -> Result.NotFound
                    send(found.first, json) -> {
                        cached = found
                        Result.Sent(found.second, found.first.address.hostAddress ?: "")
                    }
                    else -> Result.Failed("komputer nie odebrał danych")
                }
            }
        } catch (e: Exception) {
            Result.Failed(e.message ?: e.javaClass.simpleName)
        }
        recordStatus(ctx, result)
        return result
    }

    private fun recordStatus(ctx: Context, r: Result) {
        val time = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())
        val text = when (r) {
            is Result.Sent     -> "Wysłano $time do ${r.host} (${r.address})"
            Result.NotFound    -> "$time: nie znaleziono komputera — uruchom „AnimeApp listy” na PC " +
                "i połącz telefon z tą samą siecią Wi-Fi"
            is Result.Failed   -> "$time: błąd wysyłki (${r.reason})"
            Result.Disabled    -> return
        }
        prefs(ctx).edit().putString(KEY_STATUS, text).apply()
    }

    private fun discover(): Pair<InetSocketAddress, String>? {
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 1500
            val msg = DISCOVER_MSG.toByteArray()
            // Subnet broadcasts first (e.g. 192.168.0.255): 255.255.255.255 alone can be routed
            // out of mobile data when that is the default network.
            for (target in broadcastAddresses() + InetAddress.getByName("255.255.255.255")) {
                try {
                    socket.send(DatagramPacket(msg, msg.size, target, DISCOVERY_PORT))
                } catch (_: IOException) { }
            }
            val buf = ByteArray(512)
            val deadline = System.currentTimeMillis() + 1500
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    return null
                }
                val reply = parseReply(String(packet.data, 0, packet.length, Charsets.UTF_8))
                    ?: continue
                return InetSocketAddress(packet.address, reply.first) to reply.second
            }
            return null
        }
    }

    /** `ANIMEAPP_PC 1 <port> <hostname>` → (port, hostname), or null for anything else. */
    internal fun parseReply(text: String): Pair<Int, String>? {
        if (!text.startsWith(REPLY_PREFIX)) return null
        val parts = text.removePrefix(REPLY_PREFIX).trim().split(' ', limit = 2)
        val port = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        val host = parts.getOrNull(1)?.trim()?.take(64)?.ifEmpty { null } ?: "komputer"
        return port to host
    }

    private fun broadcastAddresses(): List<InetAddress> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }
            .filter { it.address is Inet4Address }
            .mapNotNull { it.broadcast }
    } catch (_: Exception) {
        emptyList()
    }

    private fun send(address: InetSocketAddress, json: String): Boolean = try {
        Socket().use { s ->
            s.connect(address, 2500)
            s.soTimeout = 8000
            val out = s.getOutputStream().buffered()
            out.write(HEADER.toByteArray())
            out.write(json.toByteArray(Charsets.UTF_8))
            out.flush()
            s.shutdownOutput()
            val ack = s.getInputStream().bufferedReader().readLine()
            ack?.trim() == "OK"
        }
    } catch (_: IOException) {
        false
    }
}
