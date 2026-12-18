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
BOOTLOADER = ../../bootloaderf24/bootloader

test: sensor_rx_test.c ask_rx.c sensor_msg.c speck.c ../attiny/sensor/proto.c ble_msg_test.c ble_msg.c \
		$(BOOTLOADER)/crypto.c $(BOOTLOADER)/ble.c
	@mkdir -p $(BUILD)
	gcc -O1 -Wall -Wextra -I. -o $(BUILD)/sensor_rx_test sensor_rx_test.c ask_rx.c \
		sensor_msg.c speck.c ../attiny/sensor/proto.c
	$(BUILD)/sensor_rx_test
	# the chip's Speck is built under another name: it must not clash with speck.c, and the
	# test then compares the two implementations
	gcc -O1 -Wall -Wextra -I$(BOOTLOADER) -Dspeck_encrypt=chip_speck_encrypt -c -o $(BUILD)/chip_crypto.o $(BOOTLOADER)/crypto.c
	gcc -O1 -Wall -Wextra -I. -I$(BOOTLOADER) -D__uint24=unsigned \
		-o $(BUILD)/ble_msg_test ble_msg_test.c ble_msg.c speck.c $(BOOTLOADER)/ble.c \
		$(BUILD)/chip_crypto.o
	$(BUILD)/ble_msg_test

clean:
	rm -rf $(BUILD)
