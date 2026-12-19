MCU     = attiny84
# device code (16 bits), the same one is entered in the transmitter: make START_SYMBOL=0x28BB
# for recommended values see README.md
# 4655 1177 1C97 28BB 345B 44EB 519B 5CAC 68C7
# START_SYMBOL = 0x1C97 # Older longer
# START_SYMBOL = 0x4655 # New longer
START_SYMBOL = 0x28BB

ASFLAGS = -mmcu=$(MCU) -nostartfiles -nostdlib -DSTART_SYMBOL=$(START_SYMBOL)

# must match BOOTLOADER_START in bootloader.S
BOOTLOADER_START = 0x1d00

# network programmer picoavrprg: make flash PICO_IP=192.168.x.y
PICO_IP    = 192.168.15.125
PORT       = net:$(PICO_IP):4242
PROGRAMMER = stk500v1
AVRDUDE    = avrdude -c $(PROGRAMMER) -p t84 -P $(PORT)

# fuses: internal RC 8 MHz without CKDIV8, BOD 2.7 V, SELFPRGEN
LFUSE = 0xE2
HFUSE = 0xDD
EFUSE = 0xFE

all: bootloader.hex size

# always rebuilt: make would otherwise not notice a START_SYMBOL change from the command line
bootloader.elf: bootloader.S FORCE
	avr-gcc $(ASFLAGS) -o $@ $<

bootloader.hex: bootloader.elf
	avr-objcopy -O ihex -R .eeprom $< $@

# size of the bootloader itself (without the padding before BOOTLOADER_START)
size: bootloader.elf
	@total=$$(avr-size -A $< | awk '$$1 == ".text" {print $$2}'); \
	echo "Start symbol: $(START_SYMBOL)"; \
	echo "Bootloader: $$((total - $(BOOTLOADER_START))) B of $$((8192 - $(BOOTLOADER_START))) B"; \
	test $$total -le 8192 || { echo "Bootloader does not fit into flash!"; exit 1; }

disasm: bootloader.elf
	avr-objdump -d $<

check-port:
	@test -n "$(PICO_IP)" || test "$(origin PORT)" != file || \
	{ echo "Set PICO_IP=<address> or PORT=<port>"; exit 1; }

flash: bootloader.hex check-port
	$(AVRDUDE) -U flash:w:$<:i

fuses: check-port
	$(AVRDUDE) -U lfuse:w:$(LFUSE):m -U hfuse:w:$(HFUSE):m -U efuse:w:$(EFUSE):m

clean:
	rm -f bootloader.elf bootloader.hex

FORCE:

.PHONY: FORCE all size disasm check-port flash fuses clean
