#pragma once
#include <stdint.h>
void boot_page_erase(uint16_t addr);
void boot_page_fill(uint16_t addr, uint16_t word);
void boot_page_write(uint16_t addr);
#define boot_spm_busy_wait() ((void)0)
