MCU=attiny84
F_CPU=8000000UL
AVRDUDE=avrdude -c stk500v1 -p t84 -P net:192.168.15.125:4242

# fuses: 8 MHz internal, BOD 2,7 V, EESAVE (citac paketu v EEPROM prezije
# programovani, jinak by prijimac nove pakety zahazoval)
LFUSE=0xE2
HFUSE=0xD5
EFUSE=0xFE

CFLAGS=-mmcu=$(MCU) -DF_CPU=$(F_CPU) -Os -Wall -Wextra -std=gnu99 -ffunction-sections -fdata-sections

all: sensor.hex

sensor.elf: main.c ask_tx.c speck.c proto.c dht22.c vbat.c
	avr-gcc $(CFLAGS) -DSPECK_NO_DECRYPT -Wl,--gc-sections -o $@ $^
	avr-size $@

sensor.hex: sensor.elf
	avr-objcopy -O ihex -R .eeprom $< $@

flash: sensor.hex
	$(AVRDUDE) -U flash:w:sensor.hex:i

# staci jednou pro novy cip
fuses:
	$(AVRDUDE) -U lfuse:w:$(LFUSE):m -U hfuse:w:$(HFUSE):m -U efuse:w:$(EFUSE):m

test: test_speck.c speck.c proto.c
	gcc -O1 -Wall -o test_speck test_speck.c speck.c proto.c && ./test_speck

.PHONY: all flash fuses test clean

clean:
	rm -f *.elf *.hex test_speck
