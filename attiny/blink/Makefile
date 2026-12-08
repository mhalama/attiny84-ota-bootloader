MCU    = attiny84
F_CPU  = 8000000UL
CFLAGS = -mmcu=$(MCU) -DF_CPU=$(F_CPU) -Os -Wall -Wextra -I../bootloader

# aplikace nesmi zasahovat do bootloaderu (BOOTLOADER_START = 0x1D00)
APP_MAX = 7424
BOOT_HEX = ../bootloader/bootloader.hex

# sitovy programator picoavrprg
PICO_IP    = 192.168.15.125
PORT       = net:$(PICO_IP):4242
PROGRAMMER = stk500v1
AVRDUDE    = avrdude -c $(PROGRAMMER) -p t84 -P $(PORT)

# telefon s aplikaci IRSendHex (adresu a port ukazuje na obrazovce)
IR_IP   = 192.168.15.60
IR_PORT = 5555

all: blink.hex

blink.elf: blink.c ../bootloader/bootloader_api.h Makefile
	avr-gcc $(CFLAGS) -o $@ $<

# blink.hex je urceny pro nahrani pres IR
blink.hex: blink.elf
	@size=$$(avr-size $< | awk 'NR == 2 {print $$1 + $$2}'); \
	echo "Aplikace: $$size B z $(APP_MAX) B"; test $$size -le $(APP_MAX)
	avr-objcopy -O ihex -R .eeprom $< $@

$(BOOT_HEX): FORCE
	$(MAKE) -C ../bootloader bootloader.hex

# aplikace + bootloader v jednom souboru pro nahrani pres ISP
combined.hex: blink.hex $(BOOT_HEX)
	srec_cat blink.hex -intel $(BOOT_HEX) -intel -crop 0x1D00 0x2000 -o $@ -intel

# ISP nahrani maze cely cip, proto vzdy i s bootloaderem
flash: combined.hex
	$(AVRDUDE) -U flash:w:$<:i

# posle blink.hex do telefonu, ten ho odvysila pres IR; ceka na vysledek
# (START symbol a ostatni nastaveni vysilani se berou z aplikace v telefonu)
send: blink.hex
	@test -n "$(IR_IP)" || { echo "Zadej IR_IP=<adresa telefonu>"; exit 1; }
	@echo "Posilam $< na $(IR_IP):$(IR_PORT)"
	@nc $(IR_IP) $(IR_PORT) < $< | { res=1; \
	while IFS= read -r line; do \
		echo "$$line"; case "$$line" in "OK: Odesl"*) res=0;; esac; \
	done; \
	test $$res = 0 || { echo "Odeslani se nezdarilo"; exit 1; }; }

clean:
	rm -f blink.elf blink.hex combined.hex

FORCE:

.PHONY: all flash send clean FORCE
