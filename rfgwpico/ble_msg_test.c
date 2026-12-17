// Host test of the BLE log messages. Build and run: make test
#include <stdio.h>
#include <string.h>
#include "ble_msg.h"
#include "keys.h"
#include "event.h"      // ../../bootloaderf24/blink_sleep: the encoder of the chips

static int failures;
#define CHECK(cond) do { if (!(cond)) { printf("FAIL line %d: %s\n", __LINE__, #cond); failures++; } } while (0)

// Advertising data like the ATtiny's: one manufacturer structure, optionally behind Flags.
static uint8_t adv[31];
static uint8_t build(uint16_t company, const uint8_t *payload, uint8_t n, int with_flags) {
    uint8_t len = 0;
    if (with_flags) { adv[len++] = 2; adv[len++] = 0x01; adv[len++] = 0x06; }
    adv[len++] = n + 3;
    adv[len++] = 0xFF;
    adv[len++] = company & 0xFF;
    adv[len++] = company >> 8;
    memcpy(adv + len, payload, n);
    return len + n;
}
static uint8_t message(uint16_t device, const char *text, int with_flags) {
    uint8_t p[17] = { 'L', device & 0xFF, device >> 8 };
    memcpy(p + 3, text, strlen(text));
    return build(0xFFFF, p, 3 + strlen(text), with_flags);
}

