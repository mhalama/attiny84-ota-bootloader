.global main

; ============================================================================
; RF bootloader for the ATTINY84
; ============================================================================
; Data reception uses the RH_ASK technique (RadioHead library), rewritten in assembler.
; The goal is a compact bootloader, therefore:
;  - it is implemented in assembler
;  - timer interrupts are not used, to avoid problems with the vector table
;    (the user program will want to own it); the timer is still used
;    for timing, but by busy-waiting in a loop
;
; Programming (this code) could be started from an interrupt, on a falling
; edge on the IR receiver input. Here we find out whether it really is a
; transmission for us - carrier 01010101 and a specific START word. If the START
; word does not arrive within the timeout, we end the interrupt and the original program continues.
; Once we start rewriting, we assume a RESET after completion.
;
; The link is one-way (no ACK), reliability is provided by REPETITION on the
; transmitter side: either send each message several times in a row, or (better)
; send the whole program several times over. The receiver:
;  - silently drops a bad message (invalid symbol, invalid address, index 0,
;    wrong CRC) and searches for the next START symbol
;  - starts a transfer only with a message carrying the FIRST MESSAGE flag (bit 7 in ZH);
;    its index gives the total number of pages. Without the flag the receiver could
;    "catch on" in the middle of the program and upload only its end.
;  - after the start accepts only the message with the expected index; all others
;    (duplicates, messages from another repetition round) are ignored and it keeps waiting
;  - until the first page is written, the original application stays untouched
;  - if after writing has started the expected page does not arrive within RX_TIMEOUT_UNITS
;    x 32.8 s, the program in flash is incomplete: the whole application part of
;    flash is erased and the watchdog performs a RESET - the CPU then "walks" through
;    the empty flash (0xFFFF) to the bootloader and the transfer can be repeated from the start.
;
; The page address from the header is checked: it must be page aligned
; and lie below BOOTLOADER_START - the bootloader never overwrites itself.
;
; Between messages the transmitter must leave a gap for the page write (the CPU
; is stalled for ~9 ms during it) and send a new preamble.
;
; Message format (one message = one flash page):
;   START symbol, ZH, ZL (page address), message index (decreases by 1,
;   the last page has index 1), 64 data bytes, CRC
;   ZH bit 7 = flag of the first message of the program (index = number of pages)
; CRC-8/Maxim is computed over the header and data; after including the received
; CRC byte the result must be 0.
;
; Each byte is sent as two 6-bit symbols (4b -> 6b encoding, see the
; nibbles table), i.e. 12 bits per byte. Each bit is sampled 8 times,
; an integrator decides its value, a software PLL (ramp) keeps
; synchronization - see RH_ASK.cpp from RadioHead.
; ============================================================================

#include <avr/io.h>

; ----------------------------------------------------------------------------
; Register usage
; r0 - r15 reserved for packet encoding with the Speck cipher; the exception
; is r0:r1, which the SPM instruction requires as the data word.
; ----------------------------------------------------------------------------
; WARNING: comments on #define lines must be C-style /* */ - the preprocessor removes them;
; a comment after a semicolon would be inserted at the point of use and "eat" the rest of the line
#define SPM_WORD_LOW r0             /* low byte of the word for SPM */
#define SPM_WORD_HIGH r1            /* high byte of the word for SPM */
#define ZERO r2                     /* constant zero */
#define RX_LAST_PIN_STATE r15       /* state of the RX pin from the previous sample */
#define RX_BITS_COUNT_REMAINS r16   /* bits remaining to complete 12 */
#define RX_BUF_LEN r17              /* message state counter (see receive_data) */
#define RX_INTEGRATOR r18           /* number of "1" samples in the current bit (out of 8) */
#define RX_PLL_RAMP r19             /* software PLL ramp (0..159) */
#define RX_BITS_LOW r20             /* last 12 received bits - low part */
#define RX_BITS_HIGH r21            /* last 12 received bits - high part */
#define RX_PAGES_REMAIN r22         /* pages still expected; 0 = nothing written to flash yet */
#define CRC r23                     /* running CRC of the message */
#define TMP1 r24                    /* temporary / function call parameter */
#define TMP2 r25                    /* temporary - scratch */
#define RX_MSG_INDEX r26            /* index of the message being received (valid only after the CRC check) */
#define RX_TIMEOUT_CNT r27          /* timeout of a transfer in progress - remaining units of 32.8 s */
#define RX_TIMEOUT_BITS r28         /* r29:r28 - received bit counter for the timeout (adiw) */
; Z pointer holds the address for flash programming (SPM)
#define ZL r30
#define ZH r31

