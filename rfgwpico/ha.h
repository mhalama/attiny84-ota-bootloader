#ifndef HA_H
#define HA_H
#include <stdbool.h>
#include <stdint.h>
// MQTT discovery for Home Assistant (retained). MQTT_HA_PREFIX "" = disabled.
typedef bool (*ha_publish_t)(const char *topic, const char *payload, int qos, int retain);
void ha_reset(void);   // announce everything again after (re)connecting to the broker
void ha_announce(ha_publish_t publish, uint8_t device);
// Chips with an ID from 0x0100 (BLE); at most 8 of them.
void ha_announce_ble(ha_publish_t publish, uint16_t device);
#endif
