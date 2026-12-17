// Experiment: how many of the advertisements of the ATtiny84 (../bootloaderf24,
// blink_sleep) does the Pico W hear while Wi-Fi is up. Prints every one of ours
// and, every STATS_S, the sums. The gateway itself is the "rfgwpico" target.
#include <stdio.h>
#include <string.h>
#include "pico/stdlib.h"
#include "pico/cyw43_arch.h"
#include "btstack.h"

#define STATS_S 60
#define MAGIC   0xFFFF                          // company ID of the manufacturer data
static const uint8_t DEVICE_ADDRESS[6] = { 0xC0, 0xF2, 0x4B, 0x00, 0x00, 0x01 };

static btstack_packet_callback_registration_t hci_registration;
static unsigned reports, ours, unique, lost, bootacks, other;
static int32_t last_wake = -1;                  // from the "wake N" text
static char last_text[24];

// Manufacturer data (company MAGIC) of an advertisement; NULL if there is none.
static const uint8_t *our_data(const uint8_t *adv, uint8_t len, uint8_t *data_len) {
    for (uint8_t i = 0; i + 1 < len; i += adv[i] + 1) {
        uint8_t n = adv[i];
        if (n < 3 || i + n >= len) break;
        if (adv[i + 1] == BLUETOOTH_DATA_TYPE_MANUFACTURER_SPECIFIC_DATA &&
            (adv[i + 2] | adv[i + 3] << 8) == MAGIC) {
            *data_len = n - 3;
            return adv + i + 4;
        }
    }
    return NULL;
}

static void report(const uint8_t *packet) {
    reports++;
    bd_addr_t address;
    gap_event_advertising_report_get_address(packet, address);
    if (memcmp(address, DEVICE_ADDRESS, 6) != 0) return;
    uint8_t len = gap_event_advertising_report_get_data_length(packet), n;
    const uint8_t *data = our_data(gap_event_advertising_report_get_data(packet), len, &n);
    if (!data) { other++; return; }
    ours++;
    int rssi = (int8_t)gap_event_advertising_report_get_rssi(packet);
    if (n == 2) {                               // ACK of the bootloader
        bootacks++;
        printf("ack %02x%02x rssi %d\n", data[1], data[0], rssi);
        return;
    }
    if (n > 3 && data[0] == 'L') {
        char text[24];
        unsigned m = n - 3 < sizeof text - 1 ? n - 3u : sizeof text - 1;
        memcpy(text, data + 3, m);
        text[m] = 0;
        if (strcmp(text, last_text) != 0) {     // the same text = a copy
            unique++;
            strcpy(last_text, text);
            int wake;
            if (sscanf(text, "wake %d", &wake) == 1) {
                if (last_wake >= 0 && wake > last_wake + 1) lost += wake - last_wake - 1;
                last_wake = wake;
            }
        }
        printf("log %04x \"%s\" rssi %d\n", data[1] | data[2] << 8, text, rssi);
        return;
    }
    printf("data len %u rssi %d first %02x\n", n, rssi, n ? data[0] : 0);
}

static void handler(uint8_t type, uint16_t channel, uint8_t *packet, uint16_t size) {
    if (type != HCI_EVENT_PACKET) return;
    switch (hci_event_packet_get_type(packet)) {
    case BTSTACK_EVENT_STATE:
        if (btstack_event_state_get_state(packet) == HCI_STATE_WORKING) {
            printf("ble: scanning\n");
            gap_set_scan_duplicate_filter(false);
            gap_set_scan_params(0, 0x0030, 0x0030, 0);      // passive, 30 ms of 30 ms
            gap_start_scan();
        }
        break;
    case GAP_EVENT_ADVERTISING_REPORT:
        report(packet);
        break;
    }
}

int main(void) {
    stdio_init_all();
    if (cyw43_arch_init()) { printf("cyw43 init failed\n"); return 1; }
    cyw43_arch_enable_sta_mode();
    cyw43_arch_wifi_connect_async(WIFI_SSID, WIFI_PASSWORD,
        sizeof(WIFI_PASSWORD) > 1 ? CYW43_AUTH_WPA2_MIXED_PSK : CYW43_AUTH_OPEN);

    hci_registration.callback = &handler;
    hci_add_event_handler(&hci_registration);
    hci_power_control(HCI_POWER_ON);

    for (;;) {
        sleep_ms(STATS_S * 1000);
        printf("stats: wifi %d, reports %u (other devices), ours %u, unique logs %u, "
               "lost wakes %u, acks %u, last \"%s\"\n",
               cyw43_tcpip_link_status(&cyw43_state, CYW43_ITF_STA), reports, ours, unique,
               lost, bootacks, last_text);
        reports = ours = unique = lost = bootacks = other = 0;
    }
}