; Start symbol - each device should have its own; set at build time
; (make START_SYMBOL=0x....), the default is "FU"
#ifndef START_SYMBOL
#define START_SYMBOL 0x4655
#endif
#if START_SYMBOL < 0 || START_SYMBOL > 0xFFFF
#error "START_SYMBOL must be a 16-bit number"
#endif

; flag of the first message of the program - bit in ZH (address is always < 0x2000, the bit is free)
#define FIRST_MSG_BIT 7

; Timeout of a transfer in progress in units of 65536 bits = 32.8 s (1 - 255).
; Must be longer than one whole repetition round of the program on the transmitter side
; (8 kB program = approx. 52 s).
#define RX_TIMEOUT_UNITS 4

; ATTINY84 flash page size in bytes
#define SPM_PAGE_LEN 64

; start of the bootloader in flash (byte address) - must not be written to
; WARNING: must be a multiple of 256 - the address checks compare only the high byte
#define BOOTLOADER_START 0x1d00
#if (BOOTLOADER_START & 0xFF) != 0
#error "BOOTLOADER_START must be a multiple of 256"
#endif

; timing - calculated with calctimer.c (CPU 8 MHz)
#define TIMER_PRESCALER 2           /* clk/8 -> 1 tick = 1 uS */
/* Sample period in us. Nominally 62.5, but the prescaler runs freely, so 62 gives
 * exactly 496 us per bit; on a real chip the signal had 514 us and reception failed.
 * In measurements 63 - 66 worked, 62 and 67 failed. */
#define TIMER_READ_NTICKS 64
#define TIMER_WRITE_HALF_NTICKS 250 /* x2 = 500 uS is how long the transmitting side holds a bit (not used here) */

; RX pin - the pin is an input after reset, no need to set DDR
#define RH_ASK_RX_PIN PINB
#define RH_ASK_RX_BIT PB2

.macro RESET_TIMER
    out _SFR_IO_ADDR(TCNT0), ZERO
.endm

.macro DEBUG_LED_ON
    sbi _SFR_IO_ADDR(PORTB), PB1 ; DEBUG LED
.endm

.macro DEBUG_LED_OFF
    cbi _SFR_IO_ADDR(PORTB), PB1 ; DEBUG LED
.endm

; timed sequence per the datasheet: set WDCE+WDE and write 0 within 4 cycles
; uses TMP1 and ZERO
.macro DISABLE_WATCHDOG
    wdr
    in TMP1, _SFR_IO_ADDR(WDTCSR)
    ori TMP1, (1<<WDCE)|(1<<WDE)
    out _SFR_IO_ADDR(WDTCSR), TMP1
    out _SFR_IO_ADDR(WDTCSR), ZERO
.endm

main:
    rjmp start          ; rjmp reaches thanks to wrap-around over the whole 8K flash

; --------------- MAIN ---------------

.org BOOTLOADER_START

; ------------------------------- JUMP TABLE --------------------------------
; Fixed entry points for the application (see bootloader_api.h). The order must not
; change, add new entries only at the end. Each entry is one word.
    rjmp start          ; +0  0x1D00  start the bootloader
    rjmp api_ir_init    ; +1  0x1D02  set up launch message detection
    rjmp api_ir_sample  ; +2  0x1D04  process one sample

start:
    wdr

    clr ZERO

    out _SFR_IO_ADDR(MCUSR), ZERO   ; clear reset flags (required before disabling the WDT)

    DISABLE_WATCHDOG

    ; The application may have used Timer1 for launch message detection; the new
    ; program is entered without a reset, so stop it and disable its interrupts
    out _SFR_IO_ADDR(TIMSK1), ZERO
    out _SFR_IO_ADDR(TCCR1B), ZERO

    ldi r16, hi8(RAMEND)            ; stack initialization
    out _SFR_IO_ADDR(SPH), r16
    ldi r16, lo8(RAMEND)
    out _SFR_IO_ADDR(SPL), r16

    cli

    sbi _SFR_IO_ADDR(DDRB), 1           ; debug LED - output

