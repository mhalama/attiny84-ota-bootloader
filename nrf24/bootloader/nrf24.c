#include <avr/io.h>
#include <util/delay.h>

#include "config.h"
#include "nrf24.h"

#define RF_CH_ADV37 2

#define RADIO_OUTPUTS (_BV(PIN_CE) | _BV(PIN_CSN) | _BV(PIN_SCK) | _BV(PIN_MOSI))
#define RADIO_PINS    (RADIO_OUTPUTS | _BV(PIN_MISO))

#define CE_HIGH()  (PORTA |= _BV(PIN_CE))
#define CE_LOW()   (PORTA &= ~_BV(PIN_CE))
#define CSN_HIGH() (PORTA |= _BV(PIN_CSN))
#define CSN_LOW()  (PORTA &= ~_BV(PIN_CSN))

enum {
    R_CONFIG = 0x00, R_EN_AA = 0x01, R_EN_RXADDR = 0x02, R_SETUP_AW = 0x03,
    R_SETUP_RETR = 0x04, R_RF_CH = 0x05, R_RF_SETUP = 0x06, R_STATUS = 0x07,
    R_RX_ADDR_P0 = 0x0A, R_TX_ADDR = 0x10, R_RX_PW_P0 = 0x11,
    R_FIFO_STATUS = 0x17, R_DYNPD = 0x1C, R_FEATURE = 0x1D,
    CMD_W_REGISTER = 0x20, CMD_R_RX_PAYLOAD = 0x61, CMD_W_TX_PAYLOAD = 0xA0,
    CMD_FLUSH_TX = 0xE1, CMD_FLUSH_RX = 0xE2, CMD_NOP = 0xFF
};

/* CRC off (EN_CRC = 0) */
#define CONFIG_RX 0x03  /* PWR_UP | PRIM_RX */
#define CONFIG_TX 0x02  /* PWR_UP */

/* Software SPI, mode 0 */
static uint8_t spi(uint8_t out)
{
    for (uint8_t i = 0; i < 8; i++) {
        if (out & 0x80)
            PORTA |= _BV(PIN_MOSI);
        else
            PORTA &= ~_BV(PIN_MOSI);
        PORTA |= _BV(PIN_SCK);
        out <<= 1;
        if (PINA & _BV(PIN_MISO))
            out |= 1;
        PORTA &= ~_BV(PIN_SCK);
    }
    return out;
}

static uint8_t command(uint8_t cmd, uint8_t arg)
{
    CSN_LOW();
    spi(cmd);
    uint8_t r = spi(arg);
    CSN_HIGH();
    return r;
}

static void write_reg(uint8_t reg, uint8_t value)
{
    command(CMD_W_REGISTER | reg, value);
}

/* 0x8E89BED6 bit-reversed per byte, in register (LSByte first) order */
static void write_address(uint8_t reg)
{
    CSN_LOW();
    spi(CMD_W_REGISTER | reg);
    spi(0x71);
    spi(0x91);
    spi(0x7D);
    spi(0x6B);
    CSN_HIGH();
}

static void listen(void)
{
    write_reg(R_RF_CH, RF_CH_ADV37);
    write_reg(R_CONFIG, CONFIG_RX);
    CE_HIGH();
}

void nrf24_init(void)
{
    /* touch only the radio pins: the application owns the rest of PORTA */
    PORTA = (PORTA & ~RADIO_PINS) | _BV(PIN_CSN);
    DDRA = (DDRA & ~RADIO_PINS) | RADIO_OUTPUTS;
    _delay_ms(100);                     /* nRF24 power-on reset */

    write_reg(R_CONFIG, CONFIG_RX);
    _delay_ms(5);                       /* crystal start-up */
    write_reg(R_EN_AA, 0x00);
    write_reg(R_EN_RXADDR, 0x01);
    write_reg(R_SETUP_AW, 0x02);        /* 4 byte address */
    write_reg(R_SETUP_RETR, 0x00);
    write_reg(R_RF_SETUP, 0x06);        /* 1 Mbps, 0 dBm */
    write_reg(R_DYNPD, 0x00);
    write_reg(R_FEATURE, 0x00);
    write_reg(R_RX_PW_P0, 32);
    write_address(R_RX_ADDR_P0);
    write_address(R_TX_ADDR);
    command(CMD_FLUSH_RX, CMD_NOP);
    command(CMD_FLUSH_TX, CMD_NOP);
    write_reg(R_STATUS, 0x70);
    listen();
}

uint8_t nrf24_receive(uint8_t buf[32])
{
    if (command(R_FIFO_STATUS, CMD_NOP) & 0x01)   /* RX_EMPTY */
        return 0;
    CSN_LOW();
    spi(CMD_R_RX_PAYLOAD);
    for (uint8_t i = 0; i < 32; i++)
        buf[i] = spi(CMD_NOP);
    CSN_HIGH();
    write_reg(R_STATUS, 0x40);
    return 1;
}

void nrf24_send(uint8_t rf_ch, const uint8_t *data, uint8_t len)
{
    CE_LOW();
    write_reg(R_CONFIG, CONFIG_TX);
    write_reg(R_RF_CH, rf_ch);
    write_reg(R_STATUS, 0x70);
    command(CMD_FLUSH_TX, CMD_NOP);

    CSN_LOW();
    spi(CMD_W_TX_PAYLOAD);
    while (len--)
        spi(*data++);
    CSN_HIGH();

    CE_HIGH();
    _delay_us(15);
    CE_LOW();
    /* 130 us settling + ~180 us on air; bounded so a missing radio cannot hang us */
    for (uint8_t i = 0; i < 200; i++) {
        CSN_LOW();
        uint8_t status = spi(CMD_NOP);
        CSN_HIGH();
        if (status & 0x20)              /* TX_DS */
            break;
        _delay_us(10);
    }
    write_reg(R_STATUS, 0x70);
    listen();
}

void nrf24_off(void)
{
    CE_LOW();
    write_reg(R_CONFIG, 0x00);
    DDRA &= ~RADIO_PINS;
    PORTA &= ~RADIO_PINS;
}
