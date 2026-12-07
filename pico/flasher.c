/*
 * TCP server (port NRF_TCP_PORT) -> nRF24L01+ -> bootloader ATtiny84.
 * Wi-Fi a hlavni smycku zajistuje main.c (rezim threadsafe_background: lwIP
 * callbacky bezi na pozadi, hlavni smycka sahne na sdileny stav jen pod
 * cyw43_arch_lwip_begin/end).
 *
 * TCP protokol (port NRF_TCP_PORT), klient posílá:
 *     "BLU1" | u32 velikost (LE) | u32 CRC32 (zlib) | obraz (binárně od adresy 0)
 * a čte 3bajtové zprávy [typ, a, b]:
 *     'A',0,0   hlavička přijata
 *     'P',pct,0 průběh nahrávání
 *     'D',0,0   hotovo, aplikace spuštěna
 *     'E',kód,detail   chyba (kódy viz níže)
 */
#include <string.h>
#include <stdio.h>
#include "pico/stdlib.h"
#include "pico/cyw43_arch.h"
#include "lwip/tcp.h"
#include "lwip/netif.h"
#include "config.h"
#include "blproto.h"
#include "flasher.h"
#include "isp_server.h"

/* chybové kódy 'E' (kódy 1–15 jsou chyby spojení/obrazu, 16+ = blp + 16) */
#define E_MAGIC    1
#define E_SIZE     2
#define E_CRC      3
#define E_BUSY     4
#define E_TIMEOUT  5
#define E_IMAGE    6
#define E_BLP_BASE 16   /* 16+BLP_E_*, detail = výsledek bootloaderu */

enum { IDLE, RECV, READY, UPLOAD };

static struct tcp_pcb *cli;
static uint8_t state = IDLE;
static uint8_t rx[12 + MAX_IMAGE];
static uint32_t rx_len, img_size, img_crc;
static absolute_time_t last_rx;
static uint8_t last_pct;
static bool hdr_done;

static uint32_t crc32(const uint8_t *p, uint32_t n)
{
    uint32_t c = 0xFFFFFFFFu;
    while (n--) {
        c ^= *p++;
        for (int k = 0; k < 8; k++) c = (c >> 1) ^ (0xEDB88320u & -(c & 1));
    }
    return ~c;
}

static void msg(uint8_t t, uint8_t a, uint8_t b)
{
    uint8_t m[3] = { t, a, b };
    cyw43_arch_lwip_begin();
    if (cli && tcp_write(cli, m, 3, TCP_WRITE_FLAG_COPY) == ERR_OK) tcp_output(cli);
    cyw43_arch_lwip_end();
}

static void close_cli(void)
{
    cyw43_arch_lwip_begin();
    if (cli) {
        tcp_arg(cli, NULL); tcp_recv(cli, NULL); tcp_err(cli, NULL);
        if (tcp_close(cli) != ERR_OK) tcp_abort(cli);
        cli = NULL;
    }
    cyw43_arch_lwip_end();
}

/* chyba před nahráváním: odpovědět a spojení zavřít */
static void fail(uint8_t code)
{
    msg('E', code, 0);
    close_cli();
    state = IDLE;
}

static void on_err(void *arg, err_t e)
{
    (void)arg; (void)e;
    cli = NULL;                       /* pcb už uvolnil lwIP */
    if (state == RECV) state = IDLE;
}