; startup blinking (2x long flash + two short blinks, about 1.5 s)
; failed_delay uses and does not restore r18, r19, r20 - not a problem here yet
    ldi TMP1, 2
start_blinker:
    DEBUG_LED_ON
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    DEBUG_LED_OFF
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    rcall failed_delay
    DEBUG_LED_ON
    rcall failed_delay
    DEBUG_LED_OFF
    rcall failed_delay
    DEBUG_LED_ON
    rcall failed_delay
    DEBUG_LED_OFF
    rcall failed_delay
    dec TMP1
    brne start_blinker

    DEBUG_LED_ON                        ; debug LED - reception running

; timer 0 initialization - normal mode, only counting 0-255, no interrupts
    ldi TMP1, TIMER_PRESCALER
    out _SFR_IO_ADDR(TCCR0A), ZERO
    out _SFR_IO_ADDR(TIMSK0), ZERO
    out _SFR_IO_ADDR(OCR0A),  ZERO
    out _SFR_IO_ADDR(TCCR0B), TMP1      ; prescaler; this starts the timer
    RESET_TIMER

    clr RX_PAGES_REMAIN                 ; pages to write - set by the first page
main_loop:
    rcall receive_data                  ; receive and write the next page
    rjmp main_loop

; ----------------------------- READING without interrupts -----------------------------
; We read the RX pin every 64 uS (see TIMER_READ_NTICKS) - busy-waiting for the time,
; because the code runs in the bootloader and using interrupts is problematic
; (the user program will want them).
;
; T flag = _rxActive: 0 = searching for the START symbol, 1 = receiving a message.
;
; RX_BUF_LEN serves as the message reception state:
;   0xFF   -> waiting for header byte 1 (ZH - high byte of the page address)
;   0xFE   -> waiting for header byte 2 (ZL - low byte of the page address)
;   0xFD   -> waiting for header byte 3 (message index, decreasing to 1)
;   65 - 2 -> page data bytes (64 bytes)
;   1      -> CRC byte
;
; Returns: after successfully receiving and writing one complete page, or after
; dropping a bad / unexpected message - in both cases the caller calls
; receive_data again.
; On timeout of a transfer in progress it jumps to failed (no return), after the
; last page it jumps directly into the uploaded program.

; software PLL constants - values from RadioHead RH_ASK
#define RH_ASK_RAMP_TRANSITION 80   /* half of the ramp */
#define RH_ASK_RX_RAMP_LEN 160      /* ramp length = 8 samples of 20 */
#define RH_ASK_RAMP_INC 20          /* basic ramp step per sample */
#define RH_ASK_RAMP_ADJUST 9        /* ramp correction on a detected edge */

; ------------------------------------------------
; RECEIVE DATA
; r24 is used as a temporary for the current pin state
; r25 is a helper used to rebuild a byte from two 4-bit nibbles
receive_data:
    clr RX_INTEGRATOR
    clr RX_PLL_RAMP
    clr RX_BITS_LOW                     ; so that old bits do not create a false START
    clr RX_BITS_HIGH
    in RX_LAST_PIN_STATE, _SFR_IO_ADDR(RH_ASK_RX_PIN)
    clt                                 ; T = _rxActive = false

wait_for_next_read_timer_tick:
    in r24, _SFR_IO_ADDR(TCNT0)
    cpi r24, TIMER_READ_NTICKS
    brcs wait_for_next_read_timer_tick

    RESET_TIMER

    in r24, _SFR_IO_ADDR(RH_ASK_RX_PIN) ; current PIN state
    sbrc r24, RH_ASK_RX_BIT
    inc RX_INTEGRATOR                   ; vote on the bit value

