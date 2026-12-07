/* Klient rádiového protokolu bootloaderu ATtiny84 (viz attiny/README.md). */
#ifndef BLPROTO_H
#define BLPROTO_H
#include <stdint.h>

enum {
    BLP_OK = 0,
    BLP_E_NOENTER = 1,   /* bootloader neodpovídá (ENTER bez ACK) */
    BLP_E_LINK    = 2,   /* rádiové spojení se přerušilo uprostřed přenosu */
    BLP_E_TARGET  = 3,   /* bootloader vrátil chybu, detail = jeho kód výsledku */
    BLP_E_IMAGE   = 4,   /* obraz se nevejde / nezačíná rjmp */
};

typedef struct { uint8_t code, detail; } blp_result_t;

/* Obraz je binární, od adresy 0 (jako ho dává avr-objcopy -O binary).
 * poll() se volá při čekání (obsluha sítě), progress(pct) po každé stránce. */
blp_result_t blp_upload(const uint8_t *img, uint32_t size,
                        void (*poll)(void), void (*progress)(uint8_t pct));

#endif
