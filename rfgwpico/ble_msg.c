#include <stdbool.h>
#include <string.h>
#include "ble_msg.h"
#include "speck.h"
#include "keys.h"

#define MAGIC          0xFFFF           // company ID of our manufacturer data
#define AD_MANUFACTURER 0xFF
#define LOG_HEADER     3                // 'L' and the device ID
#define EVENT_LEN      16
#define EVENT_MAGIC    0xB1E5A55AUL
#define EVENT_VBAT_MV  20
#define ACK_INDEX      0xFFFC
#define ACK_MAGIC      0xA5C0DE1BUL
#define COPY_WINDOW_MS 2000
#define RECENT         8

static struct {                         // recent logs, to drop their copies
    char     text[BLE_TEXT_MAX + 1];
    uint16_t device;
    uint32_t at;
    bool     used;
} recent[RECENT];
static uint8_t next_recent;

static struct {                         // last counter of every chip
    uint16_t device;
    uint32_t counter;
    bool     used;
} seen[RECENT];
static uint8_t next_seen;

void ble_msg_reset(void) {
    memset(recent, 0, sizeof recent);
    memset(seen, 0, sizeof seen);
    next_recent = next_seen = 0;
}

static uint32_t le32(const uint8_t *p) {
    return p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24;
}

static ble_status_t decode_log(const uint8_t *d, uint8_t n, uint32_t now_ms, ble_msg_t *m) {
    if (n <= LOG_HEADER) return BLE_MSG_IGNORE;     // two bytes are an ACK of the bootloader
    m->type = 'L';
    m->device = d[1] | d[2] << 8;
    if (m->device < BLE_MIN_DEVICE || m->device == 0xFFFF) return BLE_MSG_IGNORE;
    uint8_t count = n - LOG_HEADER < BLE_TEXT_MAX ? n - LOG_HEADER : BLE_TEXT_MAX;
    for (uint8_t i = 0; i < count; i++) {
        char c = (char)d[LOG_HEADER + i];
        m->text[i] = (c < ' ' || c > '~' || c == '"' || c == '\\') ? '?' : c;
    }
    m->text[count] = 0;

    for (uint8_t i = 0; i < RECENT; i++) {
        if (recent[i].used && recent[i].device == m->device &&
            strcmp(recent[i].text, m->text) == 0 &&
            now_ms - recent[i].at <= COPY_WINDOW_MS) {
            return BLE_MSG_COPY;
        }
    }
    strcpy(recent[next_recent].text, m->text);
    recent[next_recent].device = m->device;
    recent[next_recent].at = now_ms;
    recent[next_recent].used = true;
    next_recent = (next_recent + 1) % RECENT;
    return BLE_MSG_OK;
}

static ble_status_t decode_event(const uint8_t *d, uint8_t n, ble_msg_t *m) {
    if (n != 1 + EVENT_LEN) return BLE_MSG_IGNORE;
    d++;
    uint32_t c1x = le32(d), c1y = le32(d + 4), c2x = le32(d + 8), c2y = le32(d + 12);
    uint32_t x1 = c1x, y1 = c1y, x2 = c2x, y2 = c2y;
    speck_decrypt(BLE_KEY, &x1, &y1);
    speck_decrypt(BLE_KEY, &x2, &y2);
    x2 ^= c1x; y2 ^= c1y;                           // CBC
    if (y2 != (EVENT_MAGIC ^ x1 ^ y1) || x2 >> 16 != 0) return BLE_MSG_BAD_KEY;

    uint16_t device = y1 & 0xFFFF;
    if (device < BLE_MIN_DEVICE || device == 0xFFFF) return BLE_MSG_BAD_KEY;
    m->type = 'S';
    m->text[0] = 0;
    m->device = device;
    m->counter = x1;
    m->event = (y1 >> 16) & 0xFF;
    m->vbat_mv = (y1 >> 24) * EVENT_VBAT_MV;
    m->arg = x2 & 0xFFFF;

    for (uint8_t i = 0; i < RECENT; i++) {
        if (seen[i].used && seen[i].device == device) {
            if (x1 == seen[i].counter) return BLE_MSG_COPY;
            if ((int32_t)(x1 - seen[i].counter) < 0) return BLE_MSG_REPLAY;
            seen[i].counter = x1;
            return BLE_MSG_OK;
        }
    }
    seen[next_seen].device = device;
    seen[next_seen].counter = x1;
    seen[next_seen].used = true;
    next_seen = (next_seen + 1) % RECENT;
    return BLE_MSG_OK;
}

ble_status_t ble_msg_decode(const uint8_t *adv, uint8_t len, uint32_t now_ms, ble_msg_t *m) {
    const uint8_t *d = NULL;
    uint8_t n = 0;
    for (uint8_t i = 0; i < len && adv[i] != 0; i += adv[i] + 1) {
        uint8_t l = adv[i];
        if (i + l >= len) break;                    // structure runs past the data
        if (l >= 3 && adv[i + 1] == AD_MANUFACTURER &&
            (adv[i + 2] | adv[i + 3] << 8) == MAGIC) {
            d = adv + i + 4;
            n = l - 3;
            break;
        }
    }
    if (!d || n == 0) return BLE_MSG_IGNORE;
    if (d[0] == 'L') return decode_log(d, n, now_ms, m);
    if (d[0] == 'S') return decode_event(d, n, m);
    return BLE_MSG_IGNORE;
}

static uint16_t crc16_ccitt(const uint8_t *p, uint8_t n) {      // init 0xFFFF, as the phone's frames
    uint16_t crc = 0xFFFF;
    while (n--) {
        crc ^= (uint16_t)*p++ << 8;
        for (uint8_t i = 0; i < 8; i++) crc = crc & 0x8000 ? (crc << 1) ^ 0x1021 : crc << 1;
    }
    return crc;
}

static void put32(uint8_t *p, uint32_t v) {
    for (uint8_t i = 0; i < 4; i++) p[i] = v >> (8 * i);
}

uint8_t ble_ack_adv(uint16_t device, uint32_t counter, uint8_t flags, uint8_t out[BLE_ACK_ADV_LEN]) {
    uint32_t x1 = counter, y1 = device | (uint32_t)flags << 16;
    uint32_t x2 = ACK_MAGIC, y2 = x1 ^ y1;
    speck_encrypt(BLE_KEY, &x1, &y1);
    x2 ^= x1; y2 ^= y1;                             // CBC
    speck_encrypt(BLE_KEY, &x2, &y2);

    // one manufacturer structure of 23 B: company 0xFFFF, index, 16 B of data, CRC16
    out[0] = 23;
    out[1] = AD_MANUFACTURER;
    out[2] = out[3] = MAGIC & 0xFF;
    out[4] = ACK_INDEX & 0xFF;
    out[5] = ACK_INDEX >> 8;
    uint8_t *d = out + 6;
    d[0] = device;
    d[1] = device >> 8;
    d[2] = flags;
    d[3] = 0;
    put32(d + 4, counter);
    put32(d + 8, x2);
    put32(d + 12, y2);
    uint16_t crc = crc16_ccitt(out + 2, 20);        // company, index and data
    out[22] = crc;
    out[23] = crc >> 8;
    return BLE_ACK_ADV_LEN;
}
