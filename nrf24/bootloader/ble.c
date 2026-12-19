#include "ble.h"
#include "config.h"
#include "nrf24.h"

uint16_t ble_crc16_update(uint16_t crc, uint8_t byte)
{
    crc ^= (uint16_t)byte << 8;
    for (uint8_t i = 0; i < 8; i++)
        crc = (crc & 0x8000) ? (uint16_t)((crc << 1) ^ 0x1021) : (uint16_t)(crc << 1);
    return crc;
}

/* Poly x^24+x^10+x^9+x^6+x^4+x^3+x+1, init 0x555555, bit-reflected form. */
void ble_crc24(const uint8_t *data, uint8_t len, uint8_t out[3])
{
    __uint24 crc = 0xAAAAAA;
    while (len--) {
        uint8_t byte = *data++;
        for (uint8_t i = 0; i < 8; i++, byte >>= 1) {
            uint8_t fb = ((uint8_t)crc ^ byte) & 1;
            crc >>= 1;
            if (fb)
                crc ^= 0xDA6000;
        }
    }
    out[0] = (uint8_t)crc;
    out[1] = (uint8_t)(crc >> 8);
    out[2] = (uint8_t)(crc >> 16);
}

/* LFSR x^7+x^4+1; seed = 0x40 | channel (0x65 for channel 37). */
void ble_whiten(uint8_t *data, uint8_t len, uint8_t channel)
{
    uint8_t lfsr = 0x40 | channel;
    while (len--) {
        for (uint8_t mask = 1; mask; mask <<= 1) {
            if (lfsr & 1) {
                lfsr ^= 0x88;
                *data ^= mask;
            }
            lfsr >>= 1;
        }
        data++;
    }
}

/* BLE sends LSB first, the nRF24 MSB first. */
void ble_reverse_bits(uint8_t *data, uint8_t len)
{
    while (len--) {
        uint8_t in = *data, out = 0;
        for (uint8_t i = 0; i < 8; i++, in >>= 1)
            out = (uint8_t)(out << 1) | (in & 1);
        *data++ = out;
    }
}

uint8_t ble_decode_frame(uint8_t buf[BLE_RX_LEN])
{
    /* Decoding takes milliseconds at 1 MHz, so drop foreign advertisements by
     * their length first: 0x33 is "PDU length 30" as received on channel 37. */
    if (buf[1] != 0x33)
        return 0;

    ble_reverse_bits(buf, BLE_RX_LEN);
    ble_whiten(buf, BLE_RX_LEN, 37);

    /* one AD structure of length 23, type 0xFF, magic */
    if (buf[8] != 23 || buf[9] != 0xFF ||
        buf[10] != (uint8_t)BLE_MAGIC || buf[11] != (uint8_t)(BLE_MAGIC >> 8))
        return 0;

    uint16_t crc = 0xFFFF;
    for (uint8_t i = 10; i < 30; i++)
        crc = ble_crc16_update(crc, buf[i]);
    return buf[30] == (uint8_t)crc && buf[31] == (uint8_t)(crc >> 8);
}

uint8_t ble_build_adv(uint8_t out[32], const uint8_t *data, uint8_t len, uint8_t channel)
{
    /* Stored byte by byte: the application may call this, so no .data tables. */
    static const uint8_t mac[6] = DEVICE_MAC;
    uint8_t *p = out;

    *p++ = 0x42;                     /* ADV_NONCONN_IND, random address */
    *p++ = 10 + len;
    for (uint8_t i = 0; i < 6; i++)
        *p++ = mac[i];
    *p++ = 3 + len;
    *p++ = 0xFF;
    *p++ = (uint8_t)BLE_MAGIC;
    *p++ = (uint8_t)(BLE_MAGIC >> 8);
    for (uint8_t i = 0; i < len; i++)
        *p++ = data[i];

    uint8_t total = 12 + len;        /* PDU without CRC */
    ble_crc24(out, total, p);
    total += 3;
    ble_whiten(out, total, channel);
    ble_reverse_bits(out, total);
    return total;
}

uint8_t ble_advertise(const uint8_t *data, uint8_t len)
{
    uint8_t out[32];

    if (len > BLE_ADV_MAX)
        return 0;
    for (uint8_t channel = 37; channel <= 39; channel++) {
        uint8_t total = ble_build_adv(out, data, len, channel);
        /* RF_CH for 2402, 2426 and 2480 MHz */
        nrf24_send(channel == 37 ? 2 : channel == 38 ? 26 : 80, out, total);
    }
    return 1;
}
