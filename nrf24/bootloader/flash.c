#include <avr/boot.h>
#include <avr/pgmspace.h>

#include "config.h"
#include "flash.h"

uint8_t flash_read(uint16_t addr)
{
    return pgm_read_byte(addr);
}

uint16_t flash_read_word(uint16_t addr)
{
    return pgm_read_word(addr);
}

void flash_erase_page(uint16_t addr)
{
    boot_page_erase(addr);
    boot_spm_busy_wait();
}

void flash_write_page(uint16_t addr, const uint8_t *data)
{
    for (uint8_t i = 0; i < PAGE_SIZE; i += 2)
        boot_page_fill(addr + i, data[i] | ((uint16_t)data[i + 1] << 8));
    boot_page_write(addr);
    boot_spm_busy_wait();
}

void flash_erase_app(void)
{
    uint16_t addr = BOOT_START;
    do {
        addr -= PAGE_SIZE;
        flash_erase_page(addr);
    } while (addr);
}

#ifdef __AVR__
void flash_jump_to_app(void)
{
    ((void (*)(void))(TRAMPOLINE_ADDR / 2))();
    __builtin_unreachable();
}
#endif
