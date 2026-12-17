// 433 MHz -> MQTT gateway: Pico W + SRX887, for the transmitter see ../pohyb
#include <stdio.h>
#include "pico/stdlib.h"
#include "pico/multicore.h"
#include "pico/cyw43_arch.h"
#include "hardware/watchdog.h"
#include "ask_rx.h"
#include "ble_msg.h"
#include "ble_rx.h"
#include "ble_tx.h"
#include "mqtt.h"
#include "sensor_msg.h"

#ifndef RX433_PIN
#define RX433_PIN 15            // GP15 (pin 20): DATA output of the SRX887
#endif
#define LED_MS 100              // LED blink for every new message

// Core 1 only samples (8x per bit), Wi-Fi and lwIP run on core 0, so they do not
// disturb the sampling.
static void __no_inline_not_in_flash_func(core1_main)(void) {
    uint64_t t = time_us_64() * 2;                   // in half microseconds
    for (;;) {
        t += 125;                                    // 62.5 us
        while (time_us_64() * 2 < t) tight_loop_contents();
        ask_rx_sample(gpio_get(RX433_PIN));
    }
}

static void wifi_connect(void) {
    printf("wifi: connecting to %s\n", WIFI_SSID);
    cyw43_arch_wifi_connect_async(WIFI_SSID, WIFI_PASSWORD,
        sizeof(WIFI_PASSWORD) > 1 ? CYW43_AUTH_WPA2_MIXED_PSK : CYW43_AUTH_OPEN);
}

static void wifi_poll(void) {
    static absolute_time_t since;       // last attempt
    static bool up;
    int st = cyw43_tcpip_link_status(&cyw43_state, CYW43_ITF_STA);
    if (st == CYW43_LINK_UP) {
        if (!up) printf("wifi: IP %s\n", ip4addr_ntoa(netif_ip4_addr(netif_default)));
        up = true;
        since = get_absolute_time();
        return;
    }
    if (up) printf("wifi: disconnected\n");
    up = false;
    // error/disconnected: retry after 10 s; give a connection in progress 30 s
    int64_t limit_us = st <= CYW43_LINK_DOWN ? 10000000 : 30000000;
    if (absolute_time_diff_us(since, get_absolute_time()) > limit_us) {
        since = get_absolute_time();
        wifi_connect();
    }
}

int main(void) {
    stdio_init_all();

    gpio_init(RX433_PIN);
    gpio_set_dir(RX433_PIN, GPIO_IN);
    gpio_disable_pulls(RX433_PIN);
    sensor_msg_reset();
    ask_rx_init();
    multicore_launch_core1(core1_main);

    if (cyw43_arch_init()) {
        printf("cyw43 init failed\n");
        sleep_ms(5000);
        watchdog_reboot(0, 0, 0);
        for (;;) tight_loop_contents();
    }
    cyw43_arch_enable_sta_mode();
    wifi_connect();
    mqtt_init();
    ble_msg_reset();
    ble_rx_init();
    watchdog_enable(8000, true);

    absolute_time_t led_off = get_absolute_time();
    for (;;) {
        watchdog_update();
        wifi_poll();

        ask_frame_t f;
        while (ask_rx_get(&f)) {
            sensor_msg_t m;
            mqtt_count_frame();
            switch (sensor_msg_decode(f.data, f.len, &m)) {
            case MSG_OK:
                printf("433: dev %u #%lu ev 0x%02x status 0x%02x\n", m.device,
                       (unsigned long)m.counter, m.event, m.status);
                cyw43_arch_gpio_put(CYW43_WL_GPIO_LED_PIN, 1);
                led_off = make_timeout_time_ms(LED_MS);
                mqtt_publish_msg(&m);
                break;
            case MSG_REPLAY:  break;            // another copy of the same packet
            case MSG_BAD_KEY: printf("433: frame with CRC OK, but wrong key\n"); break;
            case MSG_BAD_LEN: printf("433: unknown length %u\n", f.len); break;
            }
        }
        ble_report_t b;
        while (ble_rx_get(&b)) {
            ble_msg_t m;
            mqtt_count_ble_frame();
            switch (ble_msg_decode(b.data, b.len, to_ms_since_boot(get_absolute_time()), &m)) {
            case BLE_MSG_OK:
                if (m.type == 'S')
                    printf("ble: dev %04x #%lu ev 0x%02x wakes %u rssi %d\n", m.device,
                           (unsigned long)m.counter, m.event, m.arg, b.rssi);
                else
                    printf("ble: dev %04x \"%s\" rssi %d\n", m.device, m.text, b.rssi);
                cyw43_arch_gpio_put(CYW43_WL_GPIO_LED_PIN, 1);
                led_off = make_timeout_time_ms(LED_MS);
                mqtt_publish_ble(&m, b.rssi);
                if (m.type == 'S') ble_tx_ack(m.device, m.counter);
                break;
            case BLE_MSG_BAD_KEY: mqtt_count_ble_bad(); printf("ble: event with a wrong key\n"); break;
            case BLE_MSG_REPLAY:  mqtt_count_ble_bad(); printf("ble: event with an old counter\n"); break;
            case BLE_MSG_COPY:                  // the chip did not hear the acknowledgement
                if (m.type == 'S') ble_tx_ack(m.device, m.counter);
                break;
            case BLE_MSG_IGNORE:  break;
            }
        }
        if (time_reached(led_off)) {
            cyw43_arch_gpio_put(CYW43_WL_GPIO_LED_PIN, 0);
            led_off = at_the_end_of_time;
        }

        mqtt_poll();
        sleep_ms(10);
    }
}
