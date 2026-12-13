// Dekodovani sifrovane zpravy senzoru (nezavisle na hardwaru).
// Format: ../pohyb/proto.h (2x Speck64/128 v rezimu CBC).
#ifndef SENSOR_MSG_H
#define SENSOR_MSG_H
#include <stdbool.h>
#include <stdint.h>

typedef struct {
    uint8_t  device, event, status;   // event/status: bitove masky z proto.h
    uint32_t counter;
    int16_t  temp;                    // 0,1 degC
    uint16_t hum;                     // 0,1 %RH
    uint16_t vbat_mv;                 // napajeni senzoru, 0 = neposila
} sensor_msg_t;
typedef enum { MSG_OK, MSG_BAD_LEN, MSG_BAD_KEY, MSG_REPLAY } msg_status_t;

// data = to,from,id,flags,16 bajtu payloadu. Drzi stav proti replay.
msg_status_t sensor_msg_decode(const uint8_t *data, uint8_t len, sensor_msg_t *m);
void sensor_msg_reset(void);
#endif
