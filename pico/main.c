/*
 * Raspberry Pi Pico 2 W: Wi-Fi programator ATtiny84, dva nezavisle porty.
 *
 *   TCP 4242 (ISP_TCP_PORT)  AVR ISP, STK500v1:  avrdude -c stk500v1 -P net:<ip>:4242
 *   TCP 4243 (NRF_TCP_PORT)  bootloader pres nRF24L01+:  tools/upload.py <ip> fw.hex
 *
 * ISP (SPI0, GP16-19) a nRF24L01+ (SPI1, GP10-14) maji oddelene piny. Oba
 * servery sdili Wi-Fi a hlavni smycku, takze bezi vzdy jen jeden klient;
 * druhy port odpovi "zaneprazdneno".
 */
#include <stdio.h>
#include "pico/stdlib.h"
#include "pico/cyw43_arch.h"
#include "lwip/netif.h"
#include "config.h"
#include "isp_server.h"
#include "flasher.h"

static bool wifi_connect(void)
{
    printf("Wi-Fi: pripojuji '%s'...\n", WIFI_SSID);
    if (cyw43_arch_wifi_connect_timeout_ms(WIFI_SSID, WIFI_PASSWORD,
                                           CYW43_AUTH_WPA2_AES_PSK, 15000)) {
        printf("Wi-Fi: selhalo\n");
        return false;
    }
    /* Uspora energie Wi-Fi cipu zdrzuje pakety az o 1 s; avrdude pak posila
     * dotazy znovu a rozejde se s odpovedmi. Proto ji vypinam. */
    cyw43_wifi_pm(&cyw43_state, CYW43_NONE_PM);
    return true;
}

static void print_ip(void)
{
    char ip[16];
    cyw43_arch_lwip_begin();
    ip4addr_ntoa_r(netif_ip4_addr(netif_default), ip, sizeof ip);
    cyw43_arch_lwip_end();
    printf("IP %s\n  ISP:  avrdude -c stk500v1 -p t84 -P net:%s:%d\n"
           "  nRF:  tools/upload.py %s firmware.hex  (port %d)\n",
           ip, ip, ISP_TCP_PORT, ip, NRF_TCP_PORT);
}

int main(void)
{
    stdio_init_all();
    if (cyw43_arch_init()) { printf("cyw43 init failed\n"); return 1; }
    cyw43_arch_enable_sta_mode();
    cyw43_arch_lwip_begin();
    netif_set_hostname(netif_default, HOSTNAME);
    cyw43_arch_lwip_end();

    while (!wifi_connect()) ;

    if (!isp_server_start(ISP_TCP_PORT) || !flasher_start(NRF_TCP_PORT)) {
        printf("Nelze spustit TCP server\n");
        return 1;
    }
    print_ip();

    bool led = false;
    absolute_time_t next_status = get_absolute_time();
    for (;;) {
        bool work = isp_server_step();
        flasher_step();                     /* pri nahravani pres nRF blokuje */

        bool active = isp_server_active() || flasher_active();
        if (active != led) {                /* LED svítí, když je připojený klient */
            led = active;
            cyw43_arch_gpio_put(CYW43_WL_GPIO_LED_PIN, led);
        }
        if (work) continue;

        if (!active && time_reached(next_status)) {
            if (cyw43_tcpip_link_status(&cyw43_state, CYW43_ITF_STA) != CYW43_LINK_UP) {
                printf("Wi-Fi: spojeni ztraceno\n");
                wifi_connect();
            }
            print_ip();
            next_status = make_timeout_time_ms(5000);
        }
        sleep_us(100);
    }
}
