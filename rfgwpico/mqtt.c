#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "pico/stdlib.h"
#include "pico/cyw43_arch.h"
#include "pico/unique_id.h"
#include "lwip/apps/mqtt.h"
#include "lwip/dns.h"
#include "ha.h"
#include "liion.h"
#include "mqtt.h"

#define STATUS_TOPIC MQTT_TOPIC "/status"
#define RETRY_MS     5000

static mqtt_client_t *client;
static char host[64];
static uint16_t port = 1883;
static ip_addr_t broker;
static volatile bool resolved, online_pending;
static unsigned rx_count, frame_count;     // new messages / all copies
static unsigned ble_count, ble_frame_count, ble_bad; // the same for the BLE chips; rejected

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
    snprintf(id, sizeof id, "rfgwpico-%s", board);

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
             "{\"uptime\":%lu,\"rssi\":%ld,\"rx\":%u,\"frames\":%u,"
             "\"ble\":%u,\"ble_frames\":%u,\"ble_bad\":%u}",
             (unsigned long)(time_us_64() / 1000000), (long)rssi,
             rx_count, frame_count, ble_count, ble_frame_count, ble_bad);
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
        ha_reset();
        publish(STATUS_TOPIC, "online", 1, 1);
        next_beat = get_absolute_time();
    }
    if (MQTT_HEARTBEAT_S > 0 && time_reached(next_beat)) {
        next_beat = make_timeout_time_ms(MQTT_HEARTBEAT_S * 1000);
        heartbeat();
    }
}

void mqtt_count_frame(void) {
    frame_count++;
}

void mqtt_count_ble_frame(void) {
    ble_frame_count++;
}

void mqtt_count_ble_bad(void) {
    ble_bad++;
}

// 'S' (authenticated event): MQTT_TOPIC/ble/<id>, 'L' (log): MQTT_TOPIC/ble/<id>/log
void mqtt_publish_ble(const ble_msg_t *m, int rssi) {
    ble_count++;
    if (!client || !is_connected()) {
        if (client) printf("mqtt: not connected, message dropped\n");
        return;
    }
    char topic[sizeof(MQTT_TOPIC) + 16], json[128];
    if (m->type == 'L') {
        snprintf(topic, sizeof topic, "%s/ble/%04x/log", MQTT_TOPIC, m->device);
        snprintf(json, sizeof json, "{\"text\":\"%s\",\"rssi\":%d}", m->text, rssi);
    } else {
        ha_announce_ble(publish, m->device);
        char vb[24] = "";
        if (m->vbat_mv)
            snprintf(vb, sizeof vb, ",\"vbat\":%u.%02u", m->vbat_mv / 1000, m->vbat_mv % 1000 / 10);
        snprintf(topic, sizeof topic, "%s/ble/%04x", MQTT_TOPIC, m->device);
        snprintf(json, sizeof json, "{\"counter\":%lu,\"event\":%u,\"wakes\":%u%s,\"rssi\":%d}",
                 (unsigned long)m->counter, m->event, m->arg, vb, rssi);
    }
    printf("mqtt: %s %s\n", topic, json);
    if (!publish(topic, json, 1, 0)) printf("mqtt: publish failed\n");
}

void mqtt_publish_msg(const sensor_msg_t *m) {
    rx_count++;
    if (!client || !is_connected()) {
        if (client) printf("mqtt: not connected, message dropped\n");
        return;
    }
    ha_announce(publish, m->device);

    char topic[sizeof(MQTT_TOPIC) + 8], json[192], th[48] = "", vb[32] = "";
    snprintf(topic, sizeof topic, "%s/%u", MQTT_TOPIC, m->device);
    if (m->status & 0x04)        // ST_TEMP_OK
        snprintf(th, sizeof th, ",\"temp\":%s%d.%d,\"hum\":%u.%u",
                 m->temp < 0 ? "-" : "", abs(m->temp) / 10, abs(m->temp) % 10,
                 m->hum / 10, m->hum % 10);
    if (m->vbat_mv)
        snprintf(vb, sizeof vb, ",\"vbat\":%u.%02u,\"bat\":%u",
                 m->vbat_mv / 1000, m->vbat_mv % 1000 / 10,
                 liion_percent(m->vbat_mv));
    snprintf(json, sizeof json,
             "{\"counter\":%lu,\"event\":%u,\"pir\":%d,\"din\":%d%s%s}",
             (unsigned long)m->counter, m->event,
             !!(m->status & 0x01), !!(m->status & 0x02), th, vb);
    printf("mqtt: %s %s\n", topic, json);
    if (!publish(topic, json, 1, 0)) printf("mqtt: publish failed\n");
}
