package com.koboanki.sync.network

import android.util.Log
import com.koboanki.sync.data.ProtocolConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException

/**
 * Listens for UDP broadcast packets containing [ProtocolConstants.DISCOVERY_MESSAGE]
 * and replies directly to the Kobo with this phone's local HTTP base URL.
 */
class UdpDiscoveryResponder(
    private val discoveryPort: Int,
    private val httpPort: Int,
    private val onDiscover: (remoteIp: String, replyUrl: String) -> Unit = { _, _ -> },
) {
    private var socket: DatagramSocket? = null
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (socket != null) return

        val boundSocket = DatagramSocket(null).apply {
            reuseAddress = true
            broadcast = true
            bind(InetSocketAddress(discoveryPort))
        }
        socket = boundSocket

        job = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(1024)
            while (isActive && !boundSocket.isClosed) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    boundSocket.receive(packet)

                    val message = String(packet.data, packet.offset, packet.length, Charsets.UTF_8).trim()
                    if (message != ProtocolConstants.DISCOVERY_MESSAGE) {
                        continue
                    }

                    val replyHost = LocalNetworkUtils.resolveReplyHost(packet.address)
                    val replyUrl = "http://$replyHost:$httpPort"
                    val replyBytes = replyUrl.toByteArray(Charsets.UTF_8)
                    val replyPacket = DatagramPacket(
                        replyBytes,
                        replyBytes.size,
                        packet.address,
                        packet.port,
                    )
                    boundSocket.send(replyPacket)

                    val remoteIp = packet.address.hostAddress ?: "unknown"
                    Log.i(TAG, "Discovery from $remoteIp -> replied $replyUrl")
                    onDiscover(remoteIp, replyUrl)
                } catch (_: SocketException) {
                    // Normal when stop() closes the socket.
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "Error handling UDP discovery packet", e)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { socket?.close() }
        socket = null
    }

    companion object {
        private const val TAG = "UdpDiscoveryResponder"
    }
}
