// Brana 433 MHz -> MQTT: Pico W + SRX887, vysilac viz ../pohyb
#include <stdio.h>
#include "pico/stdlib.h"
#include "pico/multicore.h"
#include "pico/cyw43_arch.h"
#include "hardware/watchdog.h"
#include "ask_rx.h"
#include "mqtt.h"
#include "sensor_msg.h"

#ifndef RX433_PIN
#define RX433_PIN 15            // GP15 (pin 20): DATA vystup SRX887
#endif
#define LED_MS 100              // bliknuti LED za kazdou novou zpravu

// Jadro 1 jen vzorkuje (8x za bit), Wi-Fi a lwIP bezi na jadre 0, takze
// vzorkovani nerusi.
static void __no_inline_not_in_flash_func(core1_main)(void) {
    uint64_t t = time_us_64() * 2;                   // v polovinach us
    for (;;) {
        t += 125;                                    // 62,5 us
        while (time_us_64() * 2 < t) tight_loop_contents();
        ask_rx_sample(gpio_get(RX433_PIN));
    }
}

static void wifi_connect(void) {
    printf("wifi: pripojuji k %s\n", WIFI_SSID);
    cyw43_arch_wifi_connect_async(WIFI_SSID, WIFI_PASSWORD,
        sizeof(WIFI_PASSWORD) > 1 ? CYW43_AUTH_WPA2_MIXED_PSK : CYW43_AUTH_OPEN);
}

static void wifi_poll(void) {
    static absolute_time_t since;       // posledni pokus
    static bool up;
    int st = cyw43_tcpip_link_status(&cyw43_state, CYW43_ITF_STA);
    if (st == CYW43_LINK_UP) {
        if (!up) printf("wifi: IP %s\n", ip4addr_ntoa(netif_ip4_addr(netif_default)));
        up = true;
        since = get_absolute_time();
        return;
    }
    if (up) printf("wifi: odpojeno\n");
    up = false;
    // chyba/odpojeno: znovu po 10 s; rozdelane pripojovani nechat 30 s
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
        printf("cyw43 init selhal\n");
        sleep_ms(5000);
        watchdog_reboot(0, 0, 0);
        for (;;) tight_loop_contents();
    }
    cyw43_arch_enable_sta_mode();
    wifi_connect();
    mqtt_init();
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
                printf("433: dev %u #%lu ev 0x%02x stav 0x%02x\n", m.device,
                       (unsigned long)m.counter, m.event, m.status);
                cyw43_arch_gpio_put(CYW43_WL_GPIO_LED_PIN, 1);
                led_off = make_timeout_time_ms(LED_MS);
                mqtt_publish_msg(&m);
                break;
            case MSG_REPLAY:  break;            // dalsi kopie stejneho paketu
            case MSG_BAD_KEY: printf("433: ramec s CRC OK, ale spatny klic\n"); break;
            case MSG_BAD_LEN: printf("433: neznama delka %u\n", f.len); break;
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
