/*
 * Test application: LED (with resistor) between PB0 and GND.
 * It also listens for the "switch to the bootloader" command for this chip, so
 * that it can be replaced over the air without pressing reset.
 */
#include <avr/io.h>
#include <avr/pgmspace.h>
#include <util/delay.h>

#include "bootloader_api.h"

#define BLINK_MS 90

/* Program description for IRSendHex (its program database): the flash image is searched for the
 * "APPINFO1" marker, followed by the name and the version, both ASCII padded with zeros. */
struct app_info {
    char magic[8];              /* without a terminating zero */
    char name[16];              /* at most 15 characters */
    char version[8];            /* at most 7 characters */
};

/* "used": the program does not read the structure, the compiler would otherwise drop it */
static const struct app_info app_info PROGMEM __attribute__((used)) = {
    .magic = "APPINFO1",
    .name = "nrf24 blink",
    .version = "1.0",
};

/* Při nepoužívání rádia: bootloader ho vypnul, ale jeho piny nechal plavat.
 * Nastavíme je do klidu, aby rušení rádio neprobralo a nerostl odběr. */
static void radio_idle(void)
{
    PORTA |= _BV(PA1) | _BV(PA7);                       /* CSN = 1, pull-up na MISO */
    PORTA &= ~(_BV(PA0) | _BV(PA2) | _BV(PA3));         /* CE, SCK, MOSI = 0 */
    DDRA  |= _BV(PA0) | _BV(PA1) | _BV(PA2) | _BV(PA3); /* CE, CSN, SCK, MOSI výstupy */
}

static void switch_to_bootloader(void)
{
    /* tell the phone; several times, because it may miss one */
    static const uint8_t ack[2] = { BL_IDX_BOOT & 0xFF, BL_IDX_BOOT >> 8 };
    for (uint8_t i = 0; i < 5; i++) {
        bl_ble_advertise(ack, sizeof ack);
        _delay_ms(30);
    }
    bl_enter_bootloader();
}

int main(void)
{
    static uint8_t frame[BL_FRAME_LEN];
    uint16_t id = bl_device_id();   /* 0 = old bootloader, no remote switching */
    uint8_t ms = 0;

    /* A listening radio draws about 13 mA; a program that does not need the
     * command keeps only radio_idle(). */
    if (id)
        bl_nrf24_init();
    else
        radio_idle();

    DDRB |= _BV(PB0);
    for (;;) {
        if (id && bl_nrf24_receive(frame) && bl_ble_decode_frame(frame) && bl_is_boot_command(frame, id))
            switch_to_bootloader();

        _delay_ms(1);
        if (++ms >= BLINK_MS) {
            ms = 0;
            PINB = _BV(PB0);    /* toggle */
        }
    }
}
