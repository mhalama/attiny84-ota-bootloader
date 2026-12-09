MCU     = attiny84
# kod zarizeni (16 bitu), stejny se zadava ve vysilaci: make START_SYMBOL=0x28BB
# doporucene hodnoty viz README.md
# 4655 1177 1C97 28BB 345B 44EB 519B 5CAC 68C7
# START_SYMBOL = 0x1C97 # Starsi delsi
START_SYMBOL = 0x4655 # Nova delsi

ASFLAGS = -mmcu=$(MCU) -nostartfiles -nostdlib -DSTART_SYMBOL=$(START_SYMBOL)

# musi odpovidat BOOTLOADER_START v bootloader.S
BOOTLOADER_START = 0x1d00

# sitovy programator picoavrprg: make flash PICO_IP=192.168.x.y
PICO_IP    = 192.168.15.125
PORT       = net:$(PICO_IP):4242
PROGRAMMER = stk500v1
AVRDUDE    = avrdude -c $(PROGRAMMER) -p t84 -P $(PORT)

# pojistky: interni RC 8 MHz bez CKDIV8, BOD 2.7 V, SELFPRGEN
LFUSE = 0xE2
HFUSE = 0xDD
EFUSE = 0xFE

all: bootloader.hex size

# preklada se vzdy: zmenu START_SYMBOL z prikazove radky make jinak nepozna
bootloader.elf: bootloader.S FORCE
	avr-gcc $(ASFLAGS) -o $@ $<

bootloader.hex: bootloader.elf
	avr-objcopy -O ihex -R .eeprom $< $@

# velikost samotneho bootloaderu (bez vyplne pred BOOTLOADER_START)
size: bootloader.elf
	@total=$$(avr-size -A $< | awk '$$1 == ".text" {print $$2}'); \
	echo "Start symbol: $(START_SYMBOL)"; \
	echo "Bootloader: $$((total - $(BOOTLOADER_START))) B z $$((8192 - $(BOOTLOADER_START))) B"; \
	test $$total -le 8192 || { echo "Bootloader se nevejde do flash!"; exit 1; }

disasm: bootloader.elf
	avr-objdump -d $<

check-port:
	@test -n "$(PICO_IP)" || test "$(origin PORT)" != file || \
	{ echo "Zadej PICO_IP=<adresa> nebo PORT=<port>"; exit 1; }

flash: bootloader.hex check-port
	$(AVRDUDE) -U flash:w:$<:i

fuses: check-port
	$(AVRDUDE) -U lfuse:w:$(LFUSE):m -U hfuse:w:$(HFUSE):m -U efuse:w:$(EFUSE):m

clean:
	rm -f bootloader.elf bootloader.hex

FORCE:

.PHONY: FORCE all size disasm check-port flash fuses clean
