#include <ctype.h>
#include <stdbool.h>
#include <stdio.h>
#include <string.h>
#include "ha.h"

// Bez zpravy dele nez tohle ukaze HA entitu jako nedostupnou. Senzor posila
// nejmene jednou za minutu (mereni teploty).
#define EXPIRE_S 300

typedef struct {
    const char *component, *key, *name, *extra;
} entity_t;

static const entity_t entities[] = {
    { "binary_sensor", "pir", "Pohyb",
      "\"dev_cla\":\"motion\",\"pl_on\":\"1\",\"pl_off\":\"0\","
      "\"val_tpl\":\"{{ value_json.pir }}\"" },
    { "binary_sensor", "din", "Vstup",
      "\"pl_on\":\"1\",\"pl_off\":\"0\",\"val_tpl\":\"{{ value_json.din }}\"" },
    // chybejici pole (DHT22 neprecteno) -> "None" = neznama hodnota
    { "sensor", "temp", "Teplota",
      "\"dev_cla\":\"temperature\",\"unit_of_meas\":\"°C\",\"stat_cla\":\"measurement\","
      "\"val_tpl\":\"{{ value_json.temp | default('None') }}\"" },
    { "sensor", "hum", "Vlhkost",
      "\"dev_cla\":\"humidity\",\"unit_of_meas\":\"%\",\"stat_cla\":\"measurement\","
      "\"val_tpl\":\"{{ value_json.hum | default('None') }}\"" },
    { "sensor", "bat", "Baterie",
      "\"dev_cla\":\"battery\",\"unit_of_meas\":\"%\",\"stat_cla\":\"measurement\","
      "\"ent_cat\":\"diagnostic\","
      "\"val_tpl\":\"{{ value_json.bat | default('None') }}\"" },
    { "sensor", "vbat", "Napětí baterie",
      "\"dev_cla\":\"voltage\",\"unit_of_meas\":\"V\",\"stat_cla\":\"measurement\","
      "\"ent_cat\":\"diagnostic\","
      "\"val_tpl\":\"{{ value_json.vbat | default('None') }}\"" },
};

static bool announced[256];

void ha_reset(void) {
    memset(announced, 0, sizeof announced);
}

void ha_announce(ha_publish_t publish, uint8_t device) {
    static char topic[96], json[512], id[32];   // static: setri zasobnik
    if (sizeof(MQTT_HA_PREFIX) == 1 || announced[device]) return;

    // ID zarizeni v HA se odvozuje z MQTT_TOPIC (jen povolene znaky)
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
            "\"dev\":{\"ids\":[\"%s_%u\"],\"name\":\"RF senzor %u (%s)\","
            "\"mdl\":\"ATtiny84 433 MHz\"}}",
            e->name, id, device, e->key, MQTT_TOPIC, device, MQTT_TOPIC, EXPIRE_S,
            e->extra, id, device, device, id);
        if (n >= (int)sizeof json || !publish(topic, json, 1, 1))
            ok = false;
    }
    announced[device] = ok;     // pri chybe zkusit s dalsi zpravou
}
