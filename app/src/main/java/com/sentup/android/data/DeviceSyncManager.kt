package com.sentup.android.data

import android.net.Uri
import com.sentup.android.util.KLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Direct, zero-server, PIN-protected LAN device-to-device sync for Sentüp.
 *
 * Device A serializes the complete [BackupRepository] ZIP (settings, app icon,
 * icon shape, custom icon styles, subscription & Explore folders, custom music
 * folders, playlists, likes, history) and hosts it on an ephemeral local HTTP
 * socket with a one-time 6-digit PIN + SHA-256 integrity header for 5 minutes.
 *
 * Device B scans the QR code (`sentup://sync?h=<ip>&p=<port>&k=<pin>`) or pastes
 * the short pairing code (`<ip>:<port>-<pin>`), downloads the ZIP directly over
 * local Wi-Fi/Hotspot, verifies SHA-256, and feeds it into the standard Restore
 * Preview flow.
 */
object DeviceSyncManager {

    private const val TAG = "DeviceSyncManager"
    private const val SESSION_TTL_MS = 5L * 60L * 1000L

    data class QrMatrix(
        val size: Int,
        val modules: BooleanArray,
    )

    sealed class HostState {
        data object Idle : HostState()
        data object Preparing : HostState()
        data class Hosting(
            val ip: String,
            val port: Int,
            val pin: String,
            val pairingCode: String,
            val qrUri: String,
            val manifest: BackupManifest,
            val payloadBytes: Int,
            val transferCount: Int,
            val expiresAtMs: Long,
        ) : HostState()
        data class Error(val message: String) : HostState()
    }

    data class ParsedPairing(
        val host: String,
        val port: Int,
        val pin: String,
    )

    private val _hostState = MutableStateFlow<HostState>(HostState.Idle)
    val hostState: StateFlow<HostState> = _hostState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverJob: Job? = null
    private var timeoutJob: Job? = null

    @Volatile
    private var activeSocket: ServerSocket? = null

