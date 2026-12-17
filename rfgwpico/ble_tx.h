// Acknowledgements of the events of the ATtiny84 chips: the Pico advertises them for a short
// while (BTstack, the same radio as the scan). The chip listens on BLE channel 37 only.
#ifndef BLE_TX_H
#define BLE_TX_H
#include <stdbool.h>
#include <stdint.h>

// Acknowledges the event with this counter. Call it from the main loop for every event that
// was valid and not older than the last one, a copy included (the chip may have missed
// the first acknowledgement).
void ble_tx_ack(uint16_t device, uint32_t counter);

// Asks a chip to stay awake and listen for a while after its next events are acknowledged
// (the flag ACK_STAY_AWAKE), e.g. to send it the command for the bootloader. device 0xFFFF
// is every chip. For now nothing in the gateway calls it.
void ble_tx_stay_awake(uint16_t device, bool on);
#endif
