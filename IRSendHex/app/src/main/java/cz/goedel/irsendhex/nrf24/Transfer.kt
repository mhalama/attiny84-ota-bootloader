package cz.goedel.irsendhex.nrf24

/** Stop-and-wait state machine. No Android dependencies; times are in milliseconds. */
class Transfer(image: ByteArray, startedAt: Long) {
    enum class Event { IGNORED, NEXT, DONE, VERIFY_FAILED }
    enum class Tick { WAIT, RETRY, GIVE_UP }

    private val frames = FrameProtocol.frames(image)
    private val imageSize = image.size
    private var position = 0
    private var lastProgress = startedAt
    private var lastSend = startedAt
    private var firstAck: Long? = null
    private var lastAck = startedAt

    var retries = 0
        private set
    var finished = false
        private set

    val frame: ByteArray get() = frames[position]
    val blockCount get() = frames.size - 1
    val ackedBlocks get() = minOf(position, blockCount)
    val ackedBytes get() = minOf(position * FrameProtocol.BLOCK_SIZE, imageSize)
    val isFinalFrame get() = position == blockCount
    val waitingForDevice get() = position == 0

    /** Average since the first ACK, so waiting for the reset does not count. */
    val bytesPerSecond: Int
        get() {
            val since = firstAck ?: return 0
            val elapsed = lastAck - since
            val bytes = ackedBytes - FrameProtocol.BLOCK_SIZE
            return if (elapsed > 0 && bytes > 0) (bytes * 1000L / elapsed).toInt() else 0
        }

    fun onAck(index: Int, now: Long): Event {
        if (finished) return Event.IGNORED
        if (isFinalFrame && index == FrameProtocol.INDEX_ERROR) {
            finished = true
            return Event.VERIFY_FAILED
        }
        val expected = if (isFinalFrame) FrameProtocol.INDEX_FINAL else position
        if (index != expected) return Event.IGNORED
        if (firstAck == null) firstAck = now
        lastAck = now
        lastProgress = now
        lastSend = now
        if (isFinalFrame) {
            finished = true
            return Event.DONE
        }
        position++
        return Event.NEXT
    }

    fun onTick(now: Long): Tick {
        val limit = if (waitingForDevice) WAIT_FOR_DEVICE_MS else STALL_MS
        if (now - lastProgress >= limit) return Tick.GIVE_UP
        // the first block also has to wait for the flash erase
        if (now - lastSend < RETRY_MS) return Tick.WAIT
        lastSend = now
        if (!waitingForDevice) retries++
        return Tick.RETRY
    }

    companion object {
        const val RETRY_MS = 1_000L
        const val STALL_MS = 30_000L
        const val WAIT_FOR_DEVICE_MS = 120_000L
    }
}
