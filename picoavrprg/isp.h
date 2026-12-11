// AVR ISP (Serial Programming) - low-level interface to the target chip.
#ifndef ISP_H
#define ISP_H

#include <stdbool.h>
#include <stdint.h>

// Sets up SPI and leaves all pins to the target in high impedance.
void isp_init(void);

// Holds the target in reset and sends Programming Enable (up to 5 attempts).
// Returns false if the target does not respond; the pins are then released again.
bool isp_enter(void);

// Releases RESET and the SPI pins, the target starts running.
void isp_leave(void);

// Sends a four-byte ISP instruction and returns the byte received during the fourth.
uint8_t isp_cmd(uint8_t a, uint8_t b, uint8_t c, uint8_t d);

// Waits min_ms and then as long as the target reports busy (at most another 50 ms).
void isp_wait_ready(unsigned min_ms);

#endif
