/* Sensor node: ATtiny84 @ 8 MHz.
 *   PA7 PIR, PA2 digital input (pull-up, e.g. contact to GND), PA3 DHT22,
 *   PB0 STX882 data, PB1 LED, PB2 IR receiver (used by the bootloader).
 * Sleeps in power-down. Wakes on: change of PIR or digital input (pin change,
 * debounced) and every ~60 s (watchdog, temperature). Each report carries the
 * state of all inputs plus temperature/humidity and battery voltage,
 * Speck64/128 encrypted.
 * Activity on the IR receiver also wakes the node: it listens for a while for
 * the launch message and, if it comes, jumps to the bootloader. */
#include <avr/io.h>
#include <avr/interrupt.h>
#include <avr/sleep.h>
#include <avr/wdt.h>
#include <avr/eeprom.h>
#include <avr/pgmspace.h>
#include "ask_tx.h"
#include <util/delay.h>
#include "bootloader_api.h"
#include "dht22.h"
#include "proto.h"
#include "vbat.h"

#define PIR_PIN        PA7          /* PCINT7 (port A) */
#define DIN_PIN        PA2          /* PCINT2, internal pull-up */
#define IR_PIN         PB2          /* PCINT10, fixed by the bootloader */

// 1 - hallway, 2 - living room, 3 - DEV
#define DEVICE_ID      0x05         /* unique device ID (same on the receiver) */

#define RX_ADDR        0xFF         /* RH broadcast */
#define REPEATS        4            /* same counter -> receiver dedups */
#define CTR_STEP       64           /* EEPROM write once per 64 events */
#define DEBOUNCE_MS    50           /* input must be stable this long */
#define WDT_TICK_S     4            /* watchdog period (WDP3) */
#define MEASURE_S      60           /* temperature period (WDT osc. is +-10 %) */
#define MEASURE_TICKS  (MEASURE_S / WDT_TICK_S)
#define DHT_SETTLE_MS  1500         /* DHT22 needs ~1 s after power-up */
#define IR_LISTEN_MS   400          /* covers the 3 repeated launch messages */

/* Program description for IRSendHex: the flash image is searched for the "APPINFO1"
 * marker, followed by the name and version, both ASCII padded with zeros (and also
 * terminated by them). The digit in the marker is the version of this format. */
struct app_info {
    char magic[8];              /* without a terminating zero */
    char name[16];              /* at most 15 characters */
    char version[8];            /* at most 7 characters */
};

/* No "static", and "used": the program does not read the structure, so both the compiler
 * and the linker (--gc-sections) would drop it. The linker keeps it thanks to the
 * -Wl,--undefined=app_info switch in the Makefile, so it needs a global symbol. */
const struct app_info app_info PROGMEM __attribute__((used)) = {
    .magic = "APPINFO1",
    .name = "RF433Sensor",
    .version = "1.0",
};

/* !!! replace with your own random key (same on the receiver) */
static const uint32_t key[4] PROGMEM = {
    0x03020100UL, 0x0b0a0908UL, 0x13121110UL, 0x1b1a1918UL
};

static uint32_t EEMEM ee_ceiling;
static uint32_t counter, ceiling;

static volatile uint8_t ticks;      /* watchdog ticks since last measurement */
static int16_t  temp;
static uint16_t hum;
static uint8_t  temp_ok;

static volatile uint8_t ir_activity;    /* IR receiver pin has changed */
static struct boot_ir_state ir;

EMPTY_INTERRUPT(PCINT0_vect)        /* port A: PIR, digital input */
ISR(PCINT1_vect) { ir_activity = 1; }   /* port B: IR receiver */
ISR(WDT_vect) { ticks++; }

/* The bootloader is entered without a reset and the new program is started
 * without one too, so undo what could break either of them. The bootloader
 * itself stops the watchdog and Timer1. */
static void __attribute__((noreturn)) enter_bootloader(void)
{
    cli();
    GIMSK = 0;                          /* pin change interrupts off */
    PCMSK0 = 0;
    PCMSK1 = 0;
    PRR = 0;                            /* bootloader needs Timer0 */
    boot_start();
}

ISR(TIM1_COMPA_vect)                    /* runs only inside ir_listen() */
{
    if (boot_ir_sample(&ir))
        enter_bootloader();
}

/* After IR activity wait for the launch message. Does nothing otherwise.
 * Uses Timer1, so it must not run during ask_send(). */
static void ir_listen(void)
{
    uint16_t ms;

    if (!ir_activity)
        return;

    PRR &= ~_BV(PRTIM1);
    boot_ir_init(&ir);
    sei();
    for (ms = 0; ms < IR_LISTEN_MS; ms++)
        _delay_ms(1);                   /* longer in fact: sampling ISR */

    TIMSK1 = 0;                         /* nothing came, Timer1 off again */
    TCCR1B = 0;
    PRR |= _BV(PRTIM1);
    ir_activity = 0;
}