if_edge_change:
        eor RX_LAST_PIN_STATE, r24      ; nonzero RX bit = pin state changed
        sbrs RX_LAST_PIN_STATE, RH_ASK_RX_BIT
        rjmp always_inc_pll
    edge_change_detected: ; (rxSample != _rxLastSample)
        ; the edge came earlier/later than expected - adjust the ramp;
        ; together with +20 below: retard = +11, advance = +29 (as in RH_ASK)
        cpi RX_PLL_RAMP, RH_ASK_RAMP_TRANSITION
        brlo pll_retard
    pll_advance:
        subi RX_PLL_RAMP, -RH_ASK_RAMP_ADJUST ; note --x -> +x
        rjmp always_inc_pll
    pll_retard:
        subi RX_PLL_RAMP, RH_ASK_RAMP_ADJUST

    always_inc_pll: ; basic ramp step - always happens, +20
        subi RX_PLL_RAMP, -RH_ASK_RAMP_INC ; note --x -> +x
edge_endif:

    mov RX_LAST_PIN_STATE, r24 ; store the current pin state for the next sample

if_ramp:
    cpi RX_PLL_RAMP, RH_ASK_RX_RAMP_LEN
if_ramp_not_finished:
    brlo wait_for_next_read_timer_tick
if_ramp_finished: ; (_rxPllRamp >= RH_ASK_RX_RAMP_LEN) - we have a whole bit
    ; rxBits >>= 1 - in the original RH_ASK
    ; we have it reversed compared to RH_ASK: rxBits <<= 1
    lsl RX_BITS_LOW
    rol RX_BITS_HIGH

    cpi RX_INTEGRATOR, 5 ; if (_rxIntegrator >= 5) - most of the 8 samples were 1
    brlo not_adding_one
    ori RX_BITS_LOW, 0x01 ; set the lowest bit - opposite to RH_ASK
not_adding_one:
    subi RX_PLL_RAMP, RH_ASK_RX_RAMP_LEN ; _rxPllRamp -= RH_ASK_RX_RAMP_LEN
    clr RX_INTEGRATOR ; prepare RX_INTEGRATOR for the next bit vote

    ; --- timeout of a transfer in progress: count received bits (2000 per second) ---
    ; runs only while flash is partially written; the counter is cleared by each page write
    ; (none of tst, adiw, dec changes the T flag)
    tst RX_PAGES_REMAIN
    breq timeout_endif
    adiw RX_TIMEOUT_BITS, 1
    brne timeout_endif
    dec RX_TIMEOUT_CNT
    brne timeout_endif
    rjmp failed         ; the expected page did not arrive - erase everything and start over
timeout_endif:

if_rx_active:
    brts rx_is_active ; we cannot branch straight to rx_is_not_active here, it is too far
    rjmp rx_is_not_active
    rx_is_active:
        dec RX_BITS_COUNT_REMAINS
        brne wait_for_next_read_timer_tick
    all_12_bits_read: ; _rxBitCount == 12 - we have two 6-bit symbols
    ; uint8_t this_byte = (symbol_6to4(_rxBits & 0x3f)) << 4 | symbol_6to4(_rxBits >> 6);

    andi RX_BITS_HIGH, 0xF ; clear leftovers from before and keep only the 4 low bits

    mov r24, RX_BITS_LOW
    andi r24, 0x3F ; keep only the low 6 bits - the symbol sent later

    rcall code_to_nibble
    sbrc r24, 4    ; 0x10 = invalid symbol - drop the message right away
    rjmp rx_error
    mov r25, r24   ; low nibble of the resulting byte

    ; shift the top two bits of RX_BITS_LOW into the low 2 bits of RX_BITS_HIGH
    lsl RX_BITS_LOW
    rol RX_BITS_HIGH
    lsl RX_BITS_LOW
    rol RX_BITS_HIGH

    mov r24, RX_BITS_HIGH ; the symbol sent earlier - high nibble
    rcall code_to_nibble
    sbrc r24, 4    ; 0x10 = invalid symbol - drop the message right away
    rjmp rx_error
    swap r24
    or r25, r24 ; r25 now holds the complete rebuilt byte

    mov r24, r25
    rcall calc_crc ; add the byte to the CRC; r24 is then free again

    ; --- header state machine driven by RX_BUF_LEN (see description above) ---
    cpi RX_BUF_LEN, 0xFF ; nothing read yet - header byte 1
    brne after_header_1
    mov ZH, r25          ; high byte of the page address
    rjmp continue_next_byte ; also decrements RX_BUF_LEN

