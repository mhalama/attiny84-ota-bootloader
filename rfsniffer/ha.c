#include <ctype.h>
#include <stdio.h>
#include "ha.h"

typedef struct {
    const char *key, *name, *topic, *extra;
} entity_t;

// topic is relative to MQTT_TOPIC
static const entity_t entities[] = {
    // every reception is a new state, even with the same code; details in attributes
    { "last", "Last reception", "rx",
      "\"val_tpl\":\"{{ value_json.proto }} {{ value_json.data }}\","
      "\"json_attr_t\":\"" MQTT_TOPIC "/rx\",\"frc_upd\":true" },
    { "count", "Receptions", "heartbeat",
      "\"stat_cla\":\"total_increasing\",\"val_tpl\":\"{{ value_json.rx }}\"" },
    { "rssi", "Wi-Fi signal", "heartbeat",
      "\"dev_cla\":\"signal_strength\",\"unit_of_meas\":\"dBm\","
      "\"stat_cla\":\"measurement\",\"ent_cat\":\"diagnostic\","
      "\"val_tpl\":\"{{ value_json.rssi }}\"" },
};

void ha_announce(ha_publish_t publish) {
    static char topic[96], json[512], id[32];   // static: saves stack
    if (sizeof(MQTT_HA_PREFIX) == 1) return;

    // The device ID in HA is derived from MQTT_TOPIC (allowed characters only)
    snprintf(id, sizeof id, "%s", MQTT_TOPIC);
    for (char *p = id; *p; p++)
        if (!isalnum((unsigned char)*p) && *p != '-') *p = '_';

    for (unsigned i = 0; i < sizeof entities / sizeof entities[0]; i++) {
        const entity_t *e = &entities[i];
        snprintf(topic, sizeof topic, "%s/sensor/%s/%s/config",
                 MQTT_HA_PREFIX, id, e->key);
        int n = snprintf(json, sizeof json,
            "{\"name\":\"%s\",\"uniq_id\":\"%s_%s\","
            "\"stat_t\":\"%s/%s\",\"avty_t\":\"%s/status\",%s,"
            "\"dev\":{\"ids\":[\"%s\"],\"name\":\"%s\","
            "\"mdl\":\"433 MHz sniffer\"}}",
            e->name, id, e->key, MQTT_TOPIC, e->topic, MQTT_TOPIC, e->extra, id, id);
        if (n >= (int)sizeof json || !publish(topic, json, 1, 1))
            printf("mqtt: discovery of %s failed\n", e->key);
    }
}
