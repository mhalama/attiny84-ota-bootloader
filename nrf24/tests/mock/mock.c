/* Simulated flash, radio and clock around the unmodified bootloader logic. */
#include <setjmp.h>
#include <stdint.h>
#include <string.h>

uint8_t MCUSR, TCCR1B;
uint16_t TCNT1;
uint8_t mock_flash[8192];
int mock_violations;   /* SPM outside the application area */

static uint8_t page_buf[64];
static jmp_buf out;
static long now, deadline, flash_ops_left;
static uint8_t (*rx_cb)(long, uint8_t *);
static void (*tx_cb)(long, uint8_t, const uint8_t *, uint8_t);

int boot_main(void);

enum { EXIT_APP = 1, EXIT_DEADLINE = 2, EXIT_POWER_LOSS = 3 };

static void flash_op(uint16_t addr)
{
    if (flash_ops_left == 0)
        longjmp(out, EXIT_POWER_LOSS);
    if (flash_ops_left > 0)
        flash_ops_left--;
    if (addr >= BOOT_START || addr % 64)
        mock_violations++;
}

void boot_page_erase(uint16_t addr)
{
    flash_op(addr);
    memset(mock_flash + addr, 0xFF, 64);
}

void boot_page_fill(uint16_t addr, uint16_t word)
{
    page_buf[addr % 64] = (uint8_t)word;
    page_buf[addr % 64 + 1] = word >> 8;
}

void boot_page_write(uint16_t addr)
{
    flash_op(addr);
    for (int i = 0; i < 64; i++)
        mock_flash[addr + i] &= page_buf[i];   /* programming only clears bits */
    memset(page_buf, 0xFF, 64);
}

void nrf24_init(void) {}
void nrf24_off(void) {}

uint8_t nrf24_receive(uint8_t *buf)
{
    now++;
    TCNT1++;                                   /* one poll = one Timer1 tick */
    if (now > deadline)
        longjmp(out, EXIT_DEADLINE);
    return rx_cb(now, buf);
}

void nrf24_send(uint8_t rf_ch, const uint8_t *data, uint8_t len)
{
    tx_cb(now, rf_ch, data, len);
}

void flash_jump_to_app(void)
{
    longjmp(out, EXIT_APP);
}

/* Boots once; returns why the bootloader stopped. ops < 0: no power loss. */
int mock_run(long ticks, long ops,
             uint8_t (*rx)(long, uint8_t *),
             void (*tx)(long, uint8_t, const uint8_t *, uint8_t))
{
    rx_cb = rx;
    tx_cb = tx;
    now = 0;
    TCNT1 = 0;
    deadline = ticks;
    flash_ops_left = ops;
    memset(page_buf, 0xFF, 64);
    int why = setjmp(out);
    if (!why)
        boot_main();
    return why;
}

long mock_now(void) { return now; }
