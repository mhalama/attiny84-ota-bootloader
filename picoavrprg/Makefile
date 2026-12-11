# Wrapper around cmake:
#   make                      build -> build/picoavrprg.uf2
#   make flash                uploads with picotool (a Pico with running firmware switches to BOOTSEL
#                             by itself, otherwise hold BOOTSEL while plugging it in) and starts it
#   make flash-uf2 [MOUNT=..] copies the .uf2 to the RPI-RP2/RP2350 drive (without picotool)
#   make reboot               restarts the Pico (picotool)
#   make clean
# Wi-Fi: the wifi.cmake file (see wifi.cmake.example) or make WIFI_SSID=mynetwork WIFI_PASSWORD=secret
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

# Configuration is run again when CMakeLists or wifi.cmake changes.
$(BUILD)/Makefile: CMakeLists.txt $(wildcard wifi.cmake)
	PICO_SDK_PATH=$(PICO_SDK_PATH) cmake -S . -B $(BUILD) $(CMAKE_ARGS)

# cmake tracks the source dependencies itself.
build: $(BUILD)/Makefile
	cmake --build $(BUILD) -j

flash: build
	$(PICOTOOL) load -f -x $(UF2)

flash-uf2: build
	@test -n "$(MOUNT)" || { echo "No Pico in BOOTSEL found (MOUNT=/path/to/drive)"; exit 1; }
	cp $(UF2) $(MOUNT)/ && sync

reboot:
	$(PICOTOOL) reboot -f

clean:
	rm -rf $(BUILD)

.PHONY: all build flash flash-uf2 reboot clean
