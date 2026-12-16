package com.example.remote

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import com.example.data.ProductionEntitiesDao
import com.example.data.RemoteDeviceEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.math.abs

data class RemoteSessionUiState(
    val isHostRunning: Boolean = false,
    val localIp: String = "0.0.0.0",
    val port: Int = 8765,
    val pairingPin: String = RemoteCameraEngine.generateSixDigitPin(),
    val connectedPeers: Int = 0,
    val lastCommandReceived: String? = null,
    val clockOffsetMs: Long = 0L,
    val syncAccuracyMs: Long = 0L,
    val peerHostAddress: String = "",
    val peerPairingPin: String = "",
    val peerConnected: Boolean = false,
    val statusMessage: String = "Remote Multi-Cam Offline"
) {
    val qrPairingPayload: String
        get() = "cinepro://pair?ip=$localIp&port=$port&pin=$pairingPin"
}

class RemoteCameraEngine(
    private val context: Context,
    private val productionDao: ProductionEntitiesDao
) {
    private val _state = MutableStateFlow(
        RemoteSessionUiState(localIp = getLocalIpAddress(context))
    )
    val state: StateFlow<RemoteSessionUiState> = _state.asStateFlow()

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private var statusSupplier: () -> String = { "{}" }
    private var commandHandler: (String) -> Unit = {}

    fun startHostServer(
        scope: CoroutineScope,
        port: Int = 8765,
        statusJsonProvider: () -> String,
        onRemoteCommand: (String) -> Unit
    ) {
        stopHostServer()
        statusSupplier = statusJsonProvider
        commandHandler = onRemoteCommand
        val ip = getLocalIpAddress(context)
        val pin = generateSixDigitPin()

        serverJob = scope.launch(Dispatchers.IO) {
            try {
                val ss = ServerSocket(port)
                serverSocket = ss
                _state.value = _state.value.copy(
                    isHostRunning = true,
                    localIp = ip,
                    port = port,
                    pairingPin = pin,
                    statusMessage = "Host listening on $ip:$port (PIN $pin)"
                )
                while (isActive && !ss.isClosed) {
                    val client = ss.accept()
                    launch { handleIncomingClient(client, pin) }
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isHostRunning = false,
                    statusMessage = "Host error: ${e.message ?: "Port unavailable"}"
                )
            }
        }
    }

    private fun handleIncomingClient(client: Socket, expectedPin: String) {
        try {
            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
            val writer = PrintWriter(client.getOutputStream(), true)
            val firstLine = reader.readLine() ?: return
            val remoteIp = client.inetAddress?.hostAddress ?: "unknown"

            // Support simple line protocol: PING:<t1> | PAIR:<pin>:<deviceName> | CMD:<pin>:<command> | GET /status HTTP/...
            when {
                firstLine.startsWith("GET ") -> {
                    val body = statusSupplier()
                    writer.print("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body")
                    writer.flush()
                }
                firstLine.startsWith("PING:") -> {
                    val t2 = System.currentTimeMillis()
                    val t1 = firstLine.substringAfter("PING:").toLongOrNull() ?: t2
                    val t3 = System.currentTimeMillis()
                    writer.println("PONG:$t1:$t2:$t3")
                }
                firstLine.startsWith("PAIR:") -> {
                    val parts = firstLine.split(":")
                    val pin = parts.getOrNull(1) ?: ""
                    val name = parts.getOrNull(2) ?: "CinePro Peer"
                    if (pin == expectedPin) {
                        _state.value = _state.value.copy(
                            connectedPeers = _state.value.connectedPeers + 1,
                            statusMessage = "Paired peer $name ($remoteIp)"
                        )
                        writer.println("PAIRED_OK:${Build.MODEL}")
                    } else {
                        writer.println("ERR_BAD_PIN")
                    }
                }
                firstLine.startsWith("CMD:") -> {
                    val parts = firstLine.split(":", limit = 3)
                    val pin = parts.getOrNull(1) ?: ""
                    val cmd = parts.getOrNull(2) ?: ""
                    if (pin == expectedPin && cmd.isNotBlank()) {
                        _state.value = _state.value.copy(lastCommandReceived = cmd)
                        commandHandler(cmd)
                        writer.println("CMD_ACK:$cmd")
                    } else {
                        writer.println("ERR_UNAUTHORIZED")
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { client.close() }
        }
    }

    fun stopHostServer() {
        serverJob?.cancel()
        serverJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        _state.value = _state.value.copy(
            isHostRunning = false,
            statusMessage = "Remote Multi-Cam Offline"
        )
    }

    fun connectAndSyncPeer(
        scope: CoroutineScope,
        hostIp: String,
        port: Int = 8765,
        pin: String
    ) {
        scope.launch(Dispatchers.IO) {
            try {
                // 1. Pair handshake
                val pairResp = sendSingleLine(hostIp, port, "PAIR:$pin:${Build.MODEL}")
                if (pairResp == null || !pairResp.startsWith("PAIRED_OK:")) {
                    _state.value = _state.value.copy(
                        peerConnected = false,
                        statusMessage = "Pairing failed (${pairResp ?: "No response from $hostIp:$port"})"
                    )
                    return@launch
                }
                val peerName = pairResp.substringAfter("PAIRED_OK:").ifBlank { hostIp }

                // 2. 3-sample NTP clock offset sync
                var bestOffset = 0L
                var bestRtt = Long.MAX_VALUE
                repeat(3) {
                    val t1 = System.currentTimeMillis()
                    val pong = sendSingleLine(hostIp, port, "PING:$t1")
                    val t4 = System.currentTimeMillis()
                    if (pong != null && pong.startsWith("PONG:")) {
                        val nums = pong.removePrefix("PONG:").split(":")
                        val pt1 = nums.getOrNull(0)?.toLongOrNull() ?: t1
                        val pt2 = nums.getOrNull(1)?.toLongOrNull() ?: t4
                        val pt3 = nums.getOrNull(2)?.toLongOrNull() ?: t4
                        val (offset, accuracy) = computeClockOffset(pt1, pt2, pt3, t4)
                        if (accuracy < bestRtt) {
                            bestRtt = accuracy
                            bestOffset = offset
                        }
                    }
                    delay(60L)
                }

                val accuracyMs = if (bestRtt == Long.MAX_VALUE) 0L else bestRtt
                productionDao.upsertRemoteDevice(
                    RemoteDeviceEntity(
                        deviceId = "${hostIp}:$port",
                        name = peerName,
                        hostAddress = hostIp,
                        port = port,
                        pairingCode = pin,
                        lastClockOffsetMs = bestOffset,
                        lastSyncAccuracyMs = accuracyMs
                    )
                )
                _state.value = _state.value.copy(
                    peerHostAddress = hostIp,
                    peerPairingPin = pin,
                    peerConnected = true,
                    clockOffsetMs = bestOffset,
                    syncAccuracyMs = accuracyMs,
                    statusMessage = "Synced to $peerName (offset ${bestOffset}ms, ±${accuracyMs}ms)"
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    peerConnected = false,
                    statusMessage = "Connect error: ${e.message}"
                )
            }
        }
    }

    fun sendRemoteCommand(scope: CoroutineScope, command: String, onAck: (String) -> Unit = {}) {
        val st = _state.value
        if (!st.peerConnected || st.peerHostAddress.isBlank()) {
            onAck("No peer camera connected")
            return
        }
        scope.launch(Dispatchers.IO) {
            val resp = sendSingleLine(st.peerHostAddress, st.port, "CMD:${st.peerPairingPin}:$command")
            onAck(resp ?: "Peer unreachable")
        }
    }

    private fun sendSingleLine(host: String, port: Int, line: String): String? {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host.trim(), port), 3000)
                s.soTimeout = 3000
                val pw = PrintWriter(s.getOutputStream(), true)
                val br = BufferedReader(InputStreamReader(s.getInputStream()))
                pw.println(line)
                br.readLine()
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        fun generateSixDigitPin(): String {
            val code = (abs(UUID.randomUUID().mostSignificantBits) % 900000L) + 100000L
            return code.toString()
        }

        /**
         * NTP clock offset calculation:
         * offset = ((t2 - t1) + (t3 - t4)) / 2
         * accuracy (half round-trip) = max(0, ((t4 - t1) - (t3 - t2)) / 2)
         */
        fun computeClockOffset(t1: Long, t2: Long, t3: Long, t4: Long): Pair<Long, Long> {
            val offset = ((t2 - t1) + (t3 - t4)) / 2L
            val rtt = ((t4 - t1) - (t3 - t2)).coerceAtLeast(0L)
            return offset to (rtt / 2L)
        }

        /**
         * Deterministic QR-style 25x25 pairing matrix with standard 7x7 finder patterns
         * and payload bits encoded inside the data region for on-device LAN pairing UI.
         */
        fun generatePairingQrMatrix(payload: String, size: Int = 25): BooleanArray {
            val n = size.coerceAtLeast(21)
            val matrix = BooleanArray(n * n)
            fun drawFinder(ox: Int, oy: Int) {
                for (y in 0 until 7) {
                    for (x in 0 until 7) {
                        val isBorder = x == 0 || x == 6 || y == 0 || y == 6
                        val isCenter = x in 2..4 && y in 2..4
                        matrix[(oy + y) * n + (ox + x)] = isBorder || isCenter
                    }
                }
            }
            drawFinder(0, 0)
            drawFinder(n - 7, 0)
            drawFinder(0, n - 7)

            // Timing lines
            for (i in 8 until n - 8) {
                matrix[6 * n + i] = i % 2 == 0
                matrix[i * n + 6] = i % 2 == 0
            }

            val bytes = payload.toByteArray(Charsets.UTF_8)
            var bitPtr = 0
            for (y in 0 until n) {
                for (x in 0 until n) {
                    val inTopLeft = x < 8 && y < 8
                    val inTopRight = x >= n - 8 && y < 8
                    val inBottomLeft = x < 8 && y >= n - 8
                    val onTiming = x == 6 || y == 6
                    if (inTopLeft || inTopRight || inBottomLeft || onTiming) continue
                    val byteVal = bytes[(bitPtr / 8) % bytes.size.coerceAtLeast(1)].toInt()
                    val bit = ((byteVal shr (bitPtr % 8)) and 1) == 1
                    val mask = ((x + y) and 1) == 0
                    matrix[y * n + x] = bit xor mask
                    bitPtr++
                }
            }
            return matrix
        }

        fun getLocalIpAddress(context: Context): String {
            runCatching {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val ipInt = wm?.connectionInfo?.ipAddress ?: 0
                if (ipInt != 0) {
                    return String.format(
                        "%d.%d.%d.%d",
                        ipInt and 0xFF,
                        ipInt shr 8 and 0xFF,
                        ipInt shr 16 and 0xFF,
                        ipInt shr 24 and 0xFF
                    )
                }
            }
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces()
                while (ifaces.hasMoreElements()) {
                    val nif = ifaces.nextElement()
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (!addr.isLoopbackAddress && addr is Inet4Address) {
                            return addr.hostAddress ?: "127.0.0.1"
                        }
                    }
                }
            }
            return "127.0.0.1"
        }
    }
}