after_header_1:
    cpi RX_BUF_LEN, 0xFE ; is it the second header byte?
    brne after_header_Z
    mov ZL, r25          ; low byte of the page address
    ; address check: page aligned and below the bootloader
    andi r25, SPM_PAGE_LEN - 1
    brne goto_rx_error
    mov r24, ZH          ; ZH without the first message flag (r24 is free here)
    andi r24, ~(1 << FIRST_MSG_BIT) & 0xFF
    cpi r24, hi8(BOOTLOADER_START)
    brsh goto_rx_error
    rjmp continue_next_byte ; also decrements RX_BUF_LEN

after_header_Z:
    cpi RX_BUF_LEN, 0xFD ; is it the third header byte - the message index?
    brne after_header_done

    tst r25              ; index 0 is invalid (the last page has index 1)
    breq goto_rx_error

    ; only remember the index - it is evaluated after the CRC check
    ; (message_is_correct), the header is not trustworthy yet. Even a message
    ; with an unexpected index is read to the end, so that we stay in sync
    ; and its data does not create a false START symbol.
    mov RX_MSG_INDEX, r25
    ldi RX_BUF_LEN, 66 ; 64 bytes page + 1 CRC + 1 because it is decremented in a moment
    rjmp continue_next_byte
goto_rx_error:
    rjmp rx_error        ; bad header

after_header_done:                        ; header is complete - page data bytes
    sbrc RX_BUF_LEN, 0                    ; odd counter (65, 63, ...) = first byte of a word
    rjmp not_word_aligned_have_first_byte
    mov SPM_WORD_HIGH, r25                ; we have a complete word - store it
    ldi r25, (1 << SPMEN)                 ; SPM: write the word into the temporary page buffer
    out _SFR_IO_ADDR(SPMCSR), r25
    spm                                   ; bits Z[5:1] select the word in the buffer
    rjmp prepare_read_next_data_byte
not_word_aligned_have_first_byte:
    mov SPM_WORD_LOW, r25
prepare_read_next_data_byte:
    adiw ZL, 1                            ; advance Z to the next byte in the page
    ; note: the CRC byte (RX_BUF_LEN == 1, odd) also passes here - it is
    ; harmlessly written only to SPM_WORD_LOW; Z is then page start + 65
continue_next_byte:
    dec RX_BUF_LEN
    breq buffer_is_completely_read
    ldi RX_BITS_COUNT_REMAINS, 12         ; next byte = next 12 bits
    rjmp wait_for_next_read_timer_tick
buffer_is_completely_read:
    tst CRC ; after including the received CRC byte the CRC must be 0
    breq message_is_correct

rx_error:
    ; Bad or unexpected message - silently drop it, the transmitter will repeat it.
    ; The temporary page buffer may be (partially) filled and each word in it
    ; can be written only once - it must be cleared before the next attempt.
    ldi TMP1, (1 << CTPB) | (1 << SPMEN)
    out _SFR_IO_ADDR(SPMCSR), TMP1
    spm
    ret ; back to main_loop - receive_data starts searching for the START symbol again

failed:
    ; Timeout of a transfer in progress - the program in flash is incomplete.
    ; Erase the whole application part (from page 0 up to the bootloader) and keep
    ; only the bootloader so it can try again. After reset the CPU "walks" through
    ; the erased flash (0xFFFF) to the bootloader.
    clr ZL
    clr ZH
    cli                             ; should already be the case - just to be sure

clean_failed_program:
    DEBUG_LED_ON

    rcall failed_delay              ; blink so that the failure is visible

    ldi TMP1, (1 << PGERS) | (1 << SPMEN) ; erase the page at address Z
    out _SFR_IO_ADDR(SPMCSR), TMP1
    spm
    rcall wait_for_flash            ; uses and does not restore TMP1 (r24)

    DEBUG_LED_OFF

    ldi TMP1, SPM_PAGE_LEN
    add ZL, TMP1
    adc ZH, ZERO                    ; Z = next page
    cpi ZH, hi8(BOOTLOADER_START)   ; the bootloader sits here, we must not write there
    brlo clean_failed_program

    ; erased - arm the watchdog and wait for the RESET (in ~2 s)
    ldi TMP1, (1 << WDCE) | (1 << WDE)
    ldi TMP2, (1 << WDE) | (1 << WDP2) | (1 << WDP1) | (1 << WDP0)
    out _SFR_IO_ADDR(WDTCSR), TMP1
    out _SFR_IO_ADDR(WDTCSR), TMP2
    wdr

