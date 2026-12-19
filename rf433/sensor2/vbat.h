/* Supply voltage (= battery) measured with the ADC: internal 1.1 V bandgap
 * against VCC, no external parts. The bandgap is only +-10 % accurate; to
 * calibrate, set BANDGAP_MV = 1100 * (multimeter / reported voltage). */
#ifndef VBAT_H
#define VBAT_H
#include <stdint.h>
#ifndef BANDGAP_MV
#define BANDGAP_MV 1100UL
#endif
/* returns VCC in PROTO_VBAT_MV units (1..255) */
uint8_t vbat_read(void);
#endif
