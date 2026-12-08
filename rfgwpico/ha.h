#ifndef HA_H
#define HA_H
#include <stdbool.h>
#include <stdint.h>
// MQTT discovery pro Home Assistant (retained). MQTT_HA_PREFIX "" = vypnuto.
typedef bool (*ha_publish_t)(const char *topic, const char *payload, int qos, int retain);
void ha_reset(void);   // po (znovu)pripojeni k brokeru oznamit vse znovu
void ha_announce(ha_publish_t publish, uint8_t device);
#endif