wait_for_watchdog_reset:
    ; infinite loop; WARNING: this avr-as assembles "rjmp ." as a jump
    ; to the FOLLOWING instruction, so a label is required
    rjmp wait_for_watchdog_reset

; delay of approx. 50 ms at 8 MHz
; uses and does not restore r18, r19, r20
failed_delay:
    ldi  r18, 3
    ldi  r19, 8
    ldi  r20, 120
failed_delay_L1:
    dec  r20
    brne failed_delay_L1
    dec  r19
    brne failed_delay_L1
    dec  r18
    brne failed_delay_L1
    ret

message_is_correct: ; write the prepared page to flash
    clt ; _rxActive = false
    ; Z is now page start + 65 (64 data bytes + CRC byte),
    ; move it back to the page start (sbiw can subtract at most 63)
    sbiw ZL, 63
    sbiw ZL, 2

    ; every message with a correct CRC (repeated ones too) toggles the LED - shows that
    ; data is arriving; writing 1 to PINx toggles the output
    sbi _SFR_IO_ADDR(PINB), PB1

    ; CRC matches - only now we trust the header and decide whether we want the message
    tst RX_PAGES_REMAIN
    brne expect_next_message
    ; transfer not started yet: accept only a message with the first message flag
    sbrs ZH, FIRST_MSG_BIT
    rjmp rx_error
    rjmp message_accepted
expect_next_message:
    ; transfer running: accept only the expected index, ignore the others (duplicates,
    ; another repetition round including the re-sent first message)
    cp RX_PAGES_REMAIN, RX_MSG_INDEX
    breq message_accepted
    rjmp rx_error
message_accepted:
    andi ZH, ~(1 << FIRST_MSG_BIT) & 0xFF ; remove the flag from the address
    ; For the first message this sets the page count, for later ones the value is the same.
    ; From now on RX_PAGES_REMAIN != 0 = flash is partially written.
    mov RX_PAGES_REMAIN, RX_MSG_INDEX
    ; new page = new timeout
    clr RX_TIMEOUT_BITS
    clr r29
    ldi RX_TIMEOUT_CNT, RX_TIMEOUT_UNITS

    ldi TMP1, (1 << PGERS) | (1 << SPMEN) ; erase page
    out _SFR_IO_ADDR(SPMCSR), TMP1
    spm
    rcall wait_for_flash

    ldi TMP1, (1 << PGWRT) | (1 << SPMEN) ; write the temporary buffer into the page
    out _SFR_IO_ADDR(SPMCSR), TMP1
    spm
    rcall wait_for_flash

    dec RX_PAGES_REMAIN
    breq bootloader_finished_properly
    ret ; back to main_loop - continue with the next message

; busy-wait until flash finishes the current SPM operation
; uses and does not restore TMP1 (r24)
wait_for_flash:
    in TMP1, _SFR_IO_ADDR(SPMCSR)
    sbrc TMP1, SPMEN ; is SPMEN still 1?
    rjmp wait_for_flash
    ret

bootloader_finished_properly:
    ; And that is the end, ladies and gentlemen, we say goodbye and leave for the loaded program
    ldi  ZL, 0
    ldi  ZH, 0
    ijmp ; jump to address 0 - farewell, until next time

rx_is_not_active:
    ; while we are only here, we can still return to the original code -
    ; flash has not been touched yet; wait until the last 12 received
    ; bits form the START symbol
    cpi RX_BITS_LOW, lo8(START_SYMBOL) ; 'U'
    brne endif_ramp ; not yet - wait_for_next_read_timer_tick is too far for brne

    cpi RX_BITS_HIGH, hi8(START_SYMBOL) ; 'F'
    brne endif_ramp ; not yet - wait_for_next_read_timer_tick is too far for brne

    ; hooray, activate reading, but there is no way back now
    set_active_state:
        set ; set the T bit -> _rxActive = true
        clr CRC ; prepare the CRC for the message
        ldi RX_BITS_COUNT_REMAINS, 12
        ldi RX_BUF_LEN, 0xFF ; state: waiting for header byte 1 (ZH)

endif_ramp:
    rjmp wait_for_next_read_timer_tick

