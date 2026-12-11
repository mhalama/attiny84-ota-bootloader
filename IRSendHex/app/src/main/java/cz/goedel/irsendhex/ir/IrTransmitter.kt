package cz.goedel.irsendhex.ir

import android.hardware.ConsumerIrManager

/** IR emitter abstraction for easy injection through Koin and unit tests. */
interface IrTransmitter {
    val hasEmitter: Boolean
    fun transmit(carrierHz: Int, pattern: IntArray)
}

class AndroidIrTransmitter(
    private val manager: ConsumerIrManager?,
) : IrTransmitter {
    override val hasEmitter: Boolean = manager?.hasIrEmitter() == true

    override fun transmit(carrierHz: Int, pattern: IntArray) {
        val ir = manager ?: error("IR emitter is not available")
        ir.transmit(carrierHz, pattern)
    }
}
