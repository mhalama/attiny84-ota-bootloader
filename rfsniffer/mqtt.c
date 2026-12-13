#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "pico/stdlib.h"
#include "pico/cyw43_arch.h"
#include "pico/unique_id.h"
#include "lwip/apps/mqtt.h"
#include "lwip/dns.h"
#include "ha.h"
#include "mqtt.h"

#define STATUS_TOPIC MQTT_TOPIC "/status"
#define RETRY_MS     5000

static mqtt_client_t *client;
static char host[64];
static uint16_t port = 1883;
static ip_addr_t broker;
static volatile bool resolved, online_pending;
static unsigned rx_count, noise_count;     // reported events / rejected frames

// mqtt://host[:port]
static bool parse_uri(const char *uri) {
    if (strncmp(uri, "mqtt://", 7) != 0) return false;
    uri += 7;
    size_t n = strcspn(uri, ":/");
    if (n == 0 || n >= sizeof host) return false;
    memcpy(host, uri, n);
    host[n] = 0;
    if (uri[n] == ':') port = (uint16_t)atoi(uri + n + 1);
    return port != 0;
}

static bool publish(const char *topic, const char *payload, int qos, int retain) {
    cyw43_arch_lwip_begin();
    err_t err = mqtt_publish(client, topic, payload, strlen(payload), qos, retain,
                             NULL, NULL);
    cyw43_arch_lwip_end();
    return err == ERR_OK;
}

static void connection_cb(mqtt_client_t *c, void *arg, mqtt_connection_status_t st) {
    if (st == MQTT_CONNECT_ACCEPTED) {
        printf("mqtt: connected\n");
        online_pending = true;
    } else {
        printf("mqtt: disconnected (%d)\n", st);
    }
}

static void dns_cb(const char *name, const ip_addr_t *addr, void *arg) {
    if (addr) {
        broker = *addr;
        resolved = true;
    }
}

void mqtt_init(void) {
    if (sizeof(MQTT_URI) == 1 || !parse_uri(MQTT_URI)) {
        printf("mqtt: MQTT_URI is not set or is invalid, MQTT disabled\n");
        return;
    }
    cyw43_arch_lwip_begin();
    client = mqtt_client_new();
    cyw43_arch_lwip_end();
    if (!client) printf("mqtt: out of memory (MEM_SIZE), MQTT disabled\n");
}

static bool is_connected(void) {
    cyw43_arch_lwip_begin();
    bool c = mqtt_client_is_connected(client);
    cyw43_arch_lwip_end();
    return c;
}

static void try_connect(void) {
    static char id[40];
    char board[2 * PICO_UNIQUE_BOARD_ID_SIZE_BYTES + 1];
    pico_get_unique_board_id_string(board, sizeof board);
    snprintf(id, sizeof id, "sniffer-%s", board);

    const struct mqtt_connect_client_info_t info = {
        .client_id = id,
        .client_user = sizeof(MQTT_USER) > 1 ? MQTT_USER : NULL,
        .client_pass = sizeof(MQTT_PASSWORD) > 1 ? MQTT_PASSWORD : NULL,
        .keep_alive = 30,
        .will_topic = STATUS_TOPIC,
        .will_msg = "offline",
        .will_qos = 1,
        .will_retain = 1,
    };

    cyw43_arch_lwip_begin();
    if (!resolved) {
        err_t e = dns_gethostbyname(host, &broker, dns_cb, NULL);
        resolved = e == ERR_OK;
    }
    if (resolved) {
        // ERR_ISCONN = the previous attempt is still running
        err_t e = mqtt_client_connect(client, &broker, port, connection_cb,
                                      NULL, &info);
        if (e != ERR_OK && e != ERR_ISCONN) printf("mqtt: connect err %d\n", e);
    }
    cyw43_arch_lwip_end();
}

