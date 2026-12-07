MCU    = attiny84
F_CPU  = 8000000UL
CFLAGS = -mmcu=$(MCU) -DF_CPU=$(F_CPU) -Os -Wall -Wextra

all: blink.hex

blink.elf: blink.c
	avr-gcc $(CFLAGS) -o $@ $<

blink.hex: blink.elf
	avr-objcopy -O ihex -R .eeprom $< $@

clean:
	rm -f blink.elf blink.hex

.PHONY: all clean
