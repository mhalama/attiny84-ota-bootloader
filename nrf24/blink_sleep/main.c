/*
 * Test application like blink/, but the chip sleeps most of the time: every
 * SLEEP_S seconds it wakes, flashes the LED (with resistor, between PB0 and
 * GND) and listens for the "switch to the bootloader" command.
 * On every wake-up it also sends two messages:
 *  - an authenticated event (Speck, see event.h) for the rfgwpico gateway: wake count and
 *    supply voltage. It is repeated, with listening after each transmission, until the
 *    gateway acknowledges it (ACK_INDEX, see event.h) or MAX_TX transmissions are used up.
 *    After the acknowledgement the chip listens ACK_LISTEN_MS more (the command from the
 *    phone) and goes to sleep. With the flag ACK_STAY_AWAKE in the acknowledgement it keeps
 *    listening for STAY_AWAKE_MS first.
 *  - a plain log message "wake N aK" for the phone (switch "Device log" in IRSendHex);
 *    K = how many transmissions of the event the previous wake-up needed, 0 = no
 *    acknowledgement.
 */
#include <avr/eeprom.h>
#include <avr/interrupt.h>
#include <avr/io.h>
#include <avr/pgmspace.h>
#include <avr/sleep.h>
#include <avr/wdt.h>
#include <stdlib.h>
#include <string.h>
#include <util/delay.h>

#include "bootloader_api.h"
#include "keys.h"
#include "vbat.h"

/* Program description for IRSendHex (its program database): the flash image is searched for the
 * "APPINFO1" marker, followed by the name and the version, both ASCII padded with zeros. */
struct app_info {
    char magic[8];              /* without a terminating zero */
    char name[16];              /* at most 15 characters */
    char version[8];            /* at most 7 characters */
};

/* "used": the program does not read the structure, the compiler would otherwise drop it */
static const struct app_info app_info PROGMEM __attribute__((used)) = {
    .magic = "APPINFO1",
    .name = "nrf24 sleep",
    .version = "1.0",
};

/* Watchdog má jen pevné periody; 8 s je nejdelší. Telefon čeká na odpověď 12 s
 * (BOOT_WAIT_MS v aplikaci), delší spánek by s ním příkaz minul. */
#define SLEEP_S   8
#define SLEEP_WDP (_BV(WDP3) | _BV(WDP0))   /* 8 s */
#define FLASH_MS  20
/* Jedno vysílání (3 kanály) trvá asi 30 ms; po něm rádio GAP_MS poslouchá, jestli
 * nepřišlo potvrzení nebo příkaz. Příjemce nezachytí každou kopii, proto se událost
 * opakuje, nejvýš MAX_TX vysíláním dohromady (s logy). Bez brány je čip vzhůru
 * zhruba MAX_TX * (30 + GAP_MS) ms. */
#define MAX_TX        6
#define GAP_MS        50
#define LOG_COPIES    1       /* log pro telefon (jen ladění), po 1. vysílání události */
#define ACK_LISTEN_MS 50      /* poslech po potvrzení: příkaz k přepnutí do bootloaderu */
/* Nejdéle tak dlouho poslouchá s příznakem ACK_STAY_AWAKE; kratší než BOOT_WAIT_MS aplikace. */
#define STAY_AWAKE_MS 15000
/* Počítadlo událostí se po resetu nesmí opakovat: v EEPROM je horní mez a zapisuje se
 * jednou za CTR_STEP událostí (asi po 2,7 h), po resetu se skočí na ni. */
#define CTR_STEP     1024UL

/* Zpráva pro telefon: 'L', ID čipu (2 B), text bez ukončovací nuly. */
#define LOG_HEADER 3
#define LOG_TEXT   (BL_ADV_MAX - LOG_HEADER)    /* 14 znaků */

_Static_assert(SLEEP_S == 8, "keep SLEEP_WDP in step");
_Static_assert(LOG_TEXT >= sizeof "wake 65535 a6" - 1, "log text does not fit");
_Static_assert(MAX_TX <= 9, "one digit in the log");
_Static_assert(1 + EVENT_LEN <= BL_ADV_MAX, "event does not fit");

static uint32_t EEMEM ee_ceiling;
static uint32_t counter, ceiling;

static void counter_init(void)
{
    counter = eeprom_read_dword(&ee_ceiling);
    if (counter == 0xFFFFFFFFUL)        /* new chip */
        counter = 0;
    ceiling = counter + CTR_STEP;
    eeprom_update_dword(&ee_ceiling, ceiling);
}

static uint32_t next_counter(void)
{
    if (counter >= ceiling) {
        ceiling += CTR_STEP;
        eeprom_update_dword(&ee_ceiling, ceiling);
    }
    return counter++;
}

/* The watchdog interrupt only has to wake the CPU. */
EMPTY_INTERRUPT(WDT_vect);

/* Piny rádia do klidu: bootloader i bl_nrf24_off() je nechávají plavat. */
static void radio_idle(void)
{
    PORTA |= _BV(PA1) | _BV(PA7);                       /* CSN = 1, pull-up na MISO */
    PORTA &= ~(_BV(PA0) | _BV(PA2) | _BV(PA3));         /* CE, SCK, MOSI = 0 */
    DDRA  |= _BV(PA0) | _BV(PA1) | _BV(PA2) | _BV(PA3); /* CE, CSN, SCK, MOSI výstupy */
}

static void sleep_until_watchdog(void)
{
    cli();
    wdt_reset();
    WDTCSR = _BV(WDCE) | _BV(WDE);
    WDTCSR = _BV(WDIE) | SLEEP_WDP;     /* interrupt, no reset */
    sleep_enable();
    sei();
    sleep_cpu();
    sleep_disable();
    wdt_disable();
}

