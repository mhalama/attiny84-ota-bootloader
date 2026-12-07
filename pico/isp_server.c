// TCP server ISP programatoru (protokol STK500v1) - prevzato z projektu prgavr
// (main.c), upraveno na modul: Wi-Fi a hlavni smycku ma na starosti main.c.
//
// Stav sdileny mezi lwIP callbacky a hlavni smyckou; hlavni smycka k nemu
// pristupuje jen pod cyw43_arch_lwip_begin/end.
#include <string.h>

#include "pico/stdlib.h"
#include "pico/cyw43_arch.h"
#include "lwip/tcp.h"
#include "config.h"
#include "isp.h"
#include "stk500.h"
#include "isp_server.h"
#include "flasher.h"

#define IDLE_TIMEOUT_MS  30000
#define RX_SIZE          (TCP_WND + 1)   // TCP okno nikdy nepreteze buffer

static struct tcp_pcb *client;
static uint8_t  rx[RX_SIZE];
static size_t   rx_head, rx_tail;
static uint32_t session;                // zmeni se pri kazdem (od)pojeni
static absolute_time_t last_rx;

static uint8_t tx[600];
static size_t  tx_len;

static stk500_t stk;
static uint32_t my_session;

// Odpoji aktualniho klienta a zmeni cislo relace, podle ktereho hlavni smycka
// pozna, ze ma resetovat protokol. abort=true posle RST misto radneho zavreni.
// Volat jen z lwIP callbacku nebo pod cyw43_arch_lwip_begin().
static void drop_client(bool abort) {
    if (!client) return;
    tcp_recv(client, NULL);
    tcp_err(client, NULL);
    if (abort || tcp_close(client) != ERR_OK) tcp_abort(client);
    client = NULL;
    session++;
}

// lwIP callback: prisla data (nebo p == NULL pri zavreni spojeni). Data se jen
// zkopiruji do kruhoveho bufferu rx[]; zpracuje je hlavni smycka.
static err_t on_recv(void *arg, struct tcp_pcb *pcb, struct pbuf *p, err_t err) {
    (void)arg; (void)pcb; (void)err;
    if (!p) {                           // klient zavrel spojeni
        drop_client(false);
        return ERR_OK;
    }
    for (struct pbuf *q = p; q; q = q->next) {
        const uint8_t *d = q->payload;
        for (u16_t i = 0; i < q->len; i++) {
            rx[rx_head] = d[i];
            rx_head = (rx_head + 1) % RX_SIZE;
        }
    }
    pbuf_free(p);                       // tcp_recved az po zpracovani
    last_rx = get_absolute_time();
    return ERR_OK;
}

// lwIP callback: spojeni zaniklo chybou (RST, timeout).
static void on_err(void *arg, err_t err) {
    (void)arg; (void)err;
    client = NULL;                      // pcb uz uvolnilo lwIP
    session++;
}

// lwIP callback: nove spojeni. Jeden klient najednou; navic nesmi bezet
// nahravani pres nRF (sdili Wi-Fi a hlavni smycku).
static err_t on_accept(void *arg, struct tcp_pcb *newpcb, err_t err) {
    (void)arg;
    if (err != ERR_OK || !newpcb) return ERR_VAL;
    if (client || flasher_active()) {
        tcp_abort(newpcb);
        return ERR_ABRT;
    }
    client = newpcb;
    rx_head = rx_tail = 0;
    session++;
    last_rx = get_absolute_time();
    tcp_nagle_disable(newpcb);
    tcp_recv(newpcb, on_recv);
    tcp_err(newpcb, on_err);
    return ERR_OK;
}

// Vystup protokolu STK500: odpovedi se skladaji do tx[] a odeslou najednou.
static void stk_write(const uint8_t *data, size_t len) {
    if (tx_len + len > sizeof tx) return;
    memcpy(tx + tx_len, data, len);
    tx_len += len;
}

bool isp_server_start(uint16_t port) {
    bool ok = false;
    isp_init();
    stk500_init(&stk, stk_write);
    cyw43_arch_lwip_begin();
    struct tcp_pcb *pcb = tcp_new_ip_type(IPADDR_TYPE_ANY);
    if (pcb && tcp_bind(pcb, NULL, port) == ERR_OK) {
        pcb = tcp_listen_with_backlog(pcb, 1);
        if (pcb) {
            tcp_accept(pcb, on_accept);
            ok = true;
        }
    }
    cyw43_arch_lwip_end();
    return ok;
}

bool isp_server_active(void) {
    return client != NULL;
}

// Odesle nahromadene odpovedi, pokud je stale pripojen tentyz klient.
static void flush_tx(uint32_t sess) {
    if (!tx_len) return;
    cyw43_arch_lwip_begin();
    if (client && session == sess) {
        if (tcp_write(client, tx, tx_len, TCP_WRITE_FLAG_COPY) == ERR_OK)
            tcp_output(client);
        else
            drop_client(true);
    }
    cyw43_arch_lwip_end();
    tx_len = 0;
}

bool isp_server_step(void) {
    int byte = -1;
    bool changed = false;

    cyw43_arch_lwip_begin();
    if (client && absolute_time_diff_us(last_rx, get_absolute_time()) >
                      IDLE_TIMEOUT_MS * 1000LL)
        drop_client(true);
    if (session != my_session) {
        my_session = session;
        changed = true;
    } else if (client && rx_tail != rx_head) {
        byte = rx[rx_tail];
        rx_tail = (rx_tail + 1) % RX_SIZE;
        tcp_recved(client, 1);
    }
    cyw43_arch_lwip_end();

    if (changed) {                      // novy nebo ukonceny klient
        stk500_reset(&stk);
        tx_len = 0;
        return true;
    }
    if (byte >= 0) {
        stk500_feed(&stk, byte);
        flush_tx(my_session);
        return true;
    }
    return false;
}
