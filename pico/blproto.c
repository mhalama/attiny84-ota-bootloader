#include "blproto.h"
#include "config.h"
#include "nrf24.h"
#include "pico/stdlib.h"
#include "pico/rand.h"
#include "speck.h"
#include "key.h"
#include <string.h>

#define C_NOP    0x00
#define C_ENTER  0x01
#define C_DATA   0x02
#define C_WRITE  0x03
#define C_COMMIT 0x04
#define C_BOOT   0x05

#define PAGE_SZ 64

static void (*poll_cb)(void);
static uint8_t seq = 0;
static uint8_t rk[SP_RK_BYTES];      /* rozvrh klíče Speck */
static uint32_t ctr;                 /* číslo paketu, v relaci roste, začíná náhodně */

static void wait_ms(uint32_t ms)
{
    absolute_time_t t = make_timeout_time_ms(ms);
    do { if (poll_cb) poll_cb(); } while (!time_reached(t));
}

static uint8_t next_seq(void)
{
    if (++seq == 0) seq = 1;
    return seq;
}

/* Paket s opakováním; ACK payload (je-li) do st[4]. Tělo se zabalí (Speck, viz
 * attiny/speck.h) jednou a opakuje se stejné bajty. Jediný nezabezpečený paket je NOP. */
static bool send(const uint8_t *body, uint8_t n, uint8_t st[4], bool *have_st)
{
    uint8_t ack[32], an = 0, wire[32], c4[4];
    const uint8_t *p = body;
    if (!(n == 2 && body[0] == C_NOP)) {
        sp_st32(c4, ++ctr);
        sp_seal(rk, c4, body, n, wire);
        p = wire; n += SP_OVERHEAD;
    }
    for (int i = 0; i < 3; i++) {
        if (nrf_tx(p, n, ack, &an)) {
            *have_st = (an == 4);
            if (*have_st) memcpy(st, ack, 4);
            return true;
        }
        if (poll_cb) poll_cb();
    }
    return false;
}

/* Čeká, až bootloader zpracuje příkaz `s`. NOP stav nemění, jen vrací ACK payload,
 * který nese výsledek posledního zpracovaného příkazu. */
static bool wait_result(uint8_t s, uint8_t st[4], uint32_t timeout_ms)
{
    uint8_t nop[2] = { C_NOP, s };
    absolute_time_t dl = make_timeout_time_ms(timeout_ms);
    bool have;
    do {
        if (send(nop, 2, st, &have) && have && st[0] == s) return true;
        wait_ms(2);
    } while (!time_reached(dl));
    return false;
}

/* Příkaz + čekání na výsledek. Vrací BLP_OK, nebo kód chyby. */
static blp_result_t command(const uint8_t *p, uint8_t n, uint8_t st[4], uint32_t timeout_ms)
{
    bool have;
    blp_result_t r = { BLP_OK, 0 };
    uint8_t dummy[4];
    if (!send(p, n, dummy, &have)) { r.code = BLP_E_LINK; return r; }
    if (!wait_result(p[1], st, timeout_ms)) { r.code = BLP_E_LINK; return r; }
    if (st[1] != 0) { r.code = BLP_E_TARGET; r.detail = st[1]; }
    return r;
}

static blp_result_t write_page(uint8_t page, const uint8_t *data, uint8_t st[4])
{
    blp_result_t r = { BLP_OK, 0 };
    uint8_t pkt[19];

    /* Zpracování zabezpečeného paketu trvá řádově 10 ms a RX FIFO má 3 místa,
     * proto se po každém DATA počká na výsledek. */
    for (uint8_t idx = 0; idx < 4; idx++) {
        pkt[0] = C_DATA; pkt[1] = next_seq(); pkt[2] = idx;
        memcpy(pkt + 3, data + idx * 16, 16);
        r = command(pkt, 19, st, 500);
        if (r.code != BLP_OK) return r;
    }
    pkt[0] = C_WRITE; pkt[1] = next_seq(); pkt[2] = page;
    return command(pkt, 3, st, 500);
}

blp_result_t blp_upload(const uint8_t *img, uint32_t size,
                        void (*poll)(void), void (*progress)(uint8_t pct))
{
    blp_result_t r = { BLP_OK, 0 };
    uint8_t st[4], pkt[19], dummy[4];
    uint8_t pg[PAGE_SZ];
    bool have;
    uint32_t npages, n;
    absolute_time_t dl;

    poll_cb = poll;
    if (size < 2 || (img[1] & 0xF0) != 0xC0) { r.code = BLP_E_IMAGE; return r; }  /* rjmp */

    {
        static const uint32_t key[4] = BL_KEY;
        sp_expand(rk, key);
    }
    ctr = get_rand_32();

    nrf_init();

    /* 1. ENTER dokola, dokud se bootloader neprobudí z okna poslechu */
    pkt[0] = C_ENTER; pkt[1] = next_seq(); pkt[2] = 'B'; pkt[3] = 'L'; pkt[4] = 'D';
    dl = make_timeout_time_ms(BLP_ENTER_TIMEOUT_MS);
    for (;;) {
        if (send(pkt, 5, dummy, &have)) break;
        if (poll_cb) poll_cb();
        if (time_reached(dl)) { r.code = BLP_E_NOENTER; goto out; }
    }
    if (!wait_result(pkt[1], st, 500) || !(st[2] & 1)) { r.code = BLP_E_LINK; goto out; }
    if (st[1] != 0) { r.code = BLP_E_TARGET; r.detail = st[1]; goto out; }

    /* poslední 2 B aplikační oblasti jsou vyhrazené pro trampolínu */
    if (size > (uint32_t)st[3] * PAGE_SZ - 2) { r.code = BLP_E_IMAGE; goto out; }

    /* 2. stránky 0..poslední */
    npages = (size + PAGE_SZ - 1) / PAGE_SZ;
    for (uint32_t p = 0; p < npages; p++) {
        n = size - p * PAGE_SZ;
        if (n > PAGE_SZ) n = PAGE_SZ;
        memset(pg, 0xFF, PAGE_SZ);
        memcpy(pg, img + p * PAGE_SZ, n);

        for (int tries = 0; ; tries++) {
            r = write_page((uint8_t)p, pg, st);
            if (r.code == BLP_OK) break;
            /* nízké napětí, špatný argument a vektor se opakováním spraví jen těžko */
            if (r.code == BLP_E_TARGET && (r.detail == 6 || r.detail == 2 || r.detail == 7)) goto out;
            if (tries + 1 >= BLP_PAGE_RETRIES) goto out;
        }
        if (progress) progress((uint8_t)((p + 1) * 100 / (npages + 1)));
    }

    /* 3. COMMIT: zapíše trampolínu, aplikace je platná */
    pkt[0] = C_COMMIT; pkt[1] = next_seq();
    r = command(pkt, 2, st, 500);
    if (r.code != BLP_OK) goto out;
    if (!(st[2] & 4)) { r.code = BLP_E_TARGET; r.detail = 0xFF; goto out; }

    /* 4. BOOT: výsledek nečekáme, bootloader po něm rovnou spustí aplikaci */
    pkt[0] = C_BOOT; pkt[1] = next_seq();
    send(pkt, 2, dummy, &have);
    if (progress) progress(100);

out:
    nrf_power_down();
    return r;
}
