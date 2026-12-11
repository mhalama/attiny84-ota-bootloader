#include "isp.h"
#include "pico/stdlib.h"
#include "hardware/spi.h"

#define ISP_SPI      spi0
#define PIN_MISO     16
#define PIN_RESET    17
#define PIN_SCK      18
#define PIN_MOSI     19

// SCK must be < f_cpu/4. A factory ATtiny runs at 1 MHz => max 250 kHz.
// For a chip on the 128 kHz oscillator lower it, e.g. to 20000.
#ifndef ISP_SPI_HZ
#define ISP_SPI_HZ   100000
#endif

// Switches all ISP pins to inputs without pull resistors.
static void pins_release(void) {
    const uint pins[] = {PIN_MISO, PIN_SCK, PIN_MOSI, PIN_RESET};
    for (unsigned i = 0; i < sizeof pins / sizeof pins[0]; i++) {
        gpio_init(pins[i]);             // input (Hi-Z)
        gpio_disable_pulls(pins[i]);
    }
}

// See isp.h.
void isp_init(void) {
    spi_init(ISP_SPI, ISP_SPI_HZ);
    spi_set_format(ISP_SPI, 8, SPI_CPOL_0, SPI_CPHA_0, SPI_MSB_FIRST);
    pins_release();
}

// See isp.h.
uint8_t isp_cmd(uint8_t a, uint8_t b, uint8_t c, uint8_t d) {
    uint8_t tx[4] = {a, b, c, d}, rx[4];
    spi_write_read_blocking(ISP_SPI, tx, rx, 4);
    return rx[3];
}

// See isp.h.
bool isp_enter(void) {
    // keep SCK and RESET low
    gpio_init(PIN_SCK);
    gpio_put(PIN_SCK, 0);
    gpio_set_dir(PIN_SCK, GPIO_OUT);
    gpio_init(PIN_RESET);
    gpio_put(PIN_RESET, 0);
    gpio_set_dir(PIN_RESET, GPIO_OUT);
    sleep_ms(1);
    gpio_set_function(PIN_SCK,  GPIO_FUNC_SPI);
    gpio_set_function(PIN_MOSI, GPIO_FUNC_SPI);
    gpio_set_function(PIN_MISO, GPIO_FUNC_SPI);

    for (int attempt = 0; attempt < 5; attempt++) {
        gpio_put(PIN_RESET, 1);         // positive pulse while SCK=0
        sleep_ms(1);
        gpio_put(PIN_RESET, 0);
        sleep_ms(25);                   // >= 20 ms

        uint8_t tx[4] = {0xAC, 0x53, 0x00, 0x00}, rx[4];
        spi_write_read_blocking(ISP_SPI, tx, rx, 4);
        if (rx[2] == 0x53) return true; // target is in sync
    }
    isp_leave();
    return false;
}

// See isp.h.
void isp_leave(void) {
    pins_release();                     // the pull-up on the target pulls RESET high
}

// See isp.h.
void isp_wait_ready(unsigned min_ms) {
    sleep_ms(min_ms);
    absolute_time_t until = make_timeout_time_ms(50);
    while ((isp_cmd(0xF0, 0x00, 0x00, 0x00) & 1) && !time_reached(until))
        sleep_us(200);
}
