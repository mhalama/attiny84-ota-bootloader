// BLE scan on the CYW43439 of the Pico W: collects the advertisements of the ATtiny84
// chips (../bootloaderf24). BTstack calls us from the background of the Wi-Fi driver,
// so the callback only copies into a ring; the main loop reads it.
#ifndef BLE_RX_H
#define BLE_RX_H
#include <stdbool.h>
#include <stdint.h>

typedef struct {
    uint8_t len;
    int8_t  rssi;
    uint8_t data[31];           // advertising data
} ble_report_t;

// After cyw43_arch_init().
void ble_rx_init(void);
// Next advertisement from the chips' address; false if there is none.
bool ble_rx_get(ble_report_t *r);
#endif
