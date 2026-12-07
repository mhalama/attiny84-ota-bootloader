#include "nrf24.h"
#include "config.h"
#include "pico/stdlib.h"
#include "hardware/spi.h"
#include "hardware/gpio.h"

#define R_CONFIG     0x00
#define R_EN_AA      0x01
#define R_EN_RXADDR  0x02
#define R_SETUP_AW   0x03
#define R_SETUP_RETR 0x04
#define R_RF_CH      0x05
#define R_RF_SETUP   0x06
#define R_STATUS     0x07
#define R_RX_ADDR_P0 0x0A
#define R_TX_ADDR    0x10
#define R_DYNPD      0x1C
#define R_FEATURE    0x1D

#define CMD_W_REG      0x20
#define CMD_RX_PL_WID  0x60
#define CMD_R_RX_PAYLD 0x61
#define CMD_W_TX_PAYLD 0xA0
#define CMD_FLUSH_TX   0xE1
#define CMD_FLUSH_RX   0xE2
#define CMD_NOP        0xFF

#define ST_RX_DR  0x40
#define ST_TX_DS  0x20
#define ST_MAX_RT 0x10

#define CFG_PTX_ON  0x0E   /* EN_CRC, CRC 2 B, PWR_UP, PTX */
#define CFG_OFF     0x0C

static uint8_t xfer(uint8_t cmd, uint8_t *buf, uint8_t n)
{
    uint8_t st;
    gpio_put(NRF_PIN_CSN, 0);
    spi_write_read_blocking(NRF_SPI, &cmd, &st, 1);
    if (n) {
        if (buf) spi_write_read_blocking(NRF_SPI, buf, buf, n);
    }
    gpio_put(NRF_PIN_CSN, 1);
    return st;
}

static void wr(uint8_t reg, uint8_t v) { xfer(CMD_W_REG | reg, &v, 1); }

void nrf_init(void)
{
    static const uint8_t addr[5] = NRF_ADDR;
    uint8_t a[5];

    spi_init(NRF_SPI, NRF_SPI_HZ);
    spi_set_format(NRF_SPI, 8, SPI_CPOL_0, SPI_CPHA_0, SPI_MSB_FIRST);
    gpio_set_function(NRF_PIN_SCK,  GPIO_FUNC_SPI);
    gpio_set_function(NRF_PIN_MOSI, GPIO_FUNC_SPI);
    gpio_set_function(NRF_PIN_MISO, GPIO_FUNC_SPI);
    gpio_init(NRF_PIN_CSN); gpio_set_dir(NRF_PIN_CSN, GPIO_OUT); gpio_put(NRF_PIN_CSN, 1);
    gpio_init(NRF_PIN_CE);  gpio_set_dir(NRF_PIN_CE,  GPIO_OUT); gpio_put(NRF_PIN_CE, 0);

    sleep_ms(100);                                   /* power-on reset modulu */
    wr(R_CONFIG, CFG_OFF);
    wr(R_EN_AA, 0x01);
    wr(R_EN_RXADDR, 0x01);
    wr(R_SETUP_AW, 0x03);
    wr(R_SETUP_RETR, (NRF_ARD << 4) | NRF_ARC);
    wr(R_RF_CH, NRF_CHANNEL);
    wr(R_RF_SETUP, NRF_RF_SETUP);
    wr(R_FEATURE, 0x06);                             /* EN_DPL | EN_ACK_PAY */
    wr(R_DYNPD, 0x01);
    for (int i = 0; i < 5; i++) a[i] = addr[i];
    xfer(CMD_W_REG | R_TX_ADDR, a, 5);
    for (int i = 0; i < 5; i++) a[i] = addr[i];
    xfer(CMD_W_REG | R_RX_ADDR_P0, a, 5);            /* příjem ACK na pipe 0 */
    wr(R_CONFIG, CFG_PTX_ON);
    sleep_ms(5);                                     /* Tpd2stby */
}

void nrf_power_down(void)
{
    gpio_put(NRF_PIN_CE, 0);
    wr(R_CONFIG, CFG_OFF);
}

bool nrf_tx(const uint8_t *pkt, uint8_t n, uint8_t *ack, uint8_t *ack_n)
{
    uint8_t buf[32], st;
    absolute_time_t dl;
    bool ok;

    *ack_n = 0;
    if (n == 0 || n > 32) return false;

    gpio_put(NRF_PIN_CE, 0);
    wr(R_STATUS, ST_RX_DR | ST_TX_DS | ST_MAX_RT);
    xfer(CMD_FLUSH_TX, 0, 0);
    xfer(CMD_FLUSH_RX, 0, 0);
    for (uint8_t i = 0; i < n; i++) buf[i] = pkt[i];
    xfer(CMD_W_TX_PAYLD, buf, n);

    gpio_put(NRF_PIN_CE, 1);                         /* start vysílání (>= 10 us) */
    dl = make_timeout_time_ms(100);
    do {
        st = xfer(CMD_NOP, 0, 0);
        if (st & (ST_TX_DS | ST_MAX_RT)) break;
        sleep_us(50);
    } while (!time_reached(dl));
    gpio_put(NRF_PIN_CE, 0);

    ok = (st & ST_TX_DS) != 0;
    if (ok && (st & ST_RX_DR)) {
        uint8_t w = 0xFF;
        xfer(CMD_RX_PL_WID, &w, 1);
        if (w >= 1 && w <= 32) {
            xfer(CMD_R_RX_PAYLD, buf, w);
            for (uint8_t i = 0; i < w; i++) ack[i] = buf[i];
            *ack_n = w;
        } else {
            xfer(CMD_FLUSH_RX, 0, 0);
        }
    }
    if (!ok) xfer(CMD_FLUSH_TX, 0, 0);
    wr(R_STATUS, ST_RX_DR | ST_TX_DS | ST_MAX_RT);
    return ok;
}
