MCU    = attiny84
F_CPU  = 1000000UL
CFLAGS = -mmcu=$(MCU) -DF_CPU=$(F_CPU) -I../bootloader -Os -std=gnu99 -Wall -Wextra

all: api_demo.hex
	avr-size api_demo.elf

api_demo.elf: main.c ../bootloader/bootloader_api.h Makefile
	avr-gcc $(CFLAGS) -o $@ main.c

api_demo.hex: api_demo.elf
	avr-objcopy -O ihex -R .eeprom $< $@

clean:
	rm -f api_demo.elf api_demo.hex

.PHONY: all clean
