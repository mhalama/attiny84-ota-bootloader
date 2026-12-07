/* Minimální ovladač nRF24L01+ v roli PTX (hardwarové SPI0). */
#ifndef NRF24_H
#define NRF24_H
#include <stdint.h>
#include <stdbool.h>

void nrf_init(void);
void nrf_power_down(void);

/* Pošle jeden paket (1–32 B). Vrací true, když přišel hardwarový ACK.
 * Pokud ACK nesl payload, zkopíruje ho do ack a *ack_n nastaví na jeho délku (jinak 0). */
bool nrf_tx(const uint8_t *pkt, uint8_t n, uint8_t *ack, uint8_t *ack_n);

#endif
