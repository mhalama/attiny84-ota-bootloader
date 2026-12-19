/*
 * Bootloader functions called from the application via the jump table at its start.
 *
 * Launch message detection (preamble, START symbol, FF B0 07 53) on PB2, CPU 8 MHz:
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
 * Detection occupies Timer1. Interrupts must not stay disabled for more than a few tens of us.
 * The chip must hold a bootloader with this table, otherwise the calls end badly.
 */
#ifndef BOOTLOADER_API_H
#define BOOTLOADER_API_H

#include <avr/interrupt.h>
#include <stdint.h>

#if F_CPU != 8000000UL
#error "bootloader expects F_CPU = 8 MHz"
#endif

/* byte address, must match BOOTLOADER_START in bootloader.S */
#define BOOT_START_ADDRESS 0x1D00
/* address of a jump table entry in words, as a function pointer expects it */
#define BOOT_ENTRY(n) (BOOT_START_ADDRESS / 2 + (n))

/* detector state in application RAM, the contents belong to the bootloader */
struct boot_ir_state {
    uint8_t data[7];
};

/* zeroes the state, sets PB2 as input and starts Timer1 with its interrupt */
static inline void boot_ir_init(struct boot_ir_state *state)
{
    ((void (*)(struct boot_ir_state *))BOOT_ENTRY(1))(state);
}

/* call from TIM1_COMPA; returns 1 after the launch message is received */
static inline uint8_t boot_ir_sample(struct boot_ir_state *state)
{
    return ((uint8_t (*)(struct boot_ir_state *))BOOT_ENTRY(2))(state);
}

/*
 * Starts the bootloader, does not return. The bootloader stops Timer1 and the watchdog
 * itself, but does not change the PRR register: if the application powers down Timer0,
 * it must enable it before the call (PRR = 0), otherwise the bootloader hangs.
 * Turn off other peripherals with interrupts beforehand: after the upload the new
 * program is entered without a reset.
 */
static inline __attribute__((noreturn)) void boot_start(void)
{
    cli();
    ((void (*)(void))BOOT_ENTRY(0))();
    __builtin_unreachable();
}

#endif
