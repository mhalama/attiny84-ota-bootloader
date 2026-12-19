package cz.goedel.irsendhex.nrf24

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UploaderTest {
    private class FakeLink(var available: Boolean = true) : FirmwareLink {
        val sent = mutableListOf<ByteArray>()
        var closed = false
        override fun start(payload: ByteArray) = available.also { if (it) sent += payload }
        override fun send(payload: ByteArray) {
            sent += payload
        }
        override fun close() {
            closed = true
        }
    }

    private val image = ByteArray(40).also { it[1] = 0xC0.toByte() }
    private val link = FakeLink()
    private lateinit var ack: (Int) -> Unit
    private val repository = TransferRepository()

    private fun TestScope.uploader() = Uploader(
        repository,
        { onAck, _ -> link.also { ack = onAck } },
        backgroundScope,
        { testScheduler.currentTime },
    )

    @Test
    fun uploadsEveryFrameAndReportsSuccess() = runTest {
        val outcome = uploader().start(image)!!
        for (index in 0 until 3) ack(index)
        ack(FrameProtocol.INDEX_FINAL)
        assertTrue(outcome.await().success)
        assertEquals(FrameProtocol.frames(image).size, link.sent.size)
        assertTrue(link.closed)
        assertFalse(repository.state.value.running)
    }

    @Test
    fun onlyOneUploadAtATime() = runTest {
        val uploader = uploader()
        val first = uploader.start(image)!!
        assertNull(uploader.start(image))
        uploader.cancel()
        assertEquals("Cancelled", first.await().message)
        assertTrue(uploader.start(image) != null)
    }

    @Test
    fun retriesAndThenGivesUp() = runTest {
        val outcome = uploader().start(image)!!
        ack(0)
        advanceTimeBy(Transfer.RETRY_MS + 200)
        assertEquals(1, repository.state.value.retries)
        advanceTimeBy(Transfer.STALL_MS)
        runCurrent()
        assertFalse(outcome.await().success)
        assertTrue(link.closed)
    }

    @Test
    fun sendsTheBootCommandUntilTheDeviceAnswers() = runTest {
        uploader().start(image, 7)
        assertEquals(1, link.sent.size)
        assertTrue(link.sent[0].contentEquals(FrameProtocol.bootCommand(7)))
        ack(0) // not an answer to the command
        assertEquals(1, link.sent.size)
        ack(FrameProtocol.INDEX_BOOT)
        assertTrue(link.sent[1].contentEquals(FrameProtocol.frames(image)[0]))
    }

    @Test
    fun sendsTheImageWhenNobodyAnswersTheBootCommand() = runTest {
        uploader().start(image, 7)
        advanceTimeBy(Uploader.BOOT_WAIT_MS - 200)
        assertEquals(1, link.sent.size)
        advanceTimeBy(400)
        assertTrue(link.sent[1].contentEquals(FrameProtocol.frames(image)[0]))
    }

    @Test
    fun failsWhenBluetoothIsOff() = runTest {
        link.available = false
        assertFalse(uploader().start(image)!!.await().success)
    }
}
