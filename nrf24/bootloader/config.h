#ifndef CONFIG_H
#define CONFIG_H

#include <stdint.h>

/* Flash layout (bytes). Must match BOOT_START in the Makefile. */
#ifndef BOOT_START
#define BOOT_START      0x1380u
#endif
#define PAGE_SIZE       64u
#define TRAMPOLINE_ADDR (BOOT_START - 2u)   /* rjmp to the application */
#define APP_MAX_SIZE    TRAMPOLINE_ADDR     /* 4990 B */

/* nRF24L01+ on PORTA. PA4/PA5/PA6 (ISP) and PB3 (RESET) are left free. */
#define PIN_CE    0   /* PA0 */
#define PIN_CSN   1   /* PA1 */
#define PIN_SCK   2   /* PA2 */
#define PIN_MOSI  3   /* PA3 */
#define PIN_MISO  7   /* PA7 */

/* Static random BLE address C0:F2:4B:00:00:01, sent LSB first. */
#define DEVICE_MAC { 0x01, 0x00, 0x00, 0x4B, 0xF2, 0xC0 }

#endif
