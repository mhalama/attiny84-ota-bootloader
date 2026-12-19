package cz.goedel.irsendhex.nrf24

/** The radio link to the bootloader. Used from the main thread only. */
interface FirmwareLink {
    /** Returns false when the radio is unavailable. */
    fun start(payload: ByteArray): Boolean
    fun send(payload: ByteArray)
    fun close()
}

fun interface LinkFactory {
    fun create(onAck: (Int) -> Unit, onError: (String) -> Unit): FirmwareLink
}

fun interface Clock {
    /** Monotonic milliseconds. */
    fun now(): Long
}
