/*
 * Application using the radio code that already sits in the bootloader.
 * Advertises a counter once a second (visible in any BLE scanner: address
 * C0:F2:4B:00:00:01, company 0xFFFF) and toggles the LED on PB0 whenever a
 * frame with a non-zero index arrives.
 */
#include <avr/io.h>
#include <util/delay.h>

#include "bootloader_api.h"

int main(void)
{
    static uint8_t frame[BL_FRAME_LEN];
    uint8_t message[3] = { 'T', 0, 0 };     /* not 2 bytes: that is an ACK */
    uint16_t counter = 0, last_index = 0;
    uint8_t ticks = 0;

    DDRB |= _BV(PB0);
    if (!bl_api_present())
        for (;;) {                           /* old bootloader: blink fast */
            PINB = _BV(PB0);
            _delay_ms(100);
        }
    bl_nrf24_init();

    for (;;) {
        if (bl_nrf24_receive(frame) && bl_ble_decode_frame(frame)) {
            uint16_t index = frame[BL_OFF_INDEX] | (uint16_t)frame[BL_OFF_INDEX + 1] << 8;
            if (index && index != last_index) {
                last_index = index;
                PINB = _BV(PB0);
            }
        }
        _delay_ms(5);
        if (++ticks == 200) {
            ticks = 0;
            counter++;
            message[1] = (uint8_t)counter;
            message[2] = counter >> 8;
            bl_ble_advertise(message, sizeof message);
        }
    }
}
