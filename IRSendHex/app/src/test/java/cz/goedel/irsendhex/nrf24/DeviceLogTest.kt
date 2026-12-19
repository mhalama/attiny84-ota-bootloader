package cz.goedel.irsendhex.nrf24

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceLogTest {
    private class FakeScanner : LogScanner {
        var onData: ((ByteArray) -> Unit)? = null
        override fun start(onData: (ByteArray) -> Unit, onError: (String) -> Unit): Boolean {
            this.onData = onData
            return true
        }
        override fun stop() {
            onData = null
        }
    }

    private fun message(text: String) = byteArrayOf('L'.code.toByte(), 1, 0) + text.toByteArray()

    @Test
    fun anAckIsNotALogMessage() {
        assertNull(FrameProtocol.parseLog(byteArrayOf('L'.code.toByte(), 0)))
        assertNull(FrameProtocol.parseLog(null))
    }

    @Test
    fun repeatedCopiesAreShownOnce() = runTest {
        val repository = TransferRepository()
        val scanner = FakeScanner()
        val log = DeviceLog(repository, scanner, backgroundScope) { currentTime }
        log.enable()
        runCurrent()
        repeat(3) { scanner.onData!!(message("wake 1")) }
        scanner.onData!!(message("wake 2"))
        val lines = repository.state.value.log.filter { "Device 0001" in it }
        assertEquals(2, lines.size)
        assert(lines[0].endsWith("Device 0001: wake 1"))
        log.disable()
        assertNull(scanner.onData)
    }
}
