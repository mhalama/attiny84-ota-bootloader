/*
 * Funkce bootloaderu volane z aplikace pres tabulku skoku na jeho zacatku.
 *
 * Detekce zavadece (preambule, START symbol, FF B0 07 53) na PB2, CPU 8 MHz:
 *
 *     static struct boot_ir_state ir;
 *
 *     ISR(TIM1_COMPA_vect)
 *     {
 *         if (boot_ir_sample(&ir))
 *             boot_start();
 *     }
 *
 *     boot_ir_init(&ir);
 *     sei();
 *
 * Detekce zabira Timer1. Preruseni nesmi byt zakazana dele nez par desitek us.
 * Na cipu musi byt bootloader s touto tabulkou, jinak volani skonci spatne.
 */
#ifndef BOOTLOADER_API_H
#define BOOTLOADER_API_H

#include <avr/interrupt.h>
#include <stdint.h>

#if F_CPU != 8000000UL
#error "bootloader pocita s F_CPU = 8 MHz"
#endif

/* bajtova adresa, musi odpovidat BOOTLOADER_START v bootloader.S */
#define BOOT_START_ADDRESS 0x1D00
/* adresa polozky tabulky skoku ve slovech, jak ji chce ukazatel na funkci */
#define BOOT_ENTRY(n) (BOOT_START_ADDRESS / 2 + (n))

/* stav detektoru v RAM aplikace, obsah patri bootloaderu */
struct boot_ir_state {
    uint8_t data[7];
};

/* vynuluje stav, nastavi PB2 jako vstup a spusti Timer1 s prerusenim */
static inline void boot_ir_init(struct boot_ir_state *state)
{
    ((void (*)(struct boot_ir_state *))BOOT_ENTRY(1))(state);
}

/* volat z TIM1_COMPA; vraci 1 po prijeti zavadece */
static inline uint8_t boot_ir_sample(struct boot_ir_state *state)
{
    return ((uint8_t (*)(struct boot_ir_state *))BOOT_ENTRY(2))(state);
}

/*
 * Spusti bootloader, nevraci se. Bootloader sam zastavi Timer1 a watchdog,
 * registr PRR ale nemeni: pokud aplikace vypina Timer0, musi ho pred volanim
 * zapnout (PRR = 0), jinak bootloader uvazne.
 * Ostatni periferie s prerusenim vypnete predem: po nahrani se do noveho
 * programu skace bez resetu.
 */
static inline __attribute__((noreturn)) void boot_start(void)
{
    cli();
    ((void (*)(void))BOOT_ENTRY(0))();
    __builtin_unreachable();
}

#endif