static err_t on_recv(void *arg, struct tcp_pcb *pcb, struct pbuf *p, err_t e)
{
    (void)arg; (void)e;
    if (!p) {                         /* protistrana zavřela */
        if (state == RECV) { close_cli(); state = IDLE; }
        else close_cli();             /* při nahrávání pokračujeme bez klienta */
        return ERR_OK;
    }
    uint16_t tot = p->tot_len;
    if (state == RECV) {
        uint32_t want = hdr_done ? 12 + img_size : sizeof rx;
        uint32_t room = want - rx_len;
        uint16_t n = tot < room ? tot : (uint16_t)room;
        pbuf_copy_partial(p, rx + rx_len, n, 0);
        rx_len += n;
        last_rx = get_absolute_time();

        if (!hdr_done && rx_len >= 12) {                  /* právě přišla hlavička */
            hdr_done = true;
            img_size = rx[4] | rx[5] << 8 | rx[6] << 16 | (uint32_t)rx[7] << 24;
            img_crc  = rx[8] | rx[9] << 8 | rx[10] << 16 | (uint32_t)rx[11] << 24;
            if (memcmp(rx, "BLU1", 4)) { tcp_recved(pcb, tot); pbuf_free(p); fail(E_MAGIC); return ERR_OK; }
            if (img_size < 2 || img_size > MAX_IMAGE) { tcp_recved(pcb, tot); pbuf_free(p); fail(E_SIZE); return ERR_OK; }
            msg('A', 0, 0);
            if (rx_len > 12 + img_size) rx_len = 12 + img_size;
        }
        if (hdr_done && rx_len == 12 + img_size) state = READY;
    }
    tcp_recved(pcb, tot);
    pbuf_free(p);
    return ERR_OK;
}

static err_t on_accept(void *arg, struct tcp_pcb *pcb, err_t e)
{
    (void)arg;
    if (e != ERR_OK || !pcb) return ERR_VAL;
    if (cli || state != IDLE || isp_server_active()) {   /* jen jeden klient, a ne při ISP */
        uint8_t m[3] = { 'E', E_BUSY, 0 };
        tcp_write(pcb, m, 3, TCP_WRITE_FLAG_COPY);
        tcp_output(pcb);
        tcp_close(pcb);
        return ERR_OK;
    }
    cli = pcb;
    tcp_arg(pcb, NULL);
    tcp_recv(pcb, on_recv);
    tcp_err(pcb, on_err);
    rx_len = 0; img_size = 0; hdr_done = false;
    last_rx = get_absolute_time();
    state = RECV;
    return ERR_OK;
}

/* Čekání v blproto: síť obsluhuje lwIP na pozadí, stačí uvolnit procesor. */
static void net_poll(void)
{
    sleep_us(100);
}

static void on_progress(uint8_t pct)
{
    if (pct != last_pct) { last_pct = pct; msg('P', pct, 0); }
}

static void do_upload(void)
{
    const uint8_t *img = rx + 12;
    blp_result_t r;

    if (crc32(img, img_size) != img_crc) { fail(E_CRC); return; }
    if ((img[1] & 0xF0) != 0xC0)         { fail(E_IMAGE); return; }

    printf("upload %u B\n", (unsigned)img_size);
    last_pct = 255;
    r = blp_upload(img, img_size, net_poll, on_progress);
    printf("result %u/%u\n", r.code, r.detail);
    if (r.code == BLP_OK) msg('D', 0, 0);
    else                  msg('E', E_BLP_BASE + r.code, r.detail);
    close_cli();
    state = IDLE;
}

bool flasher_start(uint16_t port)
{
    bool ok = false;
    cyw43_arch_lwip_begin();
    struct tcp_pcb *srv = tcp_new_ip_type(IPADDR_TYPE_V4);
    if (srv && tcp_bind(srv, IP_ANY_TYPE, port) == ERR_OK) {
        srv = tcp_listen_with_backlog(srv, 1);
        if (srv) { tcp_accept(srv, on_accept); ok = true; }
    }
    cyw43_arch_lwip_end();
    return ok;
}

bool flasher_active(void)
{
    return cli != NULL || state != IDLE;
}

void flasher_step(void)
{
    bool ready;

    cyw43_arch_lwip_begin();
    if (state == RECV && absolute_time_diff_us(last_rx, get_absolute_time()) > RECV_TIMEOUT_MS * 1000ll)
        fail(E_TIMEOUT);
    ready = (state == READY);
    if (ready) state = UPLOAD;          /* převzít úlohu, než přijde další callback */
    cyw43_arch_lwip_end();

    if (ready) do_upload();             /* blokuje, síť běží na pozadí */
}
