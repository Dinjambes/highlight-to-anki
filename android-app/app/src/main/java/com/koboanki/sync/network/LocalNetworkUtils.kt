package com.koboanki.sync.network

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Helpers for picking the right local IPv4 address across Wi-Fi and Android
 * mobile hotspots without accidentally advertising cellular (rmnet) interfaces.
 */
object LocalNetworkUtils {

    private val preferredInterfacePrefixes = listOf("wlan", "ap", "swlan", "eth", "en")

    /**
     * Resolves the local IPv4 address on the same subnet as [requester].
     * Falls back to preferred Wi-Fi/hotspot interfaces if no exact subnet matches.
     */
    fun resolveReplyHost(requester: InetAddress?): String {
        if (requester != null && requester.isLoopbackAddress) {
            return "127.0.0.1"
        }

        val requesterBytes = (requester as? Inet4Address)?.address
        val interfaces = activeInterfaces()

        if (requesterBytes != null) {
            for (iface in interfaces) {
                for (ifAddr in iface.interfaceAddresses) {
                    val localIp = ifAddr.address as? Inet4Address ?: continue
                    val prefixLen = ifAddr.networkPrefixLength.toInt()
                    if (isSameSubnet(localIp.address, requesterBytes, prefixLen)) {
                        return localIp.hostAddress ?: continue
                    }
                }
            }
        }

        return localLanAddresses().firstOrNull() ?: "127.0.0.1"
    }

    /**
     * Lists active non-loopback IPv4 addresses, prioritizing Wi-Fi and hotspot
     * interfaces first for display in the UI.
     */
    fun localLanAddresses(): List<String> {
        val preferred = mutableListOf<String>()
        val other = mutableListOf<String>()

        for (iface in activeInterfaces()) {
            val name = iface.name.lowercase()
            val isPreferred = preferredInterfacePrefixes.any { name.startsWith(it) }
            for (ifAddr in iface.interfaceAddresses) {
                val ip = ifAddr.address as? Inet4Address ?: continue
                val host = ip.hostAddress ?: continue
                if (isPreferred) {
                    preferred.add(host)
                } else if (!name.startsWith("rmnet") && !name.startsWith("ccmni")) {
                    other.add(host)
                }
            }
        }
        return (preferred + other).distinct()
    }

    private fun activeInterfaces(): List<NetworkInterface> {
        return runCatching {
            NetworkInterface.getNetworkInterfaces()
                ?.toList()
                .orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
        }.getOrDefault(emptyList())
    }

    private fun isSameSubnet(a: ByteArray, b: ByteArray, prefixLength: Int): Boolean {
        if (a.size != 4 || b.size != 4 || prefixLength !in 1..32) return false
        val mask = if (prefixLength == 32) {
            -1
        } else {
            (-1 shl (32 - prefixLength))
        }
        val intA = bytesToInt(a)
        val intB = bytesToInt(b)
        return (intA and mask) == (intB and mask)
    }

    private fun bytesToInt(bytes: ByteArray): Int {
        return ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
    }
}
