#ifndef FLASH_H
#define FLASH_H

#include <stdint.h>

uint8_t flash_read(uint16_t addr);
uint16_t flash_read_word(uint16_t addr);
void flash_erase_page(uint16_t addr);
/* Programs one erased page. */
void flash_write_page(uint16_t addr, const uint8_t *data);
/* Erases the whole application area, top page first, so that an interrupted
 * erase always leaves a path back into the bootloader. */
void flash_erase_app(void);
void flash_jump_to_app(void) __attribute__((noreturn));

#endif
