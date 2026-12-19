package cz.goedel.irsendhex.nrf24

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class Outcome(val success: Boolean, val message: String)

/**
 * Runs one firmware upload at a time, whoever asked for it. Main thread only.
 * [SenderService] must be in the foreground while an upload runs.
 */
class Uploader(
    private val repository: TransferRepository,
    private val links: LinkFactory,
    private val scope: CoroutineScope,
    private val clock: Clock,
) {
    private class Session(val transfer: Transfer) {
        val outcome = CompletableDeferred<Outcome>()
        var link: FirmwareLink? = null
        var ticker: Job? = null
        /** Set while the boot command is on air, before the first block. */
        var bootDeadline: Long? = null
    }

    private var session: Session? = null

    /** Returns the eventual result, or null if an upload is already running. */
    fun start(image: ByteArray, deviceId: Int? = null): Deferred<Outcome>? {
        if (session != null) return null
        val current = Session(Transfer(image, clock.now()))
        session = current
        repository.update {
            TransferState(running = true, blockCount = current.transfer.blockCount, log = it.log)
        }
        publish(current.transfer)
        if (deviceId == null) {
            repository.log(
                "Sending ${image.size} B in ${current.transfer.blockCount} blocks. Reset the ATtiny84 now.",
            )
        } else {
            current.bootDeadline = clock.now() + BOOT_WAIT_MS
            repository.log("Asking device %04X to switch to the bootloader".format(deviceId))
            repository.update { it.copy(status = "Switching to the bootloader") }
        }

        val link = links.create(
            onAck = { index -> handleAck(current, index) },
            onError = { if (session === current) finish(false, "Failed: $it") },
        )
        current.link = link
        // a permission may have been revoked since it was granted
        val first = deviceId?.let(FrameProtocol::bootCommand) ?: current.transfer.frame
        val started = runCatching { link.start(first) }.getOrDefault(false)
        if (!started) {
            finish(false, "Failed: Bluetooth is off or its permission is missing")
        } else {
            current.ticker = scope.launch { tick(current) }
        }
        return current.outcome
    }

    fun cancel() = finish(false, "Cancelled")

    private suspend fun tick(current: Session) {
        val transfer = current.transfer
        while (session === current) {
            delay(TICK_MS)
            if (session !== current) return
            val bootDeadline = current.bootDeadline
            if (bootDeadline != null) {
                if (clock.now() >= bootDeadline) {
                    // already in the bootloader, or its application does not listen
                    sendImage(current, "No answer to the command, sending anyway (reset the ATtiny84 if needed)")
                }
                continue
            }
            when (transfer.onTick(clock.now())) {
                Transfer.Tick.RETRY -> {
                    current.link?.send(transfer.frame)
                    if (!transfer.waitingForDevice) {
                        repository.log("No ACK, retrying ${describe(transfer)}")
                    }
                    publish(transfer)
                }
                Transfer.Tick.GIVE_UP -> finish(
                    false,
                    if (transfer.waitingForDevice) "Failed: the device never answered"
                    else "Failed: connection lost at ${describe(transfer)}",
                )
                Transfer.Tick.WAIT -> Unit
            }
        }
    }

    private fun handleAck(current: Session, index: Int) {
        if (session !== current) return
        if (current.bootDeadline != null) {
            if (index == FrameProtocol.INDEX_BOOT) {
                sendImage(current, "Device is switching to the bootloader")
            }
            return
        }
        val transfer = current.transfer
        val wasWaiting = transfer.waitingForDevice
        when (transfer.onAck(index, clock.now())) {
            Transfer.Event.IGNORED -> return
            Transfer.Event.NEXT -> {
                if (wasWaiting) repository.log("Device answered")
                current.link?.send(transfer.frame)
                publish(transfer)
                if (transfer.isFinalFrame) repository.log("All blocks sent, verifying")
            }
            Transfer.Event.DONE -> {
                publish(transfer)
                finish(true, "Done: firmware verified")
            }
            Transfer.Event.VERIFY_FAILED -> finish(false, "Failed: CRC check on the device")
        }
    }

    private fun sendImage(current: Session, message: String) {
        current.bootDeadline = null
        repository.log(message)
        current.link?.send(current.transfer.frame)
        publish(current.transfer)
    }

    private fun publish(transfer: Transfer) {
        val status = when {
            transfer.waitingForDevice -> "Waiting for the device (reset it)"
            transfer.isFinalFrame -> "Verifying"
            else -> "Uploading"
        }
        repository.update {
            it.copy(
                status = status,
                block = transfer.ackedBlocks,
                bytesPerSecond = transfer.bytesPerSecond,
                retries = transfer.retries,
            )
        }
    }

    private fun describe(transfer: Transfer) =
        if (transfer.isFinalFrame) "final frame" else "block ${transfer.ackedBlocks}"

    private fun finish(success: Boolean, message: String) {
        val current = session ?: return
        session = null
        current.ticker?.cancel()
        current.link?.close()
        val transfer = current.transfer
        repository.log("$message (${transfer.retries} retries, ${transfer.bytesPerSecond} B/s)")
        repository.update { it.copy(running = false, status = message) }
        current.outcome.complete(Outcome(success, message))
    }

    companion object {
        private const val TICK_MS = 100L
        /** A sleeping application listens only once every 8 s (blink_sleep/). */
        const val BOOT_WAIT_MS = 12_000L
    }
}
