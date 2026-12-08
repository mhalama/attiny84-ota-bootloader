#ifndef MQTT_H
#define MQTT_H
#include "sensor_msg.h"
void mqtt_init(void);                         // nic nedela, je-li MQTT_URI prazdne
void mqtt_poll(void);                         // (znovu)pripojeni a heartbeat
void mqtt_publish_msg(const sensor_msg_t *m); // JSON do MQTT_TOPIC/<device>
void mqtt_count_frame(void);                  // kazdy ramec s platnym CRC
#endif
