MCU    = attiny84
F_CPU  = 1000000UL
CFLAGS = -mmcu=$(MCU) -DF_CPU=$(F_CPU) -I../bootloader -Os -std=gnu99 -Wall -Wextra

# Phone with the IRSendHex app and its "Ktor TCP socket" switched on.
PHONE_IP    ?= 192.168.15.60
SOCKET_PORT ?= 5555
# Device ID of the chip (see make flash ID=... in bootloader/). The app first switches the running
# program into the bootloader with it. ID= (empty) leaves that out: reset the chip by hand.
ID          ?= 0x0102

all: blink_sleep.hex
	avr-size blink_sleep.elf

SRC = main.c vbat.c

# keys.h (the Speck key of the events) is not in git
keys.h:
	@echo "keys.h is missing: copy keys.h.example and fill in your key (the same as in rfgwpico)"; exit 1

blink_sleep.elf: $(SRC) vbat.h keys.h ../bootloader/bootloader_api.h ../bootloader/event.h Makefile
	avr-gcc $(CFLAGS) -o $@ $(SRC)

blink_sleep.hex: blink_sleep.elf
	avr-objcopy -O ihex -R .eeprom $< $@

# Sends blink_sleep.hex to the phone (IRSendHex with "Ktor TCP socket" switched on), which uploads it
# over NRF24 and waits for the chip to verify it. The first line RF24ID:<id> selects NRF24 whatever
# the app has selected and names the chip to switch into its bootloader (empty: reset the chip by hand).
# The phone shows its address and port; another one: make send PHONE_IP=192.168.1.20
send: blink_sleep.hex
	@{ echo "RF24ID:$(ID)"; cat blink_sleep.hex; } | \
	nc -w 300 $(PHONE_IP) $(SOCKET_PORT) | { \
		ok=1; \
		while read -r line; do \
			echo "$$line"; \
			case "$$line" in "OK: Sent"*) ok=0;; esac; \
		done; \
		[ $$ok = 0 ] || echo "Upload failed (is the socket on at $(PHONE_IP):$(SOCKET_PORT)?)" >&2; \
		exit $$ok; \
	}

clean:
	rm -f blink_sleep.elf blink_sleep.hex

.PHONY: all send clean
