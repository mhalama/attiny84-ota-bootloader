#ifndef MQTT_H
#define MQTT_H
#include "sensor_msg.h"
void mqtt_init(void);                         // does nothing if MQTT_URI is empty
void mqtt_poll(void);                         // (re)connect and heartbeat
void mqtt_publish_msg(const sensor_msg_t *m); // JSON to MQTT_TOPIC/<device>
void mqtt_count_frame(void);                  // every frame with a valid CRC
#endif
