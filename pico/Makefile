# Obálka nad cmake:
#   make                      překlad -> build/attiny_flasher.uf2
#   make flash                nahraje přes picotool (Pico běžící firmware se přepne do BOOTSEL
#                             sama, jinak ho přidrž BOOTSEL při připojení) a spustí ho
#   make flash-uf2 [MOUNT=..] zkopíruje .uf2 na disk RPI-RP2/RP2350 (bez picotool)
#   make reboot               restart Pica (picotool)
#   make clean
# Wi-Fi: soubor wifi.cmake (viz wifi.cmake.example) nebo make WIFI_SSID=sit WIFI_PASSWORD=heslo
PICO_SDK_PATH ?= $(HOME)/pico/pico-sdk
PICOTOOL      ?= picotool
BUILD         ?= build
NAME           = attiny_flasher
UF2            = $(BUILD)/$(NAME).uf2
MOUNT         ?= $(firstword $(wildcard /media/$(USER)/RP2350 /media/$(USER)/RPI-RP2 /run/media/$(USER)/RP2350 /run/media/$(USER)/RPI-RP2))

CMAKE_ARGS = -DPICO_SDK_PATH=$(PICO_SDK_PATH)
ifdef WIFI_SSID
CMAKE_ARGS += -DWIFI_SSID=$(WIFI_SSID) -DWIFI_PASSWORD=$(WIFI_PASSWORD)
endif

all: $(UF2)

# Konfigurace se spustí znovu, když se změní CMakeLists nebo Wi-Fi údaje.
$(BUILD)/Makefile: CMakeLists.txt $(wildcard wifi.cmake)
	PICO_SDK_PATH=$(PICO_SDK_PATH) cmake -S . -B $(BUILD) $(CMAKE_ARGS)

$(UF2): $(BUILD)/Makefile $(wildcard *.c *.h) $(wildcard ../attiny/speck.h ../attiny/key.h)
	cmake --build $(BUILD) -j

flash: $(UF2)
	$(PICOTOOL) load -f -x $(UF2)

flash-uf2: $(UF2)
	@test -n "$(MOUNT)" || { echo "Pico v BOOTSEL se nenašlo (MOUNT=/cesta/k/disku)"; exit 1; }
	cp $(UF2) $(MOUNT)/ && sync

reboot:
	$(PICOTOOL) reboot -f

clean:
	rm -rf $(BUILD)

.PHONY: all flash flash-uf2 reboot clean
