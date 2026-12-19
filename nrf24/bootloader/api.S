; Jump table at a fixed address (API_ADDR in the Makefile) through which the
; application calls bootloader code. Slot numbers are a public interface:
; only append, never reorder. See bootloader_api.h.
#define SLOTS 15          /* 14 function slots and the device ID; the table is full */

#ifndef DEVICE_ID
#define DEVICE_ID 0x0100
#endif

    .section .apitable, "ax", @progbits
    .global __api_table
__api_table:
    rjmp nrf24_init             ; 0
    rjmp nrf24_receive          ; 1
    rjmp nrf24_send             ; 2
    rjmp nrf24_off              ; 3
    rjmp ble_advertise          ; 4
    rjmp ble_decode_frame       ; 5
    rjmp ble_crc16_update       ; 6
    rjmp ble_crc24              ; 7
    rjmp ble_whiten             ; 8
    rjmp ble_reverse_bits       ; 9
    rjmp speck_encrypt          ; 10
    rjmp event_build            ; 11
    rjmp ack_build              ; 12
    rjmp ack_check              ; 13
    .rept SLOTS - 1 - (. - __api_table) / 2
    ret                         ; unused slot
    .endr
    .word DEVICE_ID             ; slot 14: data, not code
    .word 0xB103                ; 0xB1 = table present, 03 = API version
