package cz.goedel.irsendhex.ir

import android.hardware.ConsumerIrManager

/** Abstrakce IR vysílače pro snadné injektování přes Koin a unit testy. */
interface IrTransmitter {
    val hasEmitter: Boolean
    fun transmit(carrierHz: Int, pattern: IntArray)
}

class AndroidIrTransmitter(
    private val manager: ConsumerIrManager?,
) : IrTransmitter {
    override val hasEmitter: Boolean = manager?.hasIrEmitter() == true

    override fun transmit(carrierHz: Int, pattern: IntArray) {
        val ir = manager ?: error("IR vysílač není dostupný")
        ir.transmit(carrierHz, pattern)
    }
}
