#include <ctype.h>
#include <stdbool.h>
#include <stdio.h>
#include <string.h>
#include "ha.h"

// Without a message for longer than this, HA shows the entity as unavailable. The sensor
// sends at least once a minute (temperature measurement).
#define EXPIRE_S 300

typedef struct {
    const char *component, *key, *name, *extra;
} entity_t;

static const entity_t entities[] = {
    { "binary_sensor", "pir", "Motion",
      "\"dev_cla\":\"motion\",\"pl_on\":\"1\",\"pl_off\":\"0\","
      "\"val_tpl\":\"{{ value_json.pir }}\"" },
    { "binary_sensor", "din", "Input",
      "\"pl_on\":\"1\",\"pl_off\":\"0\",\"val_tpl\":\"{{ value_json.din }}\"" },
    // missing field (DHT22 not read) -> "None" = unknown value
    { "sensor", "temp", "Temperature",
      "\"dev_cla\":\"temperature\",\"unit_of_meas\":\"°C\",\"stat_cla\":\"measurement\","
      "\"val_tpl\":\"{{ value_json.temp | default('None') }}\"" },
    { "sensor", "hum", "Humidity",
      "\"dev_cla\":\"humidity\",\"unit_of_meas\":\"%\",\"stat_cla\":\"measurement\","
      "\"val_tpl\":\"{{ value_json.hum | default('None') }}\"" },
    { "sensor", "bat", "Battery",
      "\"dev_cla\":\"battery\",\"unit_of_meas\":\"%\",\"stat_cla\":\"measurement\","
      "\"ent_cat\":\"diagnostic\","
      "\"val_tpl\":\"{{ value_json.bat | default('None') }}\"" },
    { "sensor", "vbat", "Battery voltage",
      "\"dev_cla\":\"voltage\",\"unit_of_meas\":\"V\",\"stat_cla\":\"measurement\","
      "\"ent_cat\":\"diagnostic\","
      "\"val_tpl\":\"{{ value_json.vbat | default('None') }}\"" },
};

// Entities of a BLE chip (events of blink_sleep): state topic MQTT_TOPIC/ble/<id in hex>
static const entity_t ble_entities[] = {
    { "sensor", "vbat", "Battery voltage",
      "\"dev_cla\":\"voltage\",\"unit_of_meas\":\"V\",\"stat_cla\":\"measurement\","
      "\"ent_cat\":\"diagnostic\",\"val_tpl\":\"{{ value_json.vbat | default('None') }}\"" },
    { "sensor", "rssi", "Signal",
      "\"dev_cla\":\"signal_strength\",\"unit_of_meas\":\"dBm\",\"stat_cla\":\"measurement\","
      "\"ent_cat\":\"diagnostic\",\"val_tpl\":\"{{ value_json.rssi }}\"" },
    { "sensor", "wakes", "Wake-ups",
      "\"stat_cla\":\"total_increasing\",\"ent_cat\":\"diagnostic\","
      "\"val_tpl\":\"{{ value_json.wakes }}\"" },
};

// The ATtiny wakes about every 10 s and the gateway hears 96 % of the wake-ups
#define BLE_EXPIRE_S 120

static bool announced[256];
#define BLE_MAX 8
static uint16_t ble_announced[BLE_MAX];
static uint8_t ble_count;

void ha_reset(void) {
    memset(announced, 0, sizeof announced);
    ble_count = 0;
}

// node = the part of the unique IDs after MQTT_TOPIC ("7", "ble_0100"), path = state topic
// after MQTT_TOPIC ("7", "ble/0100"), label = the name of the device in HA
static bool announce(ha_publish_t publish, const entity_t *list, unsigned count,
                     const char *node, const char *path, const char *label, const char *model,
                     int expire) {
    static char topic[96], json[512], id[32];   // static: saves stack
    // The device ID in HA is derived from MQTT_TOPIC (allowed characters only)
    snprintf(id, sizeof id, "%s", MQTT_TOPIC);
    for (char *p = id; *p; p++)
        if (!isalnum((unsigned char)*p) && *p != '-') *p = '_';

    bool ok = true;
    for (unsigned i = 0; i < count; i++) {
        const entity_t *e = &list[i];
        snprintf(topic, sizeof topic, "%s/%s/%s_%s/%s/config",
                 MQTT_HA_PREFIX, e->component, id, node, e->key);
        int n = snprintf(json, sizeof json,
            "{\"name\":\"%s\",\"uniq_id\":\"%s_%s_%s\","
            "\"stat_t\":\"%s/%s\",\"avty_t\":\"%s/status\",\"exp_aft\":%d,%s,"
            "\"dev\":{\"ids\":[\"%s_%s\"],\"name\":\"%s (%s)\","
            "\"mdl\":\"%s\"}}",
            e->name, id, node, e->key, MQTT_TOPIC, path, MQTT_TOPIC, expire,
            e->extra, id, node, label, id, model);
        if (n >= (int)sizeof json || !publish(topic, json, 1, 1))
            ok = false;
    }
    return ok;
}

void ha_announce(ha_publish_t publish, uint8_t device) {
    if (sizeof(MQTT_HA_PREFIX) == 1 || announced[device]) return;
    char node[8], label[24];
    snprintf(node, sizeof node, "%u", device);
    snprintf(label, sizeof label, "RF sensor %u", device);
    // on error retry with the next message
    announced[device] = announce(publish, entities, sizeof entities / sizeof entities[0],
                                 node, node, label, "ATtiny84 433 MHz", EXPIRE_S);
}

void ha_announce_ble(ha_publish_t publish, uint16_t device) {
    if (sizeof(MQTT_HA_PREFIX) == 1) return;
    for (uint8_t i = 0; i < ble_count; i++)
        if (ble_announced[i] == device) return;
    if (ble_count == BLE_MAX) return;           // more chips than the table holds
    char node[16], path[16], label[24];
    snprintf(node, sizeof node, "ble_%04x", device);
    snprintf(path, sizeof path, "ble/%04x", device);
    snprintf(label, sizeof label, "BLE chip %04x", device);
    if (announce(publish, ble_entities, sizeof ble_entities / sizeof ble_entities[0],
                 node, path, label, "ATtiny84 BLE", BLE_EXPIRE_S))
        ble_announced[ble_count++] = device;
}
