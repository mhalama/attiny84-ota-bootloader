#ifndef MQTT_H
#define MQTT_H
#include "detect.h"
void mqtt_init(void);                          // does nothing if MQTT_URI is empty
void mqtt_poll(void);                          // (re)connect and heartbeat
void mqtt_publish_signal(const signal_t *s);   // JSON to MQTT_TOPIC/rx
void mqtt_count_noise(void);                   // every frame rejected as noise
#endif