; ----------------------------------------------------------------------------
; CODE_TO_NIBBLE - converts the 6-bit symbol in r24 to a 4-bit nibble in r24
;
; The nibbles table is sorted in ascending order and the search relies on it:
; cp sets C when the entry is < the searched code, and inc does not change C - so brlo
; continues only while we cannot have passed the searched code yet. As soon as
; an entry skips past the code (at the latest the 0xFF sentinel), return 0x10.
; The caller treats an invalid symbol (bit 4 of the result) as an error right away.
;
; r23 (CRC) and r25 are used temporarily, so save them; Z holds the address
; for SPM, so it must be saved too.
code_to_nibble:
    push r23 ; this could be optimized by a suitable choice of registers
    push r25 ; this could be optimized by a suitable choice of registers
    push ZL
    push ZH
    ldi ZL, lo8(nibbles)
    ldi ZH, hi8(nibbles)
    clr r23

code_to_nibble_search:
    lpm r25, z+
    cp r25, r24                ; C = (entry < searched code); breq/inc do not change C
    breq nibble_found
    inc r23
    brlo code_to_nibble_search ; keep searching while we cannot have passed the code
    ldi r23, 0x10              ; code not in the table - return an invalid value
nibble_found:
    mov r24, r23
    pop ZH
    pop ZL
    pop r25
    pop r23
    ret

; ----------------------------------------------------------------------------
; CALC_CRC - adds the byte in r24 to the running CRC in r23
; CRC-8/Maxim (Dallas 1-Wire), reflected polynomial 0x8C.
; A message including its own CRC byte must give the result 0.
calc_crc: ; (CRC, r24: data) -> CRC
    push    r18
    push    r19
    push    r25
    eor     CRC, r24
    ldi     r25, 8          ; 8 bits
    ldi     r18, 0x8C       ; polynomial
calc_crc_loop:
    mov     r19, CRC
    lsr     CRC
    sbrc    r19, 0          ; was the lowest bit 1?
    eor     CRC, r18
    dec     r25
    brne    calc_crc_loop
    pop     r25
    pop     r19
    pop     r18
    ret

; ============================================================================
; LAUNCH MESSAGE DETECTION - called from the application via the jump table
;
; Launch message: preamble, START symbol, 0xFF 0xB0 0x07 0x53 (the last byte is CRC).
; A running bootloader drops such a message (address 0xFFB0 is invalid).
; The bytes are not decoded, the 12-bit symbol pairs are compared directly.
;
; The functions follow the avr-gcc calling convention: they use neither ZERO nor other
; bootloader registers and change only r18-r23, r24, r26, r27, r30, r31 and SREG. The
; application supplies the RAM for the state - pointer in r25:r24.
; ============================================================================

; state fields (IR_STATE_SIZE must match bootloader_api.h)
#define IR_BITS_LOW 0
#define IR_BITS_HIGH 1
#define IR_LAST 2               /* previous sample */
#define IR_INTEGRATOR 3
#define IR_RAMP 4
#define IR_COUNT 5              /* bits left until the end of the 12-bit pair */
#define IR_WORD 6               /* 0 = searching for START, otherwise pair number */
#define IR_STATE_SIZE 7

#define IR_LAUNCH_WORDS 4
#define IR_SAMPLE_TICKS 512     /* 64 us, same as TIMER_READ_NTICKS */

; void api_ir_init(state) - zeroes the state, sets PB2 as input and starts
; Timer1 (CTC, TIM1_COMPA interrupt). The application enables interrupts itself (sei).
api_ir_init:
    movw r30, r24
    ldi r18, IR_STATE_SIZE
api_ir_clear:
    st Z+, r1                   ; r1 is always 0 in C
    dec r18
    brne api_ir_clear
    cbi _SFR_IO_ADDR(DDRB), RH_ASK_RX_BIT
    out _SFR_IO_ADDR(TCCR1A), r1
    ldi r18, hi8(IR_SAMPLE_TICKS - 1)   ; 16-bit register: high byte first
    out _SFR_IO_ADDR(OCR1AH), r18
    ldi r18, lo8(IR_SAMPLE_TICKS - 1)
    out _SFR_IO_ADDR(OCR1AL), r18
    out _SFR_IO_ADDR(TCNT1H), r1
    out _SFR_IO_ADDR(TCNT1L), r1
    ldi r18, (1 << WGM12) | (1 << CS10)
    out _SFR_IO_ADDR(TCCR1B), r18
    ldi r18, (1 << OCIE1A)
    out _SFR_IO_ADDR(TIMSK1), r18
    ret

