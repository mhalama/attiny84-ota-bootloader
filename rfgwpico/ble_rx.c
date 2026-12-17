#include <stdio.h>
#include <string.h>
#include "pico/stdlib.h"
#include "btstack.h"
#include "ble_rx.h"

// The bootloader advertises from this address, the same for every chip
static const uint8_t CHIP_ADDRESS[6] = { 0xC0, 0xF2, 0x4B, 0x00, 0x00, 0x01 };
#define RING 16                 // power of two

static btstack_packet_callback_registration_t registration;
static ble_report_t ring[RING];
static volatile uint8_t head, tail;

static void handler(uint8_t type, uint16_t channel, uint8_t *packet, uint16_t size) {
    if (type != HCI_EVENT_PACKET) return;
    switch (hci_event_packet_get_type(packet)) {
    case BTSTACK_EVENT_STATE:
        if (btstack_event_state_get_state(packet) == HCI_STATE_WORKING) {
            printf("ble: scanning\n");
            gap_set_scan_duplicate_filter(false);       // the copies are the point
            gap_set_scan_params(0, 0x0030, 0x0030, 0);  // passive, 30 ms of every 30 ms
            gap_start_scan();
        }
        break;
    case GAP_EVENT_ADVERTISING_REPORT: {
        bd_addr_t address;
        gap_event_advertising_report_get_address(packet, address);
        uint8_t len = gap_event_advertising_report_get_data_length(packet);
        if (memcmp(address, CHIP_ADDRESS, 6) != 0 || len > sizeof ring[0].data) break;
        uint8_t next = (head + 1) & (RING - 1);
        if (next == tail) break;                        // ring full, drop
        ble_report_t *r = &ring[head];
        r->len = len;
        r->rssi = (int8_t)gap_event_advertising_report_get_rssi(packet);
        memcpy(r->data, gap_event_advertising_report_get_data(packet), len);
        __sync_synchronize();
        head = next;
        break;
    }
    }
}

void ble_rx_init(void) {
    registration.callback = &handler;
    hci_add_event_handler(&registration);
    hci_power_control(HCI_POWER_ON);
}

bool ble_rx_get(ble_report_t *r) {
    if (tail == head) return false;
    *r = ring[tail];
    __sync_synchronize();
    tail = (tail + 1) & (RING - 1);
    return true;
}
