/*
 * Konfigurace hostitelské strany (Raspberry Pi Pico 2 W + nRF24L01+).
 * Rádiové parametry MUSÍ odpovídat attiny/config.h.
 */
#ifndef CONFIG_H
#define CONFIG_H

/* ---- Zapojení nRF24L01+ na SPI1 -------------------------------------------
 * Pico GP10 SCK, GP11 MOSI, GP12 MISO, GP13 CSN, GP14 CE, IRQ nezapojeno.
 * SPI0 (GP16 MISO, GP17 RESET, GP18 SCK, GP19 MOSI) patří ISP programátoru
 * (isp_pico.c), ten má přednost. GP23/24/25/29 používá čip CYW43. */
#define NRF_SPI        spi1
#define NRF_PIN_SCK    10
#define NRF_PIN_MOSI   11
#define NRF_PIN_MISO   12
#define NRF_PIN_CSN    13
#define NRF_PIN_CE     14
#define NRF_SPI_HZ     4000000

/* ---- Rádio (shodné s bootloaderem) ---------------------------------------- */
#define NRF_CHANNEL    76
#define NRF_RF_SETUP   0x06         /* 1 Mb/s, 0 dBm; 0x26 = 250 kb/s; 0x0E = 2 Mb/s */
#define NRF_ARD        0x02         /* (n+1)*250 us = 750 us; při 250 kb/s dát >= 0x06 */
#define NRF_ARC        15
#define NRF_ADDR       { 0xE7, 0xB1, 0x0D, 0x7A, 0x42 }

/* ---- Síť --------------------------------------------------------------------
 * WIFI_SSID a WIFI_PASSWORD se zadávají při konfiguraci cmake (-D). */
#define ISP_TCP_PORT   4242         /* avrdude -c stk500v1 -P net:<ip>:4242 (ISP, STK500v1) */
#define NRF_TCP_PORT   4243         /* nahrání přes nRF24L01+ a bootloader (tools/upload.py) */
#define HOSTNAME       "attiny-flasher"
#define MAX_IMAGE      8192u        /* horní mez velikosti obrazu přijatého po TCP */
#define RECV_TIMEOUT_MS 10000

/* ---- Bootloader ------------------------------------------------------------ */
#define BLP_ENTER_TIMEOUT_MS 4000   /* okno poslechu bootloaderu je ~1 s (nebo 250 ms po resetu) */
#define BLP_PAGE_RETRIES     3

#endif