    private val lanClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .build()
    }

    fun generateQrMatrix(content: String): QrMatrix? = runCatching {
        PureQrEncoder.encodeByteEccM(content)
    }.getOrNull()

    fun startHosting(repository: BackupRepository) {
        stopHosting()
        _hostState.value = HostState.Preparing
        serverJob = scope.launch {
            try {
                val ip = detectLocalIpv4()
                if (ip == null) {
                    _hostState.value = HostState.Error("Yerel Wi-Fi veya Hotspot IP adresi bulunamadı. İki cihazı aynı Wi-Fi'ye veya erişim noktasına bağlayın.")
                    return@launch
                }
                val exported = repository.exportBytes()
                if (exported == null) {
                    _hostState.value = HostState.Error("Yedek paketi oluşturulamadı.")
                    return@launch
                }
                val (manifest, payload) = exported
                val sha256Hex = sha256(payload)
                val pin = (100_000 + SecureRandom().nextInt(900_000)).toString()
                val socket = ServerSocket(0)
                activeSocket = socket
                val port = socket.localPort
                val pairingCode = "$ip:$port-$pin"
                val qrUri = "sentup://sync?h=$ip&p=$port&k=$pin"
                val expiresAt = System.currentTimeMillis() + SESSION_TTL_MS

                _hostState.value = HostState.Hosting(
                    ip = ip,
                    port = port,
                    pin = pin,
                    pairingCode = pairingCode,
                    qrUri = qrUri,
                    manifest = manifest,
                    payloadBytes = payload.size,
                    transferCount = 0,
                    expiresAtMs = expiresAt,
                )

                timeoutJob?.cancel()
                timeoutJob = scope.launch {
                    delay(SESSION_TTL_MS)
                    stopHosting()
                }

                while (isActive && !socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (_: SocketException) {
                        break
                    }
                    launch {
                        handleClient(client, pin, payload, sha256Hex)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                KLog.e(TAG, "Device sync host error", e)
                _hostState.value = HostState.Error(e.message ?: "Eşitleme sunucusu başlatılamadı.")
            }
        }
    }

    private fun handleClient(
        client: java.net.Socket,
        expectedPin: String,
        payload: ByteArray,
        sha256Hex: String,
    ) {
        client.use { sock ->
            sock.soTimeout = 10_000
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            val requestLine = reader.readLine() ?: return
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }
            val out = sock.getOutputStream()
            val parts = requestLine.split(' ')
            val pathAndQuery = parts.getOrNull(1).orEmpty()
            val uri = runCatching { Uri.parse("http://local$pathAndQuery") }.getOrNull()
            val providedPin = uri?.getQueryParameter("pin").orEmpty()

            if (uri?.path != "/backup" || providedPin != expectedPin) {
                val body = "Invalid PIN".toByteArray()
                val header = "HTTP/1.1 403 Forbidden\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                out.write(header.toByteArray())
                out.write(body)
                out.flush()
                return
            }

            val header = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/zip\r\n")
                append("Content-Length: ${payload.size}\r\n")
                append("X-Sentup-Sha256: $sha256Hex\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray())
            out.write(payload)
            out.flush()

            val current = _hostState.value
            if (current is HostState.Hosting) {
                _hostState.value = current.copy(transferCount = current.transferCount + 1)
            }
        }
    }

    fun stopHosting() {
        timeoutJob?.cancel()
        timeoutJob = null
        serverJob?.cancel()
        serverJob = null
        runCatching { activeSocket?.close() }
        activeSocket = null
        _hostState.value = HostState.Idle
    }

    /**
     * Parses either `sentup://sync?h=192.168.1.42&p=54321&k=849201` or `192.168.1.42:54321-849201`.
     */
    fun parsePairingInput(raw: String): ParsedPairing? {
        val text = raw.trim()
        if (text.isBlank()) return null

        if (text.startsWith("sentup://", ignoreCase = true)) {
            val uri = runCatching { Uri.parse(text) }.getOrNull() ?: return null
            val host = uri.getQueryParameter("h")?.trim().orEmpty()
            val port = uri.getQueryParameter("p")?.toIntOrNull() ?: return null
            val pin = uri.getQueryParameter("k")?.trim().orEmpty()
            if (host.isBlank() || port !in 1..65535 || pin.length < 4) return null
            return ParsedPairing(host, port, pin)
        }

        val match = Regex("""^(\d{1,3}(?:\.\d{1,3}){3}):(\d{2,5})[\s\-/]+(\d{4,8})$""").matchEntire(text)
            ?: return null
        val host = match.groupValues[1]
        val port = match.groupValues[2].toIntOrNull() ?: return null
        val pin = match.groupValues[3]
        if (port !in 1..65535) return null
        return ParsedPairing(host, port, pin)
    }

    /**
     * Downloads the backup package from Device A, verifies SHA-256, and returns a [BackupSnapshot]
     * ready for the standard Restore Preview dialog.
     */
    suspend fun fetchFromDevice(
        repository: BackupRepository,
        pairing: ParsedPairing,
    ): Result<BackupSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "http://${pairing.host}:${pairing.port}/backup?pin=${pairing.pin}"
            val req = Request.Builder().url(url).get().build()
            lanClient.newCall(req).execute().use { resp ->
                if (resp.code == 403) error("Eşleştirme PIN kodu hatalı veya süresi dolmuş.")
                if (!resp.isSuccessful) error("Cihaz yanıt vermedi (HTTP ${resp.code}).")
                val bytes = resp.body?.bytes() ?: error("Boş yedek verisi alındı.")
                val expectedSha = resp.header("X-Sentup-Sha256")
                if (!expectedSha.isNullOrBlank()) {
                    val actualSha = sha256(bytes)
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        error("Aktarım bütünlük doğrulaması (SHA-256) başarısız oldu.")
                    }
                }
                repository.peekBytes(bytes)
                    ?: error("Alınan paket geçerli bir Sentüp yedeği değil.")
            }
        }
    }

    private fun detectLocalIpv4(): String? {
        val candidates = mutableListOf<Pair<Int, String>>()
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
        while (ifaces.hasMoreElements()) {
            val nif = ifaces.nextElement()
            if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
            val name = nif.name.orEmpty().lowercase()
            val priority = when {
                name.startsWith("wlan") -> 0
                name.startsWith("ap") || name.startsWith("swlan") -> 1
                name.startsWith("eth") || name.startsWith("en") -> 2
                else -> 3
            }
            val addrs = nif.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                    val host = addr.hostAddress ?: continue
                    if (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")) {
                        candidates.add(priority to host)
                    }
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Zero-dependency ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level M, Versions 1–6).
     * Produces standard scannable QR codes for up to 106 UTF-8 bytes without external JARs.
     */
    private object PureQrEncoder {
        private data class VersionSpec(
            val version: Int,
            val dataCodewords: Int,
            val eccPerBlock: Int,
            val blocks: Int,
            val alignCenters: IntArray,
        )

        // ISO/IEC 18004 Table 9 for ECC Level M (Versions 1..6)
        private val SPECS = listOf(
            VersionSpec(1, 16, 10, 1, intArrayOf()),
            VersionSpec(2, 28, 16, 1, intArrayOf(6, 18)),
            VersionSpec(3, 44, 26, 1, intArrayOf(6, 22)),
            VersionSpec(4, 64, 18, 2, intArrayOf(6, 26)),
            VersionSpec(5, 86, 24, 2, intArrayOf(6, 30)),
            VersionSpec(6, 108, 16, 4, intArrayOf(6, 34)),
        )

        fun encodeByteEccM(text: String): QrMatrix {
            val bytes = text.toByteArray(StandardCharsets.UTF_8)
            val spec = SPECS.firstOrNull { bytes.size + 2 <= it.dataCodewords }
                ?: error("QR payload too long (${bytes.size} bytes)")

            val bits = ArrayList<Boolean>(spec.dataCodewords * 8)
            fun appendBits(value: Int, count: Int) {
                for (i in (count - 1) downTo 0) bits.add(((value ushr i) and 1) != 0)
            }
            // Byte mode indicator (0100) + 8-bit char count
            appendBits(0b0100, 4)
            appendBits(bytes.size, 8)
            for (b in bytes) appendBits(b.toInt() and 0xFF, 8)

            val capacityBits = spec.dataCodewords * 8
            val terminator = minOf(4, capacityBits - bits.size)
            appendBits(0, terminator)
            while (bits.size % 8 != 0) bits.add(false)
            var padToggle = true
            while (bits.size < capacityBits) {
                appendBits(if (padToggle) 0xEC else 0x11, 8)
                padToggle = !padToggle
            }

            val dataBytes = ByteArray(spec.dataCodewords) { i ->
                var v = 0
                for (b in 0 until 8) {
                    if (bits[i * 8 + b]) v = v or (1 shl (7 - b))
                }
                v.toByte()
            }

            val codewords = interleaveWithEcc(dataBytes, spec)
            val size = spec.version * 4 + 17
            val modules = BooleanArray(size * size)
            val isFunction = BooleanArray(size * size)

            fun setFunc(x: Int, y: Int, dark: Boolean) {
                if (x in 0 until size && y in 0 until size) {
                    modules[y * size + x] = dark
                    isFunction[y * size + x] = true
                }
            }

            // Finder patterns + separators
            fun drawFinder(cx: Int, cy: Int) {
                for (dy in -4..4) {
                    for (dx in -4..4) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        val dark = dist != 2 && dist != 4
                        setFunc(cx + dx, cy + dy, dark)
                    }
                }
            }
            drawFinder(3, 3)
            drawFinder(size - 4, 3)
            drawFinder(3, size - 4)

            // Alignment patterns
            val centers = spec.alignCenters
            for (cy in centers) {
                for (cx in centers) {
                    if ((cx == 6 && cy == 6) ||
                        (cx == 6 && cy == size - 7) ||
                        (cx == size - 7 && cy == 6)
                    ) continue
                    for (dy in -2..2) {
                        for (dx in -2..2) {
                            val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                            setFunc(cx + dx, cy + dy, dist != 1)
                        }
                    }
                }
            }

            // Timing patterns
            for (i in 0 until size) {
                if (!isFunction[6 * size + i]) setFunc(i, 6, i % 2 == 0)
                if (!isFunction[i * size + 6]) setFunc(6, i, i % 2 == 0)
            }

            // Reserve format info + dark module
            for (i in 0..8) {
                if (i != 6) {
                    setFunc(8, i, false)
                    setFunc(i, 8, false)
                }
            }
            for (i in (size - 8) until size) {
                setFunc(8, i, false)
                setFunc(i, 8, false)
            }
            setFunc(8, size - 8, true)

            // Place data + ECC bits in standard upward/downward zigzag
            var bitIndex = 0
            val totalBits = codewords.size * 8
            var right = size - 1
            var upward = true
            while (right >= 1) {
                if (right == 6) right--
                for (vert in 0 until size) {
                    val y = if (upward) size - 1 - vert else vert
                    for (j in 0..1) {
                        val x = right - j
                        if (!isFunction[y * size + x]) {
                            val dark = if (bitIndex < totalBits) {
                                ((codewords[bitIndex ushr 3].toInt() ushr (7 - (bitIndex and 7))) and 1) != 0
                            } else {
                                false
                            }
                            bitIndex++
                            // Apply Mask 0: (x + y) % 2 == 0
                            val masked = if ((x + y) % 2 == 0) !dark else dark
                            modules[y * size + x] = masked
                        }
                    }
                }
                upward = !upward
                right -= 2
            }

            // Write Format Info for ECC M (00) + Mask 0 (000) -> 5-bit data = 00000 -> BCH+mask = 0x5412
            val formatBits = 0x5412
            for (i in 0..5) setFunc(8, i, ((formatBits ushr i) and 1) != 0)
            setFunc(8, 7, ((formatBits ushr 6) and 1) != 0)
            setFunc(8, 8, ((formatBits ushr 7) and 1) != 0)
            setFunc(7, 8, ((formatBits ushr 8) and 1) != 0)
            for (i in 9..14) setFunc(14 - i, 8, ((formatBits ushr i) and 1) != 0)
            for (i in 0..7) setFunc(size - 1 - i, 8, ((formatBits ushr i) and 1) != 0)
            for (i in 8..14) setFunc(8, size - 15 + i, ((formatBits ushr i) and 1) != 0)

            return QrMatrix(size = size, modules = modules)
        }

        private fun interleaveWithEcc(data: ByteArray, spec: VersionSpec): ByteArray {
            val blockSize = spec.dataCodewords / spec.blocks
            val dataBlocks = Array(spec.blocks) { b ->
                data.copyOfRange(b * blockSize, (b + 1) * blockSize)
            }
            val gen = rsGenerator(spec.eccPerBlock)
            val eccBlocks = Array(spec.blocks) { b -> rsRemainder(dataBlocks[b], gen) }
            val out = ByteArray(spec.dataCodewords + spec.blocks * spec.eccPerBlock)
            var idx = 0
            for (i in 0 until blockSize) {
                for (b in 0 until spec.blocks) out[idx++] = dataBlocks[b][i]
            }
            for (i in 0 until spec.eccPerBlock) {
                for (b in 0 until spec.blocks) out[idx++] = eccBlocks[b][i]
            }
            return out
        }

        private fun gfMul(x: Int, y: Int): Int {
            var z = 0
            var a = x
            var b = y
            for (i in 0 until 8) {
                if ((b and 1) != 0) z = z xor a
                val hi = (a and 0x80) != 0
                a = (a shl 1) and 0xFF
                if (hi) a = a xor 0x1D
                b = b ushr 1
            }
            return z
        }

        private fun rsGenerator(degree: Int): IntArray {
            val poly = IntArray(degree)
            poly[degree - 1] = 1
            var root = 1
            for (i in 0 until degree) {
                for (j in 0 until degree) {
                    poly[j] = gfMul(poly[j], root)
                    if (j + 1 < degree) poly[j] = poly[j] xor poly[j + 1]
                }
                root = gfMul(root, 2)
            }
            return poly
        }

        private fun rsRemainder(data: ByteArray, gen: IntArray): ByteArray {
            val rem = IntArray(gen.size)
            for (b in data) {
                val factor = (b.toInt() and 0xFF) xor rem[0]
                for (i in 0 until rem.size - 1) rem[i] = rem[i + 1]
                rem[rem.size - 1] = 0
                for (i in gen.indices) rem[i] = rem[i] xor gfMul(gen[i], factor)
            }
            return ByteArray(rem.size) { rem[it].toByte() }
        }
    }
}
