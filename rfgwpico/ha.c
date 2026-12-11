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

static bool announced[256];

void ha_reset(void) {
    memset(announced, 0, sizeof announced);
}

void ha_announce(ha_publish_t publish, uint8_t device) {
    static char topic[96], json[512], id[32];   // static: saves stack
    if (sizeof(MQTT_HA_PREFIX) == 1 || announced[device]) return;

    // The device ID in HA is derived from MQTT_TOPIC (allowed characters only)
    snprintf(id, sizeof id, "%s", MQTT_TOPIC);
    for (char *p = id; *p; p++)
        if (!isalnum((unsigned char)*p) && *p != '-') *p = '_';

    bool ok = true;
    for (unsigned i = 0; i < sizeof entities / sizeof entities[0]; i++) {
        const entity_t *e = &entities[i];
        snprintf(topic, sizeof topic, "%s/%s/%s_%u/%s/config",
                 MQTT_HA_PREFIX, e->component, id, device, e->key);
        int n = snprintf(json, sizeof json,
            "{\"name\":\"%s\",\"uniq_id\":\"%s_%u_%s\","
            "\"stat_t\":\"%s/%u\",\"avty_t\":\"%s/status\",\"exp_aft\":%d,%s,"
            "\"dev\":{\"ids\":[\"%s_%u\"],\"name\":\"RF sensor %u (%s)\","
            "\"mdl\":\"ATtiny84 433 MHz\"}}",
            e->name, id, device, e->key, MQTT_TOPIC, device, MQTT_TOPIC, EXPIRE_S,
            e->extra, id, device, device, id);
        if (n >= (int)sizeof json || !publish(topic, json, 1, 1))
            ok = false;
    }
    announced[device] = ok;     // on error retry with the next message
}
