#ifndef NRF24_H
#define NRF24_H

#include <stdint.h>

void nrf24_init(void);                  /* configure and start listening on channel 37 */
uint8_t nrf24_receive(uint8_t buf[32]); /* 1 = a payload was read */
/* Sends one packet on nRF channel rf_ch and returns to listening on channel 37. */
void nrf24_send(uint8_t rf_ch, const uint8_t *data, uint8_t len);
void nrf24_off(void);                   /* power down, release pins */

#endif
