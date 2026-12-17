cmake_minimum_required(VERSION 3.13)

set(PICO_BOARD pico_w)          # Pico W (RP2040)
if(NOT DEFINED ENV{PICO_SDK_PATH})
    set(ENV{PICO_SDK_PATH} $ENV{HOME}/pico/pico-sdk)
endif()
include($ENV{PICO_SDK_PATH}/pico_sdk_init.cmake)

project(rfgwpico C CXX ASM)
set(CMAKE_C_STANDARD 11)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

pico_sdk_init()

# Wi-Fi and MQTT settings: wifi.cmake (not in git)
if(NOT EXISTS ${CMAKE_CURRENT_LIST_DIR}/wifi.cmake)
    message(FATAL_ERROR "wifi.cmake is missing - create it from wifi.cmake.example")
endif()
include(${CMAKE_CURRENT_LIST_DIR}/wifi.cmake)

if(NOT MQTT_TOPIC)
    set(MQTT_TOPIC "rfgwpico")
endif()
if(NOT DEFINED MQTT_HA_PREFIX)
    set(MQTT_HA_PREFIX "homeassistant")
endif()
if("${MQTT_HEARTBEAT_S}" STREQUAL "")
    set(MQTT_HEARTBEAT_S 60)
endif()

add_executable(rfgwpico main.c mqtt.c ha.c ask_rx.c sensor_msg.c speck.c ble_rx.c ble_tx.c ble_msg.c)

target_compile_definitions(rfgwpico PRIVATE MQTT_HEARTBEAT_S=${MQTT_HEARTBEAT_S})
foreach(var WIFI_SSID WIFI_PASSWORD MQTT_URI MQTT_USER MQTT_PASSWORD MQTT_TOPIC MQTT_HA_PREFIX)
    target_compile_definitions(rfgwpico PRIVATE "${var}=\"${${var}}\"")
endforeach()

# local directory first, so that the lwipopts.h here is used
target_include_directories(rfgwpico PRIVATE ${CMAKE_CURRENT_LIST_DIR})

target_link_libraries(rfgwpico
    pico_stdlib
    pico_cyw43_arch_lwip_threadsafe_background
    pico_lwip_mqtt
    pico_multicore
    pico_unique_id
    pico_btstack_ble
    pico_btstack_cyw43
    hardware_watchdog
)

pico_enable_stdio_usb(rfgwpico 1)
pico_enable_stdio_uart(rfgwpico 0)
pico_add_extra_outputs(rfgwpico)

# Experiment: BLE scan next to Wi-Fi (see ble_scan.c)
add_executable(ble_scan ble_scan.c)
foreach(var WIFI_SSID WIFI_PASSWORD)
    target_compile_definitions(ble_scan PRIVATE "${var}=\"${${var}}\"")
endforeach()
target_include_directories(ble_scan PRIVATE ${CMAKE_CURRENT_LIST_DIR})
target_link_libraries(ble_scan
    pico_stdlib
    pico_cyw43_arch_lwip_threadsafe_background
    pico_btstack_ble
    pico_btstack_cyw43
)
pico_enable_stdio_usb(ble_scan 1)
pico_enable_stdio_uart(ble_scan 0)
pico_add_extra_outputs(ble_scan)
