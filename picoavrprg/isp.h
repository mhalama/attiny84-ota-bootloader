// AVR ISP (Serial Programming) - nizkourovnove rozhrani k cilovemu cipu.
#ifndef ISP_H
#define ISP_H

#include <stdbool.h>
#include <stdint.h>

// Nastavi SPI a necha vsechny piny k cili ve vysoke impedanci.
void isp_init(void);

// Podrzi cil v resetu a posle Programming Enable (az 5 pokusu).
// Vraci false, kdyz cil neodpovi; piny jsou pak opet uvolnene.
bool isp_enter(void);

// Uvolni RESET i SPI piny, cil se rozbehne.
void isp_leave(void);

// Posle ctyrbajtovou ISP instrukci a vrati bajt prijaty behem ctvrteho.
uint8_t isp_cmd(uint8_t a, uint8_t b, uint8_t c, uint8_t d);

// Pocka min_ms a pak, dokud cil hlasi zaneprazdneni (nejdele dalsich 50 ms).
void isp_wait_ready(unsigned min_ms);

#endif
