/*
 * Radio and BLE functions of the OTA bootloader, for use by the application.
 * Copy or include this header; do not compile the bootloader sources.
 *
 * - The functions use only registers and stack, no static RAM.
 * - PA0, PA1, PA2, PA3 and PA7 belong to the radio once bl_nrf24_init() ran.
 * - Delays are compiled for F_CPU = 1 MHz (CKDIV8): run at that clock.
 * - Not reentrant: call from the main program, not from interrupts.
 */
#ifndef BOOTLOADER_API_H
#define BOOTLOADER_API_H

#include <avr/boot.h>
#include <avr/eeprom.h>
#include <avr/interrupt.h>
#include <avr/io.h>
#include <avr/pgmspace.h>
#include <avr/wdt.h>
#include <stdint.h>

#include "event.h"   /* formats of events and acknowledgements; copy it with this header */

#define BL_API_ADDR     0x1FE0u
#define BL_BOOT_START   0x1380u   /* BOOT_START in the bootloader Makefile */
/* Frame index of "switch to the bootloader"; data = device ID, then "BOOT". */
#define BL_IDX_BOOT     0xFFFDu
#define BL_SLOT(n)      (BL_API_ADDR / 2 + (n))   /* function pointers are word addresses */
#define BL_FN(type, n)  ((type)BL_SLOT(n))

#define BL_FRAME_LEN    32u   /* receive buffer */
#define BL_ADV_MAX      17u   /* most manufacturer data per advertisement */
#define BL_OFF_INDEX    12u   /* 2 bytes, little-endian, in a decoded frame */
#define BL_OFF_DATA     14u   /* 16 bytes */

/* 1 if the bootloader in this chip has the table (version 1 or newer). */
static inline uint8_t bl_api_present(void)
{
    uint16_t id = pgm_read_word(BL_API_ADDR + 30);
    return (id >> 8) == 0xB1 && (id & 0xFF) >= 1;
}

/* Configures the nRF24L01+ and starts listening on BLE channel 37 (takes ~105 ms). */
#define bl_nrf24_init       BL_FN(void (*)(void), 0)
/* 1 = buf holds a raw 32 byte packet (any advertiser's; decode it next). */
#define bl_nrf24_receive    BL_FN(uint8_t (*)(uint8_t *buf), 1)
/* Raw transmission on nRF24 channel rf_ch, then back to listening. */
#define bl_nrf24_send       BL_FN(void (*)(uint8_t rf_ch, const uint8_t *data, uint8_t len), 2)
/* Powers the radio down and releases its pins. */
#define bl_nrf24_off        BL_FN(void (*)(void), 3)

/* Advertises len <= BL_ADV_MAX bytes of manufacturer data (company 0xFFFF)
 * once on channels 37, 38 and 39; returns 0 if len is too long. */
#define bl_ble_advertise    BL_FN(uint8_t (*)(const uint8_t *data, uint8_t len), 4)
/* Decodes a received packet in place; 1 = a valid frame from the phone:
 * index at BL_OFF_INDEX, 16 data bytes at BL_OFF_DATA.
 * Never have the phone send index 0 for application data: within 3 s of a
 * reset the bootloader would take it for the start of a firmware upload. */
#define bl_ble_decode_frame BL_FN(uint8_t (*)(uint8_t *buf), 5)

#define bl_ble_crc16_update BL_FN(uint16_t (*)(uint16_t crc, uint8_t byte), 6)
#define bl_ble_crc24        BL_FN(void (*)(const uint8_t *data, uint8_t len, uint8_t *out3), 7)
#define bl_ble_whiten       BL_FN(void (*)(uint8_t *data, uint8_t len, uint8_t channel), 8)
#define bl_ble_reverse_bits BL_FN(void (*)(uint8_t *data, uint8_t len), 9)

/* Encryption (API version 3; check bl_api_version() >= 3). Keys are 4 words in RAM. */
/* Speck64/128 encryption of one block (x, y) in place. */
#define bl_speck_encrypt    BL_FN(void (*)(const uint32_t key[4], uint32_t *x, uint32_t *y), 10)
/* Builds the 16 encrypted bytes of an event (event.h); send them after EVENT_MARK. */
#define bl_event_build      BL_FN(void (*)(const uint32_t key[4], uint32_t counter, uint16_t device, \
                                           uint8_t event, uint8_t vbat, uint16_t arg, \
                                           uint8_t out[EVENT_LEN]), 11)
/* Builds the 16 data bytes of an acknowledgement (what the gateway sends). */
#define bl_ack_build        BL_FN(void (*)(const uint32_t key[4], uint32_t counter, uint16_t device, \
                                           uint8_t flags, uint8_t out[ACK_LEN]), 12)
/* frame = decoded packet. Flags of the acknowledgement of the event with this counter of this
 * device, or -1 if the frame is not one (wrong index, device, counter or key). */
#define bl_ack_check        BL_FN(int16_t (*)(const uint32_t key[4], const uint8_t *frame, \
                                              uint16_t device, uint32_t counter), 13)


/* Version of the API in this chip (1..): 2 added the device ID, 3 the encryption. 0 = no table. */
static inline uint8_t bl_api_version(void)
{
    uint16_t magic = pgm_read_word(BL_API_ADDR + 30);
    return (magic >> 8) == 0xB1 ? magic & 0xFF : 0;
}

/* ID given to this chip when its bootloader was flashed; 0 = bootloader older
 * than API version 2, which has none. */
static inline uint16_t bl_device_id(void)
{
    uint16_t magic = pgm_read_word(BL_API_ADDR + 30);
    if ((magic >> 8) != 0xB1 || (magic & 0xFF) < 2)
        return 0;
    return pgm_read_word(BL_API_ADDR + 28);
}

/* 1 if a decoded frame asks the chip with this ID to switch to the bootloader. */
static inline uint8_t bl_is_boot_command(const uint8_t *frame, uint16_t id)
{
    const uint8_t *data = frame + BL_OFF_DATA;
    return frame[BL_OFF_INDEX] == (BL_IDX_BOOT & 0xFF) &&
           frame[BL_OFF_INDEX + 1] == (BL_IDX_BOOT >> 8) &&
           data[0] == (uint8_t)id && data[1] == (uint8_t)(id >> 8) &&
           data[2] == 'B' && data[3] == 'O' && data[4] == 'O' && data[5] == 'T';
}

/*
 * Restarts into the bootloader and keeps the chip there until a new program has
 * arrived, also across resets and power cycles. To do that it erases the last
 * page below the bootloader, which holds the start address of this application:
 * the application cannot be started again, only replaced.
 */
static inline __attribute__((noreturn)) void bl_enter_bootloader(void)
{
    cli();
    eeprom_busy_wait();
    boot_page_erase(BL_BOOT_START - SPM_PAGESIZE);
    boot_spm_busy_wait();
    wdt_enable(WDTO_15MS);          /* a real reset: all registers start clean */
    for (;;)
        ;
}

#endif
