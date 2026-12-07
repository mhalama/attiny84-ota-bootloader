/* TCP server nahrávání přes nRF24L01+ a bootloader (port NRF_TCP_PORT). */
#ifndef FLASHER_H
#define FLASHER_H
#include <stdbool.h>
#include <stdint.h>

bool flasher_start(uint16_t port);
void flasher_step(void);        /* z hlavní smyčky: časový limit příjmu, spuštění nahrávání */
bool flasher_active(void);      /* je připojený klient / probíhá nahrávání */

#endif
