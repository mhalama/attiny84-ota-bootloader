/* Host stand-ins for the AVR registers used by main.c. */
#pragma once
#include <stdint.h>
extern uint8_t MCUSR, TCCR1B;
extern uint16_t TCNT1;
#define _BV(b) (1 << (b))
#define CS10 0
#define CS12 2