static void heartbeat(void) {
    int32_t rssi = 0;
    if (cyw43_wifi_get_rssi(&cyw43_state, &rssi) != 0) rssi = 0;
    char json[128];
    snprintf(json, sizeof json,
             "{\"uptime\":%lu,\"rssi\":%ld,\"rx\":%u,\"noise\":%u}",
             (unsigned long)(time_us_64() / 1000000), (long)rssi,
             rx_count, noise_count);
    // also restores the retained status in case the broker lost it
    publish(STATUS_TOPIC, "online", 1, 1);
    publish(MQTT_TOPIC "/heartbeat", json, 0, 0);
}

void mqtt_poll(void) {
    static absolute_time_t next_try, next_beat;
    if (!client) return;

    if (!is_connected()) {
        if (cyw43_tcpip_link_status(&cyw43_state, CYW43_ITF_STA) == CYW43_LINK_UP &&
            time_reached(next_try)) {
            next_try = make_timeout_time_ms(RETRY_MS);
            try_connect();
        }
        return;
    }
    if (online_pending) {
        online_pending = false;
        publish(STATUS_TOPIC, "online", 1, 1);
        ha_announce(publish);
        next_beat = get_absolute_time();
    }
    if (MQTT_HEARTBEAT_S > 0 && time_reached(next_beat)) {
        next_beat = make_timeout_time_ms(MQTT_HEARTBEAT_S * 1000);
        heartbeat();
    }
}

void mqtt_count_noise(void) {
    noise_count++;
}

// appends printf-formatted text, silently truncates
static void add(char *buf, size_t size, size_t *n, const char *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    if (*n < size) *n += vsnprintf(buf + *n, size - *n, fmt, ap);
    va_end(ap);
}

static void add_hex(char *buf, size_t size, size_t *n, const uint8_t *d, int len) {
    for (int i = 0; i < len; i++) add(buf, size, n, "%02X", d[i]);
}

static void to_json(const signal_t *s, char *j, size_t size) {
    size_t n = 0;
    add(j, size, &n, "{\"proto\":\"%s\",\"repeats\":%u",
        detect_proto_name(s->proto), s->repeats);
    switch (s->proto) {
    case SIG_PWM:
    case SIG_PPM:
        add(j, size, &n, ",\"bits\":%u,\"data\":\"", s->bits);
        add_hex(j, size, &n, s->data, s->len);
        add(j, size, &n, "\",\"short_us\":%u,\"long_us\":%u,\"gap_us\":%lu",
            s->short_us, s->long_us, (unsigned long)s->gap_us);
        break;
    case SIG_RADIOHEAD: {
        int skip = 0;
        if (s->len >= 4) {
            add(j, size, &n, ",\"to\":%u,\"from\":%u,\"id\":%u,\"flags\":%u",
                s->data[0], s->data[1], s->data[2], s->data[3]);
            skip = 4;
        }
        add(j, size, &n, ",\"data\":\"");
        add_hex(j, size, &n, s->data + skip, s->len - skip);
        add(j, size, &n, "\"");
        break;
    }
    case SIG_RAW:
        add(j, size, &n, ",\"data\":\"\",\"pulses\":%u,\"short_us\":%u,\"long_us\":%u,"
            "\"gap_us\":%lu,\"timings\":[", s->pulses, s->short_us, s->long_us,
            (unsigned long)s->gap_us);
        for (int i = 0; i < s->pulses && i < RAW_TIMINGS; i++)
            add(j, size, &n, "%s%u", i ? "," : "", s->timings[i]);
        add(j, size, &n, "]");
        break;
    }
    add(j, size, &n, "}");
}

void mqtt_publish_signal(const signal_t *s) {
    static char json[640];      // static: saves stack
    rx_count++;
    if (!client) return;
    if (!is_connected()) {
        printf("mqtt: not connected, message dropped\n");
        return;
    }
    to_json(s, json, sizeof json);
    if (!publish(MQTT_TOPIC "/rx", json, 1, 0)) printf("mqtt: publish failed\n");
}
