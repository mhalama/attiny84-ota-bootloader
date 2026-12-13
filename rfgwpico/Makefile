BUILD ?= build

.PHONY: build flash test clean

# Pico SDK: ~/pico/pico-sdk or PICO_SDK_PATH; requires wifi.cmake
build:
	cmake -S . -B $(BUILD)
	cmake --build $(BUILD) -j

# Uploads and starts the firmware (the Pico may also be in BOOTSEL mode)
flash: build
	picotool load -f -x $(BUILD)/rfgwpico.uf2

# host test of the decoder; the packet encoder comes from the sensor firmware
test: sensor_rx_test.c ask_rx.c sensor_msg.c speck.c ../attiny/sensor/proto.c
	@mkdir -p $(BUILD)
	gcc -O1 -Wall -Wextra -I. -o $(BUILD)/sensor_rx_test $^
	$(BUILD)/sensor_rx_test

clean:
	rm -rf $(BUILD)
