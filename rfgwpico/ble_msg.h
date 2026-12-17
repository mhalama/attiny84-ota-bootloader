// Messages of the ATtiny84 applications (../bootloaderf24/blink_sleep), received as BLE
// advertisements. Independent of the hardware. Manufacturer data (company 0xFFFF):
//   'L', device ID (2 B, little-endian), ASCII text             log, not authenticated
//   'S', 16 B Speck64/128 CBC (BLE_KEY from keys.h)             event, see event.h there
// The ATtiny repeats every message, so the copies are recognised and dropped.
#ifndef BLE_MSG_H
#define BLE_MSG_H
#include <stdint.h>

#define BLE_TEXT_MAX    14          // characters the 17 B of manufacturer data leave
#define BLE_MIN_DEVICE  0x0100      // lower IDs belong to the 433 MHz sensors

typedef struct {
    char     type;                  // 'L' log, 'S' event
    uint16_t device;
    char     text[BLE_TEXT_MAX + 1];    // 'L': printable ASCII, without " and \ (JSON safe)
    uint32_t counter;               // 'S': never repeats, even after a reset of the chip
    uint8_t  event;                 // 'S': bit mask, EV_* in event.h
    uint16_t vbat_mv;               // 'S': supply voltage, 0 = unknown
    uint16_t arg;                   // 'S': the wake-up count
} ble_msg_t;
typedef enum {
    BLE_MSG_OK,
    BLE_MSG_COPY,                   // another copy of a message already seen
    BLE_MSG_IGNORE,                 // not ours
    BLE_MSG_BAD_KEY,                // an event that does not decrypt to a valid message
    BLE_MSG_REPLAY                  // a valid event with an older counter than the last
} ble_status_t;

// adv = the advertising data (AD structures) of one report; now_ms = a monotonic clock.
ble_status_t ble_msg_decode(const uint8_t *adv, uint8_t len, uint32_t now_ms, ble_msg_t *m);
void ble_msg_reset(void);

// Acknowledgement of an event, for the chip (format: ../../bootloaderf24/blink_sleep/event.h).
// Fills the advertising data that the bootloader API of the chip accepts as a frame of the
// phone (index 0xFFFC); returns the length, BLE_ACK_ADV_LEN.
#define BLE_ACK_ADV_LEN     24
#define BLE_ACK_STAY_AWAKE  0x01    // flag: the chip stays awake and listens for a while
uint8_t ble_ack_adv(uint16_t device, uint32_t counter, uint8_t flags, uint8_t out[BLE_ACK_ADV_LEN]);
#endif
