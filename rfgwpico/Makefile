BUILD ?= build

.PHONY: build flash test clean

# Pico SDK: ~/pico/pico-sdk or PICO_SDK_PATH; requires wifi.cmake
build:
	cmake -S . -B $(BUILD)
	cmake --build $(BUILD) -j

# Uploads and starts the firmware (the Pico may also be in BOOTSEL mode)
flash: build
	picotool load -f -x $(BUILD)/rfgwpico.uf2

# decoder is shared with ../pico
test:
	$(MAKE) -C ../pico test

clean:
	rm -rf $(BUILD)
