MCU        = attiny84
F_CPU      = 1000000UL
BOOT_START = 0x1380
# 8192 - BOOT_START
BOOT_MAX   = 3200
# jump table: last 32 bytes of flash, must match bootloader_api.h
API_ADDR   = 0x1FE0
# device ID, different for every chip (0x0100..0xFFFE; below 256 the IDs of 433 MHz sensors): make flash ID=0x0101
ID        ?= 0x0100

# network programmer picoavrprg: make flash PICO_IP=192.168.x.y
PICO_IP    = 192.168.15.125
PORT       = net:$(PICO_IP):4242
PROGRAMMER = stk500v1
AVRDUDE    = avrdude -c $(PROGRAMMER) -p t84 -P $(PORT)

# fuses: internal RC 8 MHz with CKDIV8 = 1 MHz, BOD 1.8 V, SELFPRGEN
LFUSE = 0x62
HFUSE = 0xDE
EFUSE = 0xFE

CC      = avr-gcc
CFLAGS  = -mmcu=$(MCU) -DF_CPU=$(F_CPU) -DBOOT_START=$(BOOT_START)u -DDEVICE_ID=$(ID) -Os -std=gnu99 \
          -Wall -Wextra -ffunction-sections -fdata-sections -fno-jump-tables \
          -fno-inline-small-functions
# No -mrelax: together with the .apitable section it crashes avr-ld.
LDFLAGS = -mmcu=$(MCU) -nostartfiles -Wl,--gc-sections \
          -Wl,--section-start=.text=$(BOOT_START) \
          -Wl,--section-start=.apitable=$(API_ADDR) -Wl,-u,__api_table

SRC = main.c nrf24.c ble.c flash.c crypto.c api.S

all: bootloader.hex bootloader.bin size

bootloader.elf: $(SRC) $(wildcard *.h) Makefile .device_id
	$(CC) $(CFLAGS) $(LDFLAGS) -o $@ $(SRC)

# rewritten only when ID changes, so that the change rebuilds the bootloader
.device_id: FORCE
	@test $$(($(ID))) -ge 256 -a $$(($(ID))) -le 65534 || { echo "ID must be 0x0100..0xFFFE"; exit 1; }
	@echo '$(ID)' | cmp -s - $@ || echo '$(ID)' > $@
	@echo 'device ID: $(ID)'

bootloader.hex: bootloader.elf
	avr-objcopy -O ihex -R .eeprom $< $@

bootloader.bin: bootloader.elf
	avr-objcopy -O binary -R .eeprom $< $@

# The linker itself rejects code that runs into the jump table. .data must stay
# empty: exported functions cannot rely on RAM that only the bootloader sets up.
size: bootloader.elf
	@avr-size -A bootloader.elf | awk -v max=$$(($(API_ADDR) - $(BOOT_START))) \
	  '$$1==".text"{t=$$2} $$1==".data"{d=$$2} END{printf "code: %d / %d B, .data: %d B\n",t,max,d; exit !(t<=max && d==0)}'

check-port:
	@test -n "$(PICO_IP)" || test "$(origin PORT)" != file || \
	{ echo "Set PICO_IP=<address> or PORT=<port>"; exit 1; }

# Chip erase + bootloader. The erased flash below it runs straight into it.
flash: bootloader.hex check-port
	$(AVRDUDE) -U flash:w:$<:i

# needed only once for a new chip
fuses: check-port
	$(AVRDUDE) -U lfuse:w:$(LFUSE):m -U hfuse:w:$(HFUSE):m -U efuse:w:$(EFUSE):m

clean:
	rm -f bootloader.elf bootloader.hex bootloader.bin .device_id

.PHONY: all size check-port fuses flash clean FORCE
