// Pico 2 W as a network AVR ISP programmer for ATtiny (STK500v1 protocol).
//
//   avrdude -c stk500v1 -p t85 -P net:<ip-pico>:4242 -U flash:w:firmware.hex:i
//
// Wiring (the ATtiny MUST be powered from 3V3, otherwise use a level shifter):
//   Pico GP19 (MOSI) -> ATtiny MOSI/DI
//   Pico GP16 (MISO) <- ATtiny MISO/DO
//   Pico GP18 (SCK)  -> ATtiny SCK
//   Pico GP17        -> ATtiny RESET
//   3V3, GND
//
// WARNING: the server has no authentication - anyone on the network can reprogram the target.

#include <stdio.h>
#include <string.h>

#include "pico/stdlib.h"
#include "pico/cyw43_arch.h"
#include "lwip/tcp.h"
#include "isp.h"
#include "stk500.h"

#define TCP_PORT         4242
#define IDLE_TIMEOUT_MS  30000
#define RX_SIZE          (TCP_WND + 1)   // the TCP window never overflows the buffer

// State shared between the lwIP callbacks and the main loop; the main loop accesses
// it only under cyw43_arch_lwip_begin/end.
static struct tcp_pcb *client;
static uint8_t  rx[RX_SIZE];
static size_t   rx_head, rx_tail;
static uint32_t session;                // changes on every connect/disconnect
static absolute_time_t last_rx;

static uint8_t tx[600];
static size_t  tx_len;

// Disconnects the current client and changes the session number, by which the main loop
// knows it should reset the protocol. abort=true sends RST instead of a proper close.
// Call only from an lwIP callback or under cyw43_arch_lwip_begin().
static void drop_client(bool abort) {
    if (!client) return;
    tcp_recv(client, NULL);
    tcp_err(client, NULL);
    if (abort || tcp_close(client) != ERR_OK) tcp_abort(client);
    client = NULL;
    session++;
}

// lwIP callback: data arrived (or p == NULL when the connection closes). The data is only
// copied into the ring buffer rx[]; the main loop processes it, because
// programming takes milliseconds and the callback must not block.
static err_t on_recv(void *arg, struct tcp_pcb *pcb, struct pbuf *p, err_t err) {
    (void)arg; (void)pcb; (void)err;
    if (!p) {                           // client closed the connection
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
    pbuf_free(p);                       // tcp_recved only after processing
    last_rx = get_absolute_time();
    return ERR_OK;
}

// lwIP callback: the connection ended with an error (RST, timeout).
static void on_err(void *arg, err_t err) {
    (void)arg; (void)err;
    client = NULL;                      // lwIP has already freed the pcb
    session++;
}

// lwIP callback: new connection. Only one client is served, others are rejected.
static err_t on_accept(void *arg, struct tcp_pcb *newpcb, err_t err) {
    (void)arg;
    if (err != ERR_OK || !newpcb) return ERR_VAL;
    if (client) {                       // only one client at a time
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

// Prints the assigned IP, netmask, gateway and the avrdude command to the USB serial port.
static void print_ip(void) {
    char ip[16], mask[16], gw[16];
    cyw43_arch_lwip_begin();
    ip4addr_ntoa_r(netif_ip4_addr(netif_default), ip, sizeof ip);
    ip4addr_ntoa_r(netif_ip4_netmask(netif_default), mask, sizeof mask);
    ip4addr_ntoa_r(netif_ip4_gw(netif_default), gw, sizeof gw);
    cyw43_arch_lwip_end();
    printf("Assigned IP: %s  netmask: %s  gateway: %s\n", ip, mask, gw);
    printf("avrdude -c stk500v1 -p t85 -P net:%s:%d\n", ip, TCP_PORT);
}

// Opens a listening TCP socket on TCP_PORT. Returns false on error.
static bool server_start(void) {
    bool ok = false;
    cyw43_arch_lwip_begin();
    struct tcp_pcb *pcb = tcp_new_ip_type(IPADDR_TYPE_ANY);
    if (pcb && tcp_bind(pcb, NULL, TCP_PORT) == ERR_OK) {
        pcb = tcp_listen_with_backlog(pcb, 1);
        if (pcb) {
            tcp_accept(pcb, on_accept);
            ok = true;
        }
    }
    cyw43_arch_lwip_end();
    return ok;
}

// STK500 protocol output: replies are collected in tx[] and sent at once.
static void stk_write(const uint8_t *data, size_t len) {
    if (tx_len + len > sizeof tx) return;
    memcpy(tx + tx_len, data, len);
    tx_len += len;
}

// Sends the collected replies if the same client (my_session) is still connected,
// otherwise discards them.
static void flush_tx(uint32_t my_session) {
    if (!tx_len) return;
    cyw43_arch_lwip_begin();
    if (client && session == my_session) {
        if (tcp_write(client, tx, tx_len, TCP_WRITE_FLAG_COPY) == ERR_OK)
            tcp_output(client);
        else
            drop_client(true);
    }
    cyw43_arch_lwip_end();
    tx_len = 0;
}

// Connects to Wi-Fi, starts the server and in an endless loop passes received bytes to
// the STK500 protocol, watches for client inactivity and prints the status.
int main(void) {
    stdio_init_all();
    isp_init();

    if (cyw43_arch_init()) {
        printf("cyw43 init failed\n");
        return 1;
    }
    cyw43_arch_enable_sta_mode();

    while (cyw43_arch_wifi_connect_timeout_ms(WIFI_SSID, WIFI_PASSWORD,
                                              CYW43_AUTH_WPA2_AES_PSK, 15000)) {
        printf("Wi-Fi '%s': connect failed, retrying...\n", WIFI_SSID);
    }
    // Wi-Fi chip power saving delays packets by up to 1 s; avrdude then resends its
    // requests and gets out of step with the replies. The programmer therefore disables it.
    cyw43_wifi_pm(&cyw43_state, CYW43_NONE_PM);

    if (!server_start()) {
        printf("Failed to start TCP server\n");
        return 1;
    }

    print_ip();

    static stk500_t stk;
    stk500_init(&stk, stk_write);
    uint32_t my_session = 0;
    absolute_time_t next_status = get_absolute_time();

    while (true) {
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

        if (changed) {                  // new or finished client
            stk500_reset(&stk);
            tx_len = 0;
            cyw43_arch_gpio_put(CYW43_WL_GPIO_LED_PIN, client != NULL);
        } else if (byte >= 0) {
            stk500_feed(&stk, byte);
            flush_tx(my_session);
        } else {
            if (time_reached(next_status)) {
                // repeatedly, so that a terminal connected later also sees the IP
                print_ip();
                printf("%s\n", client ? "(client connected)" : "(waiting for a client)");
                next_status = make_timeout_time_ms(5000);
            }
            sleep_us(100);
        }
    }
}
