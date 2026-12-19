/* DHT22 (AM2302) single-wire driver, bit-banged. Data line on PA3 with an
 * external 4.7-10 k pull-up to VCC. Takes ~5 ms with interrupts disabled. */
#ifndef DHT22_H
#define DHT22_H
#include <stdint.h>
#define DHT_PIN PA3
/* returns 1 on success; temp in 0.1 degC, hum in 0.1 %RH */
uint8_t dht22_read(int16_t *temp, uint16_t *hum);
#endif
