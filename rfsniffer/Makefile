BUILD ?= build

.PHONY: build flash test clean

# Pico SDK: ~/pico/pico-sdk or PICO_SDK_PATH; requires wifi.cmake
build:
	cmake -S . -B $(BUILD)
	cmake --build $(BUILD) -j

# Uploads and starts the firmware (the Pico may also be in BOOTSEL mode)
flash: build
	picotool load -f -x $(BUILD)/rfsniffer.uf2

# detector and decoders on the PC, no hardware needed
test:
	mkdir -p $(BUILD)
	$(CC) -Wall -Wextra -O2 -o $(BUILD)/test_detect test_detect.c detect.c ask_rx.c
	$(BUILD)/test_detect

clean:
	rm -rf $(BUILD)
