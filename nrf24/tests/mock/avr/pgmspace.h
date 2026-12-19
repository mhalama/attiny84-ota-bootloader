#pragma once
#include <stdint.h>
extern uint8_t mock_flash[8192];
#define pgm_read_byte(a) (mock_flash[(uint16_t)(a)])
#define pgm_read_word(a) ((uint16_t)(mock_flash[(uint16_t)(a)] | mock_flash[(uint16_t)(a) + 1] << 8))
