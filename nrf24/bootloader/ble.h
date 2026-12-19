#ifndef BLE_H
#define BLE_H

#include <stdint.h>

#define BLE_MAGIC        0xFFFFu  /* company ID reserved by Bluetooth SIG for tests */
#define BLE_RX_LEN       32u      /* nRF24 maximum: hdr 2 + AdvA 6 + AD 24 */
#define BLE_ADV_MAX      17u      /* 32 - hdr 2 - AdvA 6 - AD header 4 - CRC 3 */
#define BLE_DATA_LEN     16u
#define BLE_OFF_INDEX    12u
#define BLE_OFF_DATA     14u

#define IDX_FINAL        0xFFFFu  /* last frame / "firmware verified" ACK */
#define IDX_ERROR        0xFFFEu  /* ACK only: verification failed */

uint16_t ble_crc16_update(uint16_t crc, uint8_t byte);   /* CCITT-FALSE, init 0xFFFF */
void ble_crc24(const uint8_t *data, uint8_t len, uint8_t out[3]);
void ble_whiten(uint8_t *data, uint8_t len, uint8_t channel);
void ble_reverse_bits(uint8_t *data, uint8_t len);

/* Turns 32 raw nRF24 bytes (channel 37) into a PDU in place; 1 = valid frame. */
uint8_t ble_decode_frame(uint8_t buf[BLE_RX_LEN]);
/* Builds the raw nRF24 TX bytes of an advertisement carrying len bytes of
 * manufacturer data (len <= BLE_ADV_MAX) for one BLE channel; returns their count. */
uint8_t ble_build_adv(uint8_t out[32], const uint8_t *data, uint8_t len, uint8_t channel);
/* Sends that advertisement once on channels 37, 38 and 39; 0 = len too long. */
uint8_t ble_advertise(const uint8_t *data, uint8_t len);

#endif
