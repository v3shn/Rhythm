package com.v3shn.rhythm

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.ByteBuffer

/** Places on the local network where the yt-dlp helper could be running. */
object Nearby {
    private const val PORT = 8787

    /** For Windows Subsystem for Android and emulators, the gateway is the computer itself. */
    @Suppress("DEPRECATION")
    fun gateways(context: Context): Collection<String> {
        val found = LinkedHashSet<InetAddress>()
        if (Build.VERSION.SDK_INT >= 21) {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            manager.allNetworks.mapNotNull { manager.getLinkProperties(it) }.forEach { link ->
                link.routes.filter { it.isDefaultRoute }.forEach { route -> route.gateway?.let { found.add(it) } }
            }
        }
        interfaces().forEach { item -> first(item.address, item.networkPrefixLength.toInt())?.let { found.add(it) } }
        return found.filter { it is Inet4Address && it.isSiteLocalAddress }.map { base(it, PORT) }
    }

    /** Ask every device on the network. A helper replies with its port. */
    fun shout(targets: Collection<InetAddress> = interfaces().mapNotNull { it.broadcast }, port: Int = PORT): Collection<String> {
        if (targets.isEmpty()) return emptyList()
        // DatagramSocket is not Closeable before Android 4.4, so avoid use { }.
        val socket = DatagramSocket()
        try {
            socket.broadcast = true
            val question = "rhythm-helper?".toByteArray()
            targets.forEach { runCatching { socket.send(DatagramPacket(question, question.size, it, port)) } }
            val deadline = System.nanoTime() + 700_000_000L
            while (true) {
                val left = ((deadline - System.nanoTime()) / 1_000_000L).toInt()
                if (left <= 0) return emptyList()
                socket.soTimeout = left
                val packet = DatagramPacket(ByteArray(64), 64)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { return emptyList() }
                val answer = Regex("rhythm-helper (\\d{1,5})").matchEntire(String(packet.data, 0, packet.length)) ?: continue
                val from = packet.address
                if (from.isSiteLocalAddress || from.isLoopbackAddress) return listOf(base(from, answer.groupValues[1].toInt()))
            }
        } finally { socket.close() }
    }

    /** First host of the subnet, or null when that is this device or the subnet has no such host. */
    fun first(address: InetAddress, prefix: Int): InetAddress? {
        if (address !is Inet4Address || prefix !in 8..30) return null
        val own = ByteBuffer.wrap(address.address).int
        val host = (own and (-1 shl (32 - prefix))) + 1
        return if (host == own) null else InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(host).array())
    }

    private fun base(address: InetAddress, port: Int) = "http://${address.hostAddress}:$port"

    private fun interfaces(): List<InterfaceAddress> = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
        .flatMap { it.interfaceAddresses.filterNotNull() }
        .filter { it.address is Inet4Address && it.address.isSiteLocalAddress }
}
