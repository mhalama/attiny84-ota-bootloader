/* Supply voltage (= battery) measured with the ADC: the internal 1.1 V bandgap against VCC.
 * The bandgap is only +-10 % accurate; to calibrate, set BANDGAP_MV = 1100 * (multimeter /
 * reported voltage). Like ../../rf433/sensor/vbat.c, for 1 MHz. */
#ifndef VBAT_H
#define VBAT_H
#include <stdint.h>
#ifndef BANDGAP_MV
#define BANDGAP_MV 1100UL
#endif
/* VCC in EVENT_VBAT_MV units (1..255) */
uint8_t vbat_read(void);
#endif
