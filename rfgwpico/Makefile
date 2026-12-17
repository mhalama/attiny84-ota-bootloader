BUILD ?= build

.PHONY: build flash test clean

# Pico SDK: ~/pico/pico-sdk or PICO_SDK_PATH; requires wifi.cmake
build:
	cmake -S . -B $(BUILD)
	cmake --build $(BUILD) -j

# Uploads and starts the firmware (the Pico may also be in BOOTSEL mode)
flash: build
	picotool load -f -x $(BUILD)/rfgwpico.uf2

# host tests: the 433 MHz decoder (the packet encoder comes from the sensor firmware)
# and the BLE log messages
BLINK_SLEEP = ../../bootloaderf24/blink_sleep
BOOTLOADER = ../../bootloaderf24/bootloader

test: sensor_rx_test.c ask_rx.c sensor_msg.c speck.c ../attiny/sensor/proto.c ble_msg_test.c ble_msg.c \
		$(BLINK_SLEEP)/event.c $(BOOTLOADER)/ble.c
	@mkdir -p $(BUILD)
	gcc -O1 -Wall -Wextra -I. -o $(BUILD)/sensor_rx_test sensor_rx_test.c ask_rx.c \
		sensor_msg.c speck.c ../attiny/sensor/proto.c
	$(BUILD)/sensor_rx_test
	gcc -O1 -Wall -Wextra -I. -I$(BLINK_SLEEP) -I$(BOOTLOADER) -D__uint24=unsigned \
		-o $(BUILD)/ble_msg_test ble_msg_test.c ble_msg.c speck.c $(BLINK_SLEEP)/event.c \
		$(BOOTLOADER)/ble.c
	$(BUILD)/ble_msg_test

clean:
	rm -rf $(BUILD)
