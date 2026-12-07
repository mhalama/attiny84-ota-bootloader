cmake_minimum_required(VERSION 3.13)

# Přeložit:  cmake -B build -DWIFI_SSID=sit -DWIFI_PASSWORD=heslo
#            cmake --build build        ->  build/attiny_flasher.uf2
set(PICO_BOARD pico2_w)
if (NOT DEFINED ENV{PICO_SDK_PATH} AND NOT PICO_SDK_PATH)
    message(FATAL_ERROR "Nastav PICO_SDK_PATH")
endif()
include($ENV{PICO_SDK_PATH}/external/pico_sdk_import.cmake)

project(attiny_flasher C CXX ASM)
set(CMAKE_C_STANDARD 11)
pico_sdk_init()

# Wi-Fi údaje: -DWIFI_SSID=... -DWIFI_PASSWORD=... nebo soubor wifi.cmake (není v gitu)
if (NOT DEFINED WIFI_SSID AND EXISTS ${CMAKE_CURRENT_LIST_DIR}/wifi.cmake)
    include(${CMAKE_CURRENT_LIST_DIR}/wifi.cmake)
endif()
if (NOT WIFI_SSID)
    message(FATAL_ERROR "Zadej -DWIFI_SSID=... -DWIFI_PASSWORD=... nebo vytvor wifi.cmake (viz wifi.cmake.example)")
endif()

add_executable(attiny_flasher main.c flasher.c isp_server.c isp_pico.c stk500.c nrf24.c blproto.c)
# speck.h a key.h sdílí s bootloaderem (pico/config.h má přednost před attiny/config.h)
target_include_directories(attiny_flasher PRIVATE ${CMAKE_CURRENT_LIST_DIR} ${CMAKE_CURRENT_LIST_DIR}/../attiny)
target_compile_definitions(attiny_flasher PRIVATE
    WIFI_SSID="${WIFI_SSID}" WIFI_PASSWORD="${WIFI_PASSWORD}")
target_link_libraries(attiny_flasher
    pico_stdlib pico_rand hardware_spi
    pico_cyw43_arch_lwip_threadsafe_background)
pico_enable_stdio_usb(attiny_flasher 1)
pico_enable_stdio_uart(attiny_flasher 0)
pico_add_extra_outputs(attiny_flasher)
