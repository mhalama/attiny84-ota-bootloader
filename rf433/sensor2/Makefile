MCU=attiny84
F_CPU=8000000UL
AVRDUDE=avrdude -c stk500v1 -p t84 -P net:192.168.15.125:4242

# fuses: 8 MHz internal, BOD 2.7 V, EESAVE (the packet counter in EEPROM survives
# programming, otherwise the receiver would drop new packets)
LFUSE=0xE2
HFUSE=0xD5
EFUSE=0xFE

CFLAGS=-mmcu=$(MCU) -DF_CPU=$(F_CPU) -Os -Wall -Wextra -std=gnu99 -ffunction-sections -fdata-sections -I../bootloader

SRC = main.c ask_tx.c speck.c proto.c dht22.c vbat.c

# the application must not reach into the bootloader (BOOTLOADER_START = 0x1D00)
APP_MAX = 7424
BOOT_HEX = ../bootloader/bootloader.hex

# phone with the IRSendHex app (it shows the address and port on screen)
IR_IP   = 192.168.15.60
IR_PORT = 5555

all: sensor.hex

sensor.elf: $(SRC) $(wildcard *.h) ../bootloader/bootloader_api.h Makefile
	avr-gcc $(CFLAGS) -DSPECK_NO_DECRYPT -Wl,--gc-sections -Wl,--undefined=app_info -o $@ $(SRC)
	avr-size $@

# sensor.hex is meant for upload over IR
sensor.hex: sensor.elf
	@size=$$(avr-size $< | awk 'NR == 2 {print $$1 + $$2}'); \
	echo "Application: $$size B of $(APP_MAX) B"; test $$size -le $(APP_MAX)
	avr-objcopy -O ihex -R .eeprom $< $@

$(BOOT_HEX): FORCE
	$(MAKE) -C ../bootloader bootloader.hex

# application + bootloader in one file for upload over ISP
combined.hex: sensor.hex $(BOOT_HEX)
	srec_cat sensor.hex -intel $(BOOT_HEX) -intel -crop 0x1D00 0x2000 -o $@ -intel

# ISP upload erases the whole chip, so always include the bootloader
flash: combined.hex
	$(AVRDUDE) -U flash:w:$<:i

# needed only once for a new chip
fuses:
	$(AVRDUDE) -U lfuse:w:$(LFUSE):m -U hfuse:w:$(HFUSE):m -U efuse:w:$(EFUSE):m

# sends sensor.hex to the phone, which transmits it over IR; waits for the result
# (the START symbol and other transmission settings come from the app on the phone)
send: sensor.hex
	@test -n "$(IR_IP)" || { echo "Set IR_IP=<phone address>"; exit 1; }
	@echo "Sending $< to $(IR_IP):$(IR_PORT)"
	@nc $(IR_IP) $(IR_PORT) < $< | { res=1; \
	while IFS= read -r line; do \
		echo "$$line"; case "$$line" in "OK: Sent"*|"OK: Odesl"*) res=0;; esac; \
	done; \
	test $$res = 0 || { echo "Sending failed"; exit 1; }; }

test: test_speck.c speck.c proto.c
	gcc -O1 -Wall -o test_speck test_speck.c speck.c proto.c && ./test_speck

.PHONY: all flash send fuses test clean FORCE

FORCE:

clean:
	rm -f *.elf *.hex test_speck