; uint8_t api_ir_sample(state) - reads the RX pin and advances reception by one sample.
; Returns 1 after the whole launch message is received, otherwise 0. Same PLL as in receive_data.
api_ir_sample:
    movw r30, r24
    in r18, _SFR_IO_ADDR(RH_ASK_RX_PIN)
    andi r18, (1 << RH_ASK_RX_BIT)
    ldd r19, Z+IR_INTEGRATOR
    ldd r20, Z+IR_RAMP
    ldd r21, Z+IR_LAST
    sbrc r18, RH_ASK_RX_BIT
    inc r19
    cp r18, r21
    breq api_ir_inc_pll
    std Z+IR_LAST, r18          ; edge - adjust the ramp
    cpi r20, RH_ASK_RAMP_TRANSITION
    brlo api_ir_retard
    subi r20, -RH_ASK_RAMP_ADJUST
    rjmp api_ir_inc_pll
api_ir_retard:
    subi r20, RH_ASK_RAMP_ADJUST
api_ir_inc_pll:
    subi r20, -RH_ASK_RAMP_INC
    cpi r20, RH_ASK_RX_RAMP_LEN
    brlo api_ir_bit_not_finished

    ; we have a whole bit
    subi r20, RH_ASK_RX_RAMP_LEN
    std Z+IR_RAMP, r20
    std Z+IR_INTEGRATOR, r1
    ldd r22, Z+IR_BITS_LOW
    ldd r23, Z+IR_BITS_HIGH
    lsl r22
    rol r23
    cpi r19, 5
    brlo api_ir_store_bits
    ori r22, 0x01
api_ir_store_bits:
    std Z+IR_BITS_LOW, r22
    std Z+IR_BITS_HIGH, r23

    ldd r20, Z+IR_WORD
    cpi r20, 0
    brne api_ir_in_message
    cpi r22, lo8(START_SYMBOL)
    brne api_ir_none
    cpi r23, hi8(START_SYMBOL)
    brne api_ir_none
    ldi r20, 1                  ; START found - waiting for pair 1
    rjmp api_ir_next_word

api_ir_in_message:
    ldd r21, Z+IR_COUNT
    dec r21
    std Z+IR_COUNT, r21
    brne api_ir_none
    andi r23, 0x0F              ; compare only the last 12 bits
    movw r26, r30               ; save the state pointer, Z now reads flash
    ldi r30, lo8(launch_words - 2)  ; pairs are numbered from 1
    ldi r31, hi8(launch_words - 2)
    mov r21, r20
    lsl r21
    add r30, r21
    adc r31, r1
    lpm r18, Z+
    lpm r19, Z
    movw r30, r26
    cp r22, r18
    cpc r23, r19
    brne api_ir_restart         ; a different message - search for the next START
    cpi r20, IR_LAUNCH_WORDS
    breq api_ir_found
    inc r20
api_ir_next_word:
    std Z+IR_WORD, r20
    ldi r21, 12
    std Z+IR_COUNT, r21
    rjmp api_ir_none

api_ir_found:
    std Z+IR_WORD, r1
    ldi r24, 1
    ret
api_ir_restart:
    std Z+IR_WORD, r1
    rjmp api_ir_none
api_ir_bit_not_finished:
    std Z+IR_RAMP, r20
    std Z+IR_INTEGRATOR, r19
api_ir_none:
    ldi r24, 0
    ret

; 4b -> 6b encoding table from RadioHead (symbols with a balanced count of 0s and 1s);
; index in the table = decoded nibble, the table is sorted in ascending order
nibbles:
    .byte 0xd, 0xe, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c
    .byte 0x23, 0x25, 0x26, 0x29, 0x2a, 0x2c, 0x32, 0x34, 0xFF ; 0xFF sentinel

; encoded bytes of the launch message 0xFF 0xB0 0x07 0x53
launch_words:
    .word 0x0D34, 0x0A4D, 0x035C, 0x0655
