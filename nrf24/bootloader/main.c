/*
 * BLE advertising OTA bootloader for ATtiny84 + nRF24L01+.
 *
 * Virtual boot section: the bootloader lives at BOOT_START (top of flash), the
 * application is a normal image linked at 0. Its reset vector is replaced by
 * "rjmp BOOT_START" and the original target is stored, as another rjmp, in the
 * word just below the bootloader. That word is written only after the whole
 * image has passed its CRC, so an unfinished upload never gets started.
 */
#include <avr/io.h>
#include <avr/wdt.h>

#include "ble.h"
#include "config.h"
#include "flash.h"
#include "nrf24.h"

/* Timer1 runs at F_CPU / 1024 (976 Hz at 1 MHz) */
#define TICKS_MS(ms)     ((uint16_t)((ms) * (F_CPU / 1024UL) / 1000UL))
#define BOOT_WINDOW      TICKS_MS(3000)
/* One ACK on three channels takes about 30 ms at 1 MHz; listen in between. */
#define ACK_PERIOD       TICKS_MS(80)
#define ACK_COPIES       3    /* ~200 ms */
#define ACK_COPIES_FINAL 25   /* ~2 s, then start the application */

#define BLOCKS_PER_PAGE  (PAGE_SIZE / BLE_DATA_LEN)
#define MAX_BLOCKS       ((APP_MAX_SIZE + BLE_DATA_LEN - 1) / BLE_DATA_LEN)
#define RJMP_BOOT        (0xC000u | (BOOT_START / 2 - 1))

static uint8_t packet[BLE_RX_LEN];
static uint8_t page[PAGE_SIZE];
static uint16_t expected;      /* next block; 0 = no upload in progress */
static uint16_t ack_index;
static uint8_t ack_left;
static uint16_t app_vector;    /* original first word of the new image */
static uint16_t first_crc;     /* CRC of block 0, to recognise a repeat */
static uint8_t verified;

static uint16_t get16(const uint8_t *p)
{
    return p[0] | ((uint16_t)p[1] << 8);
}

static void acknowledge(uint16_t index, uint8_t copies)
{
    ack_index = index;
    ack_left = copies;
}

static void send_ack(void)
{
    /* On all three channels, because the phone scans one at a time. */
    ble_advertise((const uint8_t *)&ack_index, 2);   /* little-endian */
}

static void flush_page(uint16_t blocks)
{
    flash_write_page((uint16_t)((blocks - 1) / BLOCKS_PER_PAGE) * PAGE_SIZE, page);
}

static uint8_t finish(uint16_t length, uint16_t crc)
{
    if (length > APP_MAX_SIZE || (length + BLE_DATA_LEN - 1) / BLE_DATA_LEN != expected)
        return 0;

    uint8_t used = expected % BLOCKS_PER_PAGE;
    if (used) {
        for (uint8_t i = used * BLE_DATA_LEN; i < PAGE_SIZE; i++)
            page[i] = 0xFF;
        flush_page(expected);
    }

    uint16_t sum = 0xFFFF;
    for (uint16_t a = 0; a < length; a++) {
        uint8_t b = flash_read(a);
        if (a == 0)
            b = (uint8_t)app_vector;
        else if (a == 1)
            b = app_vector >> 8;
        sum = ble_crc16_update(sum, b);
    }
    if (sum != crc || flash_read_word(0) != RJMP_BOOT)
        return 0;

    /* Re-target the application's rjmp from word 0 to the trampoline word. */
    uint16_t offset = (app_vector & 0x0FFF) + 1 - (TRAMPOLINE_ADDR / 2 + 1);
    uint16_t trampoline = 0xC000 | (offset & 0x0FFF);

    for (uint8_t i = 0; i < PAGE_SIZE; i++)
        page[i] = flash_read(BOOT_START - PAGE_SIZE + i);
    page[PAGE_SIZE - 2] = (uint8_t)trampoline;
    page[PAGE_SIZE - 1] = trampoline >> 8;
    flash_erase_page(BOOT_START - PAGE_SIZE);
    flash_write_page(BOOT_START - PAGE_SIZE, page);
    return flash_read_word(TRAMPOLINE_ADDR) == trampoline;
}

static void handle_frame(void)
{
    uint16_t index = get16(packet + BLE_OFF_INDEX);
    const uint8_t *data = packet + BLE_OFF_DATA;
    uint16_t frame_crc = get16(packet + 30);

    if (index == IDX_FINAL) {
        if (!expected)
            return;
        if (!verified)
            verified = finish(get16(data), get16(data + 2));
        acknowledge(verified ? IDX_FINAL : IDX_ERROR,
                    verified ? ACK_COPIES_FINAL : ACK_COPIES);
        return;
    }

    /* Block 0 (re)starts an upload unless it is a repeat of the one just taken. */
    if (index == 0 && !(expected == 1 && frame_crc == first_crc)) {
        if ((data[1] & 0xF0) != 0xC0)   /* image must start with rjmp */
            return;
        expected = 0;
        verified = 0;
        first_crc = frame_crc;
        app_vector = get16(data);
        flash_erase_app();
    }

    if (index == expected && index < MAX_BLOCKS && !verified) {
        uint8_t *dst = page + (index % BLOCKS_PER_PAGE) * BLE_DATA_LEN;
        for (uint8_t i = 0; i < BLE_DATA_LEN; i++)
            dst[i] = data[i];
        if (index == 0) {
            page[0] = (uint8_t)RJMP_BOOT;
            page[1] = RJMP_BOOT >> 8;
        }
        expected++;
        if (expected % BLOCKS_PER_PAGE == 0)
            flush_page(expected);
    } else if (index + 1 != expected) {
        return;
    }
    acknowledge(index, ACK_COPIES);
}

int main(void)
{
    MCUSR = 0;
    wdt_disable();
    TCCR1B = _BV(CS12) | _BV(CS10);

    expected = 0;
    ack_left = 0;
    verified = 0;
    nrf24_init();

    uint8_t app_present = flash_read_word(TRAMPOLINE_ADDR) != 0xFFFF;
    uint16_t last_ack = 0;
    TCNT1 = 0;

    for (;;) {
        if (nrf24_receive(packet) && ble_decode_frame(packet)) {
            uint8_t idle = !ack_left;
            handle_frame();
            if (idle && ack_left)
                last_ack = TCNT1 - ACK_PERIOD;   /* send at once */
        }

        if (ack_left) {
            if ((uint16_t)(TCNT1 - last_ack) >= ACK_PERIOD) {
                send_ack();
                last_ack = TCNT1;
                ack_left--;
            }
        } else if (verified ||
                   (app_present && !expected && TCNT1 >= BOOT_WINDOW)) {
            break;
        }
    }

    nrf24_off();
    TCCR1B = 0;
    TCNT1 = 0;
    flash_jump_to_app();
}

#ifdef __AVR__
/* Minimal start-up without an interrupt vector table (interrupts stay off). */
__attribute__((naked, used, section(".vectors"))) static void reset_entry(void)
{
    __asm__ volatile(
        "clr __zero_reg__      \n"
        "out __SREG__, __zero_reg__ \n"
        "ldi r28, lo8(%0)      \n"
        "ldi r29, hi8(%0)      \n"
        "out __SP_H__, r29     \n"
        "out __SP_L__, r28     \n"
        :: "i" (RAMEND));
}

__attribute__((naked, used, section(".init9"))) static void reset_to_main(void)
{
    __asm__ volatile("rjmp main");
}
#endif
