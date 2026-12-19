MCU    = attiny84
F_CPU  = 8000000UL
CFLAGS = -mmcu=$(MCU) -DF_CPU=$(F_CPU) -Os -Wall -Wextra -I../bootloader

# the application must not reach into the bootloader (BOOTLOADER_START = 0x1D00)
APP_MAX = 7424
BOOT_HEX = ../bootloader/bootloader.hex

# network programmer picoavrprg
PICO_IP    = 192.168.15.125
PORT       = net:$(PICO_IP):4242
PROGRAMMER = stk500v1
AVRDUDE    = avrdude -c $(PROGRAMMER) -p t84 -P $(PORT)

# phone with the IRSendHex app (it shows the address and port on screen)
IR_IP   = 192.168.15.60
IR_PORT = 5555

all: blink.hex

blink.elf: blink.c ../bootloader/bootloader_api.h Makefile
	avr-gcc $(CFLAGS) -o $@ $<

# blink.hex is meant for upload over IR
blink.hex: blink.elf
	@size=$$(avr-size $< | awk 'NR == 2 {print $$1 + $$2}'); \
	echo "Application: $$size B of $(APP_MAX) B"; test $$size -le $(APP_MAX)
	avr-objcopy -O ihex -R .eeprom $< $@

$(BOOT_HEX): FORCE
	$(MAKE) -C ../bootloader bootloader.hex

# application + bootloader in one file for upload over ISP
combined.hex: blink.hex $(BOOT_HEX)
	srec_cat blink.hex -intel $(BOOT_HEX) -intel -crop 0x1D00 0x2000 -o $@ -intel

# ISP upload erases the whole chip, so always include the bootloader
flash: combined.hex
	$(AVRDUDE) -U flash:w:$<:i

# sends blink.hex to the phone, which transmits it over IR; waits for the result
# (the START symbol and other transmission settings come from the app on the phone)
send: blink.hex
	@test -n "$(IR_IP)" || { echo "Set IR_IP=<phone address>"; exit 1; }
	@echo "Sending $< to $(IR_IP):$(IR_PORT)"
	@nc $(IR_IP) $(IR_PORT) < $< | { res=1; \
	while IFS= read -r line; do \
		echo "$$line"; case "$$line" in "OK: Sent"*|"OK: Odesl"*) res=0;; esac; \
	done; \
	test $$res = 0 || { echo "Sending failed"; exit 1; }; }

clean:
	rm -f blink.elf blink.hex combined.hex

FORCE:

.PHONY: all flash send clean FORCE