static void sleep_now(void)         /* call with interrupts disabled */
{
    set_sleep_mode(SLEEP_MODE_PWR_DOWN);
    sleep_enable();
#ifdef sleep_bod_disable
    sleep_bod_disable();
#endif
    sei();                          /* the next instruction still runs */
    sleep_cpu();
    sleep_disable();
}

/* raw inputs in ST_* bit positions */
static uint8_t read_inputs(void)
{
    return ((PINA >> PIR_PIN) & 1 ? ST_PIR : 0)
         | ((PINA >> DIN_PIN) & 1 ? ST_DIN : 0);
}

/* wait until inputs are unchanged for DEBOUNCE_MS (max ~1 s) */
static uint8_t read_inputs_debounced(void)
{
    uint8_t cur = read_inputs(), stable = 0;
    uint16_t guard = 1000;

    while (stable < DEBOUNCE_MS && guard--) {
        uint8_t n;
        _delay_ms(1);
        n = read_inputs();
        if (n == cur) stable++;
        else { cur = n; stable = 0; }
    }
    return cur;
}

static void measure(void)
{
    temp_ok = dht22_read(&temp, &hum);
    if (!temp_ok) { /* keep last values, flagged invalid */ }
}

static void report(uint8_t event, uint8_t inputs)
{
    uint8_t pkt[PROTO_LEN], k, status = inputs | (temp_ok ? ST_TEMP_OK : 0);
    uint32_t kw[4];

    if (counter >= ceiling) {                   /* persist high-water mark */
        ceiling += CTR_STEP;
        eeprom_update_dword(&ee_ceiling, ceiling);
    }
    for (k = 0; k < 4; k++) kw[k] = pgm_read_dword(&key[k]);
    proto_build(kw, counter, DEVICE_ID, event, status, temp, hum,
                vbat_read(), pkt);

    for (k = 0; k < REPEATS; k++) {
        ask_send(RX_ADDR, DEVICE_ID, (uint8_t)counter, 0, pkt, sizeof pkt);
        ir_listen();                    /* do not miss the launch message */
    }
    counter++;
}

int main(void)
{
    uint8_t reported;

    MCUSR = 0;
    wdt_disable();

    /* power: pull-ups everywhere except PIR and IR receiver (they drive
     * their own pins) */
    DDRA  = 0;  PORTA = (uint8_t)~_BV(PIR_PIN);
    DDRB  = 0;  PORTB = (uint8_t)~_BV(IR_PIN);
    ask_init();
    ADCSRA = 0;
    ACSR   = _BV(ACD);
    PRR    = _BV(PRADC) | _BV(PRUSI) | _BV(PRTIM0) | _BV(PRTIM1);

    /* Counter never repeats, even after battery change/reset: on boot jump to
     * the stored ceiling and move the ceiling forward. */
    counter = eeprom_read_dword(&ee_ceiling);
    if (counter == 0xFFFFFFFFUL) counter = 0;
    ceiling = counter + CTR_STEP;
    eeprom_update_dword(&ee_ceiling, ceiling);

    _delay_ms(DHT_SETTLE_MS);
    measure();
    reported = read_inputs_debounced();
    report(EV_BOOT, reported);

    /* wake sources: pin change on PIR + digital input, watchdog tick */
    PCMSK0 = _BV(DIN_PIN) | _BV(PIR_PIN);       /* PCINT2, PCINT7 */
    PCMSK1 = _BV(IR_PIN);                       /* PCINT10 */
    GIFR   = _BV(PCIF0) | _BV(PCIF1);
    GIMSK  = _BV(PCIE0) | _BV(PCIE1);
    wdt_reset();
    WDTCSR = _BV(WDCE) | _BV(WDE);
    WDTCSR = _BV(WDIE) | _BV(WDP3);             /* 4 s, interrupt only */
    ticks = 0;

    for (;;) {
        uint8_t in, event = 0, t;

        cli();
        if (read_inputs() == reported && ticks < MEASURE_TICKS && !ir_activity)
            sleep_now();
        else
            sei();

        ir_listen();

        in = read_inputs();
        if (in != reported) {
            in = read_inputs_debounced();
            if ((in ^ reported) & ST_PIR) event |= EV_PIR;
            if ((in ^ reported) & ST_DIN) event |= EV_DIN;
        }

        cli(); t = ticks; sei();
        if (t >= MEASURE_TICKS) {
            cli(); ticks = 0; sei();
            measure();
            event |= EV_TIMER;
        }

        if (event) {
            report(event, in);
            reported = in;
        }
    }
}
