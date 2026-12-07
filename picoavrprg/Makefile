# Obálka nad cmake:
#   make                      překlad -> build/picoavrprg.uf2
#   make flash                nahraje přes picotool (Pico s běžícím firmwarem se přepne do BOOTSEL
#                             samo, jinak při připojení podrž BOOTSEL) a spustí ho
#   make flash-uf2 [MOUNT=..] zkopíruje .uf2 na disk RPI-RP2/RP2350 (bez picotool)
#   make reboot               restart Pica (picotool)
#   make clean
# Wi-Fi: soubor wifi.cmake (viz wifi.cmake.example) nebo make WIFI_SSID=sit WIFI_PASSWORD=heslo
PICO_SDK_PATH ?= $(HOME)/pico/pico-sdk
PICOTOOL      ?= picotool
BUILD         ?= build
NAME           = picoavrprg
UF2            = $(BUILD)/$(NAME).uf2
MOUNT         ?= $(firstword $(wildcard /media/$(USER)/RP2350 /media/$(USER)/RPI-RP2 /run/media/$(USER)/RP2350 /run/media/$(USER)/RPI-RP2))

CMAKE_ARGS = -DPICO_SDK_PATH=$(PICO_SDK_PATH)
ifdef WIFI_SSID
CMAKE_ARGS += -DWIFI_SSID="$(WIFI_SSID)" -DWIFI_PASSWORD="$(WIFI_PASSWORD)"
endif

all: build

# Konfigurace se spustí znovu, když se změní CMakeLists nebo wifi.cmake.
$(BUILD)/Makefile: CMakeLists.txt $(wildcard wifi.cmake)
	PICO_SDK_PATH=$(PICO_SDK_PATH) cmake -S . -B $(BUILD) $(CMAKE_ARGS)

# Závislosti na zdrojácích hlídá cmake sám.
build: $(BUILD)/Makefile
	cmake --build $(BUILD) -j

flash: build
	$(PICOTOOL) load -f -x $(UF2)

flash-uf2: build
	@test -n "$(MOUNT)" || { echo "Pico v BOOTSEL se nenašlo (MOUNT=/cesta/k/disku)"; exit 1; }
	cp $(UF2) $(MOUNT)/ && sync

reboot:
	$(PICOTOOL) reboot -f

clean:
	rm -rf $(BUILD)

.PHONY: all build flash flash-uf2 reboot clean
