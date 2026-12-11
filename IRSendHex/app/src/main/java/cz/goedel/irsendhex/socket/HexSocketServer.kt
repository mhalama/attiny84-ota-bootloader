package cz.goedel.irsendhex.socket

import cz.goedel.irsendhex.ir.Firmware
import cz.goedel.irsendhex.ir.IntelHex
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.isClosed
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.LineEnding
import io.ktor.utils.io.charsets.TooLongLineException
import io.ktor.utils.io.readLineStrictTo
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.EOFException
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.time.Duration.Companion.milliseconds

sealed interface SocketServerState {
    data object Stopped : SocketServerState
    data class Listening(val port: Int, val addresses: List<String>) : SocketServerState
    data class Error(val message: String) : SocketServerState
}

sealed interface HexReceiveResult {
    data object Sent : HexReceiveResult
    data object Cancelled : HexReceiveResult
    data class Rejected(val reason: String) : HexReceiveResult
}

/**
 * TCP socket server built on Ktor (`ktor-network`) that receives Intel HEX files
 * and passes them on to be sent through the IR emitter.
 */
class HexSocketServer(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val addressProvider: () -> List<String> = ::localIpv4Addresses,
    private val readTimeoutMs: Long = DEFAULT_READ_TIMEOUT_MS,
) {
    private val lifecycleMutex = Mutex()
    private val _state = MutableStateFlow<SocketServerState>(SocketServerState.Stopped)
    val state: StateFlow<SocketServerState> = _state.asStateFlow()

    private var selectorManager: SelectorManager? = null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    suspend fun start(
        scope: CoroutineScope,
        port: Int,
        host: String = DEFAULT_HOST,
        onHexReceived: suspend (sourceName: String, firmware: Firmware) -> HexReceiveResult,
    ) = lifecycleMutex.withLock {
        stopInternal()
        try {
            val (selector, server) = withContext(ioDispatcher) {
                val createdSelector = SelectorManager(ioDispatcher)
                try {
                    val boundServer = aSocket(createdSelector).tcp().bind(host, port) {
                        reuseAddress = true
                    }
                    createdSelector to boundServer
                } catch (e: Throwable) {
                    createdSelector.close()
                    throw e
                }
            }

            selectorManager = selector
            serverSocket = server
            val boundPort = (server.localAddress as? InetSocketAddress)?.port ?: port
            _state.value = SocketServerState.Listening(boundPort, addressProvider())

            acceptJob = scope.launch(ioDispatcher) {
                try {
                    while (isActive) {
                        val client = try {
                            server.accept()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            if (!isActive || server.isClosed) break
                            continue
                        }
                        launch {
                            handleClient(client, onHexReceived)
                        }
                    }
                } finally {
                    runCatching { server.close() }
                    runCatching { selector.close() }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = SocketServerState.Error(e.message ?: e.toString())
        }
    }

    suspend fun stop() = lifecycleMutex.withLock {
        stopInternal()
    }

    fun close() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { selectorManager?.close() }
        selectorManager = null
        _state.value = SocketServerState.Stopped
    }

    private fun stopInternal() {
        close()
    }

    private suspend fun handleClient(
        socket: Socket,
        onHexReceived: suspend (sourceName: String, firmware: Firmware) -> HexReceiveResult,
    ) {
        try {
            val readChannel = socket.openReadChannel()
            val writeChannel = socket.openWriteChannel(autoFlush = true)
            val remoteLabel = formatRemoteAddress(socket)

            val hexText = try {
                readHexPayload(readChannel)
            } catch (_: TimeoutCancellationException) {
                writeLineSafely(writeChannel, "ERROR: Timed out while receiving the HEX file")
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                writeLineSafely(writeChannel, "ERROR: ${e.message ?: e}")
                return
            }

            val firmware = try {
                IntelHex.parse(hexText)
            } catch (e: Exception) {
                writeLineSafely(writeChannel, "ERROR: ${e.message ?: e}")
                return
            }

            writeLineSafely(
                writeChannel,
                "OK: Received ${firmware.byteCount} B (${firmware.pages.size} pages), sending over IR...",
            )

            when (val result = onHexReceived(remoteLabel, firmware)) {
                HexReceiveResult.Sent ->
                    writeLineSafely(writeChannel, "OK: Sent over IR")

                HexReceiveResult.Cancelled ->
                    writeLineSafely(writeChannel, "CANCELLED: Transfer was stopped")

                is HexReceiveResult.Rejected ->
                    writeLineSafely(writeChannel, "ERROR: ${result.reason}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The client closing the connection does not crash the server
        } finally {
            runCatching { socket.close() }
        }
    }

    private suspend fun readHexPayload(channel: ByteReadChannel): String =
        withTimeout(readTimeoutMs.milliseconds) {
            val sb = StringBuilder()
            val lineBuffer = StringBuilder()
            while (true) {
                val remaining = IntelHex.MAX_FILE_CHARS - sb.length
                require(remaining > 0) { "The file is too large" }
                lineBuffer.setLength(0)
                val hasLine = try {
                    channel.readLineStrictTo(
                        out = lineBuffer,
                        limit = remaining.toLong(),
                        lineEnding = LineEnding.Lenient,
                    ) >= 0
                } catch (_: EOFException) {
                    lineBuffer.isNotEmpty()
                } catch (e: TooLongLineException) {
                    throw IllegalArgumentException("The file is too large", e)
                }
                if (!hasLine) break

                val line = lineBuffer.toString()
                if (sb.length + line.length + 1 > IntelHex.MAX_FILE_CHARS) {
                    throw IllegalArgumentException("The file is too large")
                }
                sb.append(line).append('\n')
                if (IntelHex.isEofRecord(line)) break
            }
            sb.toString()
        }

    private suspend fun writeLineSafely(channel: ByteWriteChannel, line: String) {
        try {
            channel.writeStringUtf8("$line\n")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The client may have closed the connection right after sending the data (fire-and-forget)
        }
    }

    private fun formatRemoteAddress(socket: Socket): String {
        val addr = runCatching { socket.remoteAddress }.getOrNull()
        val host = (addr as? InetSocketAddress)?.hostname ?: addr?.toString()
        return if (host.isNullOrBlank()) "socket.hex" else "socket ($host)"
    }

    companion object {
        const val DEFAULT_HOST = "0.0.0.0"
        const val DEFAULT_PORT = 5555
        const val DEFAULT_READ_TIMEOUT_MS = 15_000L
    }
}

fun localIpv4Addresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces()
        ?.asSequence()
        ?.filter { it.isUp && !it.isLoopback }
        ?.flatMap { it.inetAddresses.asSequence() }
        ?.filterIsInstance<Inet4Address>()
        ?.filter { !it.isLoopbackAddress }
        ?.mapNotNull { it.hostAddress }
        ?.distinct()
        ?.toList()
        .orEmpty()
}.getOrDefault(emptyList())
