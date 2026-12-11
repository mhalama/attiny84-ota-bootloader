cmake_minimum_required(VERSION 3.13)

set(PICO_BOARD pico2_w)
if(NOT DEFINED ENV{PICO_SDK_PATH})
    set(ENV{PICO_SDK_PATH} $ENV{HOME}/pico/pico-sdk)
endif()
include($ENV{PICO_SDK_PATH}/pico_sdk_init.cmake)

project(picoavrprg C CXX ASM)
set(CMAKE_C_STANDARD 11)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

pico_sdk_init()

# Wi-Fi credentials: -DWIFI_SSID=... -DWIFI_PASSWORD=... or the wifi.cmake file
if(NOT DEFINED WIFI_SSID AND EXISTS ${CMAKE_CURRENT_LIST_DIR}/wifi.cmake)
    include(${CMAKE_CURRENT_LIST_DIR}/wifi.cmake)
endif()
if(NOT WIFI_SSID)
    message(FATAL_ERROR "WIFI_SSID is missing - create wifi.cmake from wifi.cmake.example")
endif()

add_executable(picoavrprg main.c stk500.c isp_pico.c)
target_compile_definitions(picoavrprg PRIVATE
    WIFI_SSID=\"${WIFI_SSID}\"
    WIFI_PASSWORD=\"${WIFI_PASSWORD}\"
)

target_include_directories(picoavrprg PRIVATE ${CMAKE_CURRENT_LIST_DIR})


target_link_libraries(picoavrprg
    pico_stdlib
    pico_cyw43_arch_lwip_threadsafe_background
    pico_bootrom
    hardware_spi
)

pico_enable_stdio_usb(picoavrprg 1)
pico_enable_stdio_uart(picoavrprg 0)
pico_add_extra_outputs(picoavrprg)