static void switch_to_bootloader(void)
{
    /* tell the phone; several times, because it may miss one */
    static const uint8_t ack[2] = { BL_IDX_BOOT & 0xFF, BL_IDX_BOOT >> 8 };
    for (uint8_t i = 0; i < 5; i++) {
        bl_ble_advertise(ack, sizeof ack);
        _delay_ms(30);
    }
    bl_enter_bootloader();
}

/* Puts "wake N aK" into msg; returns the length of the whole message. */
static uint8_t log_message(uint8_t msg[BL_ADV_MAX], uint16_t id, uint16_t wakes, uint8_t tries)
{
    char *text = (char *)msg + LOG_HEADER;

    msg[0] = 'L';
    msg[1] = id & 0xFF;
    msg[2] = id >> 8;
    strcpy(text, "wake ");                      /* "wake 65535 a6" fits LOG_TEXT */
    utoa(wakes, text + 5, 10);
    char *end = text + strlen(text);
    end[0] = ' ';
    end[1] = 'a';
    end[2] = '0' + tries;
    end[3] = 0;
    return LOG_HEADER + strlen(text);
}

static uint8_t frame[BL_FRAME_LEN];
static uint8_t ack_flags;                       /* of the acknowledgement last accepted */

/* 1 if the decoded frame is the gateway's acknowledgement of the event with this counter.
 * The cheap checks inside the bootloader come first: the tag takes two Speck blocks. */
static uint8_t is_ack(const uint8_t *f, uint16_t id, uint32_t counter)
{
    int16_t flags = bl_ack_check(BLE_KEY, f, id, counter);

    if (flags < 0)
        return 0;
    ack_flags = flags;
    return 1;
}

/* Timer1 at F_CPU / 1024 (976 Hz at 1 MHz, like in the bootloader) times the listening: one pass
 * of the loop takes about 1.8 ms with the radio queries, so counting passes would be off. */
#define TICKS_MS(ms) ((uint16_t)((ms) * (F_CPU / 1024UL) / 1000UL))

/* Listens for ms; the command for the bootloader is carried out at once. With
 * counter != NULL it returns 1 as soon as the acknowledgement of that event arrives. */
static uint8_t listen(uint16_t ms, uint16_t id, const uint32_t *counter)
{
    uint16_t start = TCNT1, ticks = TICKS_MS(ms);

    while ((uint16_t)(TCNT1 - start) < ticks) {
        if (bl_nrf24_receive(frame) && bl_ble_decode_frame(frame)) {
            if (bl_is_boot_command(frame, id))
                switch_to_bootloader();
            if (counter && is_ack(frame, id, *counter))
                return 1;
        }
    }
    return 0;
}

/* Flashes the LED and, if the chip has an ID, sends the messages and listens for the
 * acknowledgement and the command. */
static void wake_up(uint16_t id)
{
    static uint8_t log[BL_ADV_MAX], event[BL_ADV_MAX];
    static uint16_t wakes;                      /* od resetu */
    static uint8_t last_tries;                  /* of the previous wake-up, for the log */

    wakes++;
    PORTB |= _BV(PB0);
    if (!id) {                                  /* old bootloader: no radio for the application */
        _delay_ms(FLASH_MS);
        PORTB &= ~_BV(PB0);
        return;
    }

    TCCR1B = _BV(CS12) | _BV(CS10);             /* Timer1: F_CPU / 1024 */
    bl_nrf24_init();                            /* the radio was powered down */
    /* with the radio listening: the voltage a battery has under load */
    uint8_t vbat = vbat_read();
    uint32_t counter = next_counter();
    event[0] = EVENT_MARK;
    bl_event_build(BLE_KEY, counter, id, wakes == 1 ? EV_BOOT : EV_TIMER, vbat, wakes, event + 1);
    uint8_t log_len = log_message(log, id, wakes, last_tries);

    uint8_t tries = 0;                          /* transmissions of the event, until the ack */
    uint8_t acked = 0, events = 0, logs = 0;
    ack_flags = 0;
    for (uint8_t n = 0; n < MAX_TX && !(acked && logs >= LOG_COPIES); n++) {
        if (!acked && !((n & 1) && logs < LOG_COPIES)) {
            bl_ble_advertise(event, 1 + EVENT_LEN);
            events++;
        } else {
            bl_ble_advertise(log, log_len);
            logs++;
        }
        PORTB &= ~_BV(PB0);
        /* afterwards the radio listens again */
        if (!acked && listen(GAP_MS, id, &counter)) {
            acked = 1;
            tries = events;
        }
    }
    last_tries = tries;

    if (acked) {
        listen(ACK_LISTEN_MS, id, NULL);
        if (ack_flags & ACK_STAY_AWAKE)
            listen(STAY_AWAKE_MS, id, NULL);
    }

    TCCR1B = 0;
    bl_nrf24_off();
    radio_idle();
}

int main(void)
{
    MCUSR = 0;                          /* otherwise WDRF keeps the watchdog on */
    wdt_disable();

    /* 0 = old bootloader (before API 3): no radio or encryption for the application */
    uint16_t id = bl_api_version() >= 3 ? bl_device_id() : 0;
    counter_init();

    radio_idle();
    DDRB |= _BV(PB0);
    /* nothing may float while asleep: unused pins get pull-ups */
    PORTA |= _BV(PA4) | _BV(PA5) | _BV(PA6);
    PORTB |= _BV(PB1) | _BV(PB2);
    ACSR = _BV(ACD);                    /* analog comparator off */
    set_sleep_mode(SLEEP_MODE_PWR_DOWN);

    for (;;) {
        wake_up(id);
        sleep_until_watchdog();
    }
}
