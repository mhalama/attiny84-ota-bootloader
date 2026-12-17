#ifndef MQTT_H
#define MQTT_H
#include "ble_msg.h"
#include "sensor_msg.h"
void mqtt_init(void);                         // does nothing if MQTT_URI is empty
void mqtt_poll(void);                         // (re)connect and heartbeat
void mqtt_publish_msg(const sensor_msg_t *m); // JSON to MQTT_TOPIC/<device>
void mqtt_count_frame(void);                  // every frame with a valid CRC
void mqtt_publish_ble(const ble_msg_t *m, int rssi); // JSON to MQTT_TOPIC/ble/<device in hex>[/log]
void mqtt_count_ble_bad(void);                // an event with a wrong key or an old counter
void mqtt_count_ble_frame(void);              // every advertisement of a chip, copies too
#endif
