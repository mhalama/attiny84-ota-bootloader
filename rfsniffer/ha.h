#ifndef HA_H
#define HA_H
#include <stdbool.h>
// MQTT discovery for Home Assistant (retained). MQTT_HA_PREFIX "" = disabled.
typedef bool (*ha_publish_t)(const char *topic, const char *payload, int qos, int retain);
void ha_announce(ha_publish_t publish);   // after every (re)connect to the broker
#endif