int main(void) {
    ble_msg_t m;
    ble_msg_reset();

    uint8_t len = message(0x0100, "wake 7", 0);
    CHECK(ble_msg_decode(adv, len, 1000, &m) == BLE_MSG_OK);
    CHECK(m.device == 0x0100 && strcmp(m.text, "wake 7") == 0);
    // copies of the same message, even after the 32-bit clock wraps
    CHECK(ble_msg_decode(adv, len, 1100, &m) == BLE_MSG_COPY);
    CHECK(ble_msg_decode(adv, len, 2900, &m) == BLE_MSG_COPY);
    CHECK(ble_msg_decode(adv, len, 3100, &m) == BLE_MSG_OK);        // the window has passed
    ble_msg_reset();
    CHECK(ble_msg_decode(adv, len, 0xFFFFFF00u, &m) == BLE_MSG_OK);
    CHECK(ble_msg_decode(adv, len, 0x00000010u, &m) == BLE_MSG_COPY);

    // another text or another device is a new message
    len = message(0x0100, "wake 8", 0);
    CHECK(ble_msg_decode(adv, len, 500, &m) == BLE_MSG_OK);
    len = message(0x0101, "wake 8", 0);
    CHECK(ble_msg_decode(adv, len, 510, &m) == BLE_MSG_OK && m.device == 0x0101);

    // behind a Flags structure, the longest text (14 characters)
    len = message(0x0200, "01234567890123", 1);
    CHECK(ble_msg_decode(adv, len, 600, &m) == BLE_MSG_OK && strlen(m.text) == 14);

    // not ours: ACK of the bootloader, other company, other type, short, IDs of the sensors
    uint8_t ack[2] = { 0xFD, 0xFF };
    len = build(0xFFFF, ack, 2, 0);
    CHECK(ble_msg_decode(adv, len, 700, &m) == BLE_MSG_IGNORE);
    uint8_t other[5] = { 'L', 0, 1, 'x', 'y' };
    len = build(0x004C, other, 5, 0);
    CHECK(ble_msg_decode(adv, len, 700, &m) == BLE_MSG_IGNORE);
    uint8_t unknown[5] = { 'X', 0, 1, 'x', 'y' };
    len = build(0xFFFF, unknown, 5, 0);
    CHECK(ble_msg_decode(adv, len, 700, &m) == BLE_MSG_IGNORE);
    len = message(0x0042, "wake 1", 0);
    CHECK(ble_msg_decode(adv, len, 700, &m) == BLE_MSG_IGNORE);
    len = message(0xFFFF, "wake 1", 0);
    CHECK(ble_msg_decode(adv, len, 700, &m) == BLE_MSG_IGNORE);
    CHECK(ble_msg_decode(adv, 0, 700, &m) == BLE_MSG_IGNORE);

    // a structure longer than the data, and a zero length, must not read past the end
    uint8_t broken[6] = { 20, 0xFF, 0xFF, 0xFF, 'L', 0 };
    CHECK(ble_msg_decode(broken, sizeof broken, 800, &m) == BLE_MSG_IGNORE);
    uint8_t zero[4] = { 0, 0xFF, 0xFF, 0xFF };
    CHECK(ble_msg_decode(zero, sizeof zero, 800, &m) == BLE_MSG_IGNORE);

    // characters that would break the JSON or the terminal
    uint8_t rude[] = { 'L', 0, 1, 'a', '"', '\\', '\n', 0xC3, 'z' };
    len = build(0xFFFF, rude, sizeof rude, 0);
    CHECK(ble_msg_decode(adv, len, 900, &m) == BLE_MSG_OK);
    CHECK(strcmp(m.text, "a????z") == 0);

    // events: encoded by the code of the chip, decoded by the gateway
    ble_msg_reset();
    uint8_t ev[1 + EVENT_LEN];
    ev[0] = 'S';
    event_build(BLE_KEY, 5, 0x0100, EV_TIMER, 130, 7, ev + 1);
    len = build(0xFFFF, ev, sizeof ev, 0);
    CHECK(ble_msg_decode(adv, len, 0, &m) == BLE_MSG_OK);
    CHECK(m.type == 'S' && m.device == 0x0100 && m.counter == 5 && m.event == EV_TIMER);
    CHECK(m.vbat_mv == 2600 && m.arg == 7);
    CHECK(ble_msg_decode(adv, len, 10, &m) == BLE_MSG_COPY);            // the same counter
    event_build(BLE_KEY, 6, 0x0100, EV_TIMER, 130, 8, ev + 1);
    len = build(0xFFFF, ev, sizeof ev, 0);
    CHECK(ble_msg_decode(adv, len, 20, &m) == BLE_MSG_OK && m.arg == 8);
    event_build(BLE_KEY, 5, 0x0100, EV_TIMER, 130, 7, ev + 1);          // recorded earlier
    len = build(0xFFFF, ev, sizeof ev, 0);
    CHECK(ble_msg_decode(adv, len, 30, &m) == BLE_MSG_REPLAY);
    event_build(BLE_KEY, 9, 0x0101, EV_BOOT, 0, 1, ev + 1);             // another chip, no vbat
    len = build(0xFFFF, ev, sizeof ev, 0);
    CHECK(ble_msg_decode(adv, len, 40, &m) == BLE_MSG_OK);
    CHECK(m.device == 0x0101 && m.event == EV_BOOT && m.vbat_mv == 0);

    // the counter wraps: 0xFFFFFFFF -> 0 is newer
    event_build(BLE_KEY, 0xFFFFFFFFu, 0x0300, EV_TIMER, 1, 1, ev + 1);
    len = build(0xFFFF, ev, sizeof ev, 0);
    CHECK(ble_msg_decode(adv, len, 50, &m) == BLE_MSG_OK);
    event_build(BLE_KEY, 0, 0x0300, EV_TIMER, 1, 2, ev + 1);
    len = build(0xFFFF, ev, sizeof ev, 0);
    CHECK(ble_msg_decode(adv, len, 60, &m) == BLE_MSG_OK);

    // any changed bit of the 16 bytes, another key, an ID of a 433 MHz sensor: rejected
    event_build(BLE_KEY, 100, 0x0200, EV_TIMER, 130, 7, ev + 1);
    int accepted = 0;
    for (int byte = 1; byte <= EVENT_LEN; byte++) {
        for (int bit = 0; bit < 8; bit++) {
            ev[byte] ^= 1 << bit;
            len = build(0xFFFF, ev, sizeof ev, 0);
            if (ble_msg_decode(adv, len, 70, &m) != BLE_MSG_BAD_KEY) accepted++;
            ev[byte] ^= 1 << bit;
        }
    }
    CHECK(accepted == 0);
    const uint32_t other_key[4] = { 1, 2, 3, 4 };
    event_build(other_key, 200, 0x0200, EV_TIMER, 130, 7, ev + 1);
    len = build(0xFFFF, ev, sizeof ev, 0);
    CHECK(ble_msg_decode(adv, len, 80, &m) == BLE_MSG_BAD_KEY);
    event_build(BLE_KEY, 300, 0x0042, EV_TIMER, 130, 7, ev + 1);
    len = build(0xFFFF, ev, sizeof ev, 0);
    CHECK(ble_msg_decode(adv, len, 90, &m) == BLE_MSG_BAD_KEY);
    len = build(0xFFFF, ev, 10, 0);                                     // too short
    CHECK(ble_msg_decode(adv, len, 100, &m) == BLE_MSG_IGNORE);

    printf(failures ? "ble_msg: %d FAILED\n" : "ble_msg: OK\n", failures);
    return failures != 0;
}
