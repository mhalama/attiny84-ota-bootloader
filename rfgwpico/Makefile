BUILD ?= build

.PHONY: build flash test clean

# Pico SDK: ~/pico/pico-sdk nebo PICO_SDK_PATH; vyzaduje wifi.cmake
build:
	cmake -S . -B $(BUILD)
	cmake --build $(BUILD) -j

# Nahraje a spusti firmware (Pico muze byt i v BOOTSEL rezimu)
flash: build
	picotool load -f -x $(BUILD)/rfgwpico.uf2

# dekoder je spolecny s ../pico
test:
	$(MAKE) -C ../pico test

clean:
	rm -rf $(BUILD)
