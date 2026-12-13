// 433 MHz sniffer: Pico W + SRX887. Prints every transmission found on the air to the
// USB console and sends it to MQTT.
#include <stdio.h>
#include "pico/stdlib.h"
#include "pico/multicore.h"
#include "pico/cyw43_arch.h"
#include "hardware/watchdog.h"
#include "ask_rx.h"
#include "detect.h"
#include "mqtt.h"

#ifndef RX433_PIN
#define RX433_PIN 15            // GP15 (pin 20): DATA output of the SRX887
#endif
#define LED_MS 100              // LED blink for every event

// Core 1 only watches the data pin, Wi-Fi and lwIP run on core 0, so they do not
// disturb the timing.
static void __no_inline_not_in_flash_func(core1_main)(void) {
    uint64_t next = time_us_64() * 2;                // in half microseconds
    for (;;) {
        uint64_t now = time_us_64();
        bool level = gpio_get(RX433_PIN);
        pulse_sample(level, (uint32_t)now);
        if (now * 2 >= next) {                       // RadioHead: every 62.5 us
            next += 125;
            ask_rx_sample(level);
        }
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

static void print_hex(const uint8_t *d, int n) {
    for (int i = 0; i < n; i++) printf("%02X", d[i]);
}

static void print_event(const signal_t *s) {
    printf("433: [%lu s] %s", (unsigned long)(time_us_64() / 1000000),
           detect_proto_name(s->proto));
    switch (s->proto) {
    case SIG_PWM:
    case SIG_PPM:
        printf(" %u bit 0x", s->bits);
        print_hex(s->data, s->len);
        printf(" x%u, pulses %u/%u us, gap %lu us\n", s->repeats, s->short_us,
               s->long_us, (unsigned long)s->gap_us);
        break;
    case SIG_RADIOHEAD:
        printf(" x%u", s->repeats);
        if (s->len >= 4) {
            printf(", to %u from %u id %u flags 0x%02X, %u bytes: ",
                   s->data[0], s->data[1], s->data[2], s->data[3], s->len - 4);
            print_hex(s->data + 4, s->len - 4);
        }
        printf("\n");
        break;
    case SIG_RAW:
        printf(" %u pulses x%u, %u..%u us, gap %lu us\n     +-us:", s->pulses,
               s->repeats, s->short_us, s->long_us, (unsigned long)s->gap_us);
        for (int i = 0; i < s->pulses && i < RAW_TIMINGS; i++)
            printf(" %u", s->timings[i]);
        printf("%s\n", s->pulses > RAW_TIMINGS ? " ..." : "");
        break;
    }
}

static absolute_time_t led_off;

static void report(const signal_t *s) {
    print_event(s);
    mqtt_publish_signal(s);
    cyw43_arch_gpio_put(CYW43_WL_GPIO_LED_PIN, 1);
    led_off = make_timeout_time_ms(LED_MS);
}

static void found(const signal_t *s) {
    static signal_t done;
    if (detect_add(s, to_ms_since_boot(get_absolute_time()), &done)) report(&done);
}

int main(void) {
    stdio_init_all();

    gpio_init(RX433_PIN);
    gpio_set_dir(RX433_PIN, GPIO_IN);
    gpio_disable_pulls(RX433_PIN);
    pulse_init();
    ask_rx_init();
    detect_reset();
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
    watchdog_enable(8000, true);

    led_off = at_the_end_of_time;
    for (;;) {
        watchdog_update();
        wifi_poll();

        static signal_t s, done;
        static pulse_frame_t p;
        ask_frame_t a;
        // RadioHead first: it hides the unknown signal made of the same pulses
        while (ask_rx_get(&a)) {
            detect_radiohead(a.data, a.len, &s);
            found(&s);
        }
        while (pulse_get(&p)) {
            if (detect_analyze(&p, &s)) found(&s);
            else mqtt_count_noise();
        }
        if (detect_flush(to_ms_since_boot(get_absolute_time()), &done)) report(&done);
        if (time_reached(led_off)) {
            cyw43_arch_gpio_put(CYW43_WL_GPIO_LED_PIN, 0);
            led_off = at_the_end_of_time;
        }

        mqtt_poll();
        sleep_ms(2);
    }
}
