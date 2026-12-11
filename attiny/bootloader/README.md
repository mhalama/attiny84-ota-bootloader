# Wireless bootloader for ATtiny84

A bootloader in assembler (`bootloader.S`) that receives a program over a one-way
link (IR receiver on PB2, modulation and encoding taken from RadioHead RH_ASK)
and writes it to flash. It uses no interrupts, so the whole vector table belongs
to the application.

- Processor: ATtiny84, 8 MHz
- Speed: 2000 b/s (a bit lasts 500 µs)
- Size: 742 B of the reserved 768 B
- Transfer of a 4 kB program: about 29 s per round

## Memory layout

| Address (byte) | Contents |
|---|---|
| `0x0000` | reset vector: `rjmp start` after ISP programming, the application vector after an application upload |
| `0x0000`–`0x1CFF` | application, at most 7424 B = 116 pages of 64 B |
| `0x1D00`–`0x1FFF` | bootloader (`BOOTLOADER_START`) |

The bootloader area is never written; the address of every page is checked.

## When the bootloader runs

- **Empty flash** (after ISP programming or after erasing on timeout):
  after reset the processor reaches `start`, either through the `rjmp` at
  address 0 or by "walking" through the erased flash (`0xFFFF`) to the
  bootloader.
- **Application uploaded:** reset goes straight to the application. The
  bootloader runs only when the application jumps into it (byte address
  `0x1D00`, word address `0x0E80`). The bootloader sets up the stack, disables
  the watchdog, stops Timer1 and disables interrupts on its own.

The bootloader does not return to the application by itself. It ends only with a
successful program upload or a reset. Until the first page is written, the
original application is untouched and a reset returns to it.

## Functions for the application

There is a jump table at the start of the bootloader. The application calls it
through `bootloader_api.h`, so it does not carry the detection code in its own
flash.

| Byte address | C function | Meaning |
|---|---|---|
| `0x1D00` | `boot_start()` | starts the bootloader, does not return |
| `0x1D02` | `boot_ir_init(&state)` | PB2 as input, Timer1 with an interrupt every 64 µs |
| `0x1D04` | `boot_ir_sample(&state)` | processes one sample, returns 1 after the launch message is received |

The order of the entries must not change; new ones are added at the end.

The application provides 7 bytes of RAM for the state and a `TIM1_COMPA` handler
(the vectors belong to it). There is an example in `../blink/blink.c`. Sampling
from an interrupt takes processor time: in simulation `_delay_ms` got 28 %
longer.

### Launch message

The message by which the transmitter asks a running application to start the
bootloader:

```
preamble, START symbol, FF B0 07 53
```

The physical layer and encoding are the same as for other messages, the last
byte is the CRC. A running bootloader drops it (invalid address), so it can be
repeated. After the launch message the transmitter must wait at least 1.5 s
before the bootloader starts receiving (`IRSendHex` waits 4.5 s).

## Startup sequence

1. Clears `MCUSR`, disables the watchdog, stops Timer1, sets up the stack,
   disables interrupts.
2. Sets PB1 (debug LED) as output and blinks 2× (a long flash + two short
   blinks), about 1.5 s in total.
3. Turns the LED on, starts Timer0 (prescaler 8, 1 tick = 1 µs) and starts
   receiving.
4. After writing the last page, jumps to address 0.

State left when jumping to the application: PB1 is an output (LED on or off
depending on the number of messages received), Timer0 is running, the watchdog
is disabled, `MCUSR` = 0, interrupts are disabled.

### LED signals (PB1)

| LED | Meaning |
|---|---|
| 2× long flash + two short blinks | bootloader start |
| steadily on | waiting for messages |
| toggles about every 0.4 s | data is arriving; every message with a correct CRC toggles the LED |
| blinks fast for about 6 s | timeout; the application part of flash is being erased, then reset |

## Physical layer

- Input: PB2. A high level on the pin = bit 1. The transmitter must take into
  account that TSOP-type IR receivers have an inverted output (carrier = low).
- The pin is sampled 8× per bit (every 64 µs, by busy-waiting on Timer0).
  A bit is 1 if at least 5 of the 8 samples were high.
- Synchronization is kept by the software PLL from RH_ASK (ramp 160, step 20,
  correction ±9 on every edge).

### Encoding

Each byte is sent as two 6-bit symbols (4b→6b encoding from RadioHead), i.e.
12 bits per byte:

| Nibble | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 |
|---|---|---|---|---|---|---|---|---|
| Symbol | `0x0D` | `0x0E` | `0x13` | `0x15` | `0x16` | `0x19` | `0x1A` | `0x1C` |

| Nibble | 8 | 9 | A | B | C | D | E | F |
|---|---|---|---|---|---|---|---|---|
| Symbol | `0x23` | `0x25` | `0x26` | `0x29` | `0x2A` | `0x2C` | `0x32` | `0x34` |

**The order is the reverse of RH_ASK:** first the symbol of the high nibble, then
of the low one, each symbol from the most significant bit. A standard RH_ASK
transmitter therefore cannot be used without changes.

An invalid symbol ends reception of the message immediately.

### START symbol

A message begins when the last 16 received bits are the START symbol (example `0x4655`)
(`0100 0110 0101 0101`, transmitted left to right). The first header byte follows
right after it. The START symbol is preceded by a preamble (alternating 1 and 0)
on which the PLL locks.

The value is in `START_SYMBOL` and each device can have its own. It is set at
build time and the same code (without `0x`) is entered in the transmitter:

```sh
make flash START_SYMBOL=0x1C97                  # bootloader only
make -C ../blink flash START_SYMBOL=0x1C97      # application and bootloader
```

Without the parameter the default `0x1C97` from the Makefile is used, also when
uploading to the same device again, so give the code every time. It applies to
the launch message as well; the application does not depend on it.

Verified values that differ from each other in at least 6 bits:
`0x4655` `0x1177` `0x1C97` `0x28BB` `0x345B` `0x44EB` `0x519B` `0x5CAC`
`0x68C7`

A custom value should have 8 ones and 8 zeros, at most 3 equal bits in a row, and
must not resemble the preamble (e.g. `0xAAAA`, `0x5555`).

## Message format

One message carries one flash page:

| Order | Bytes | Contents |
|---|---|---|
| 1 | 1 | `ZH`: high byte of the page address; **bit 7 = flag of the first message of the program** |
| 2 | 1 | `ZL`: low byte of the page address |
| 3 | 1 | message index |
| 4 | 64 | page data in the order in which it lies in the binary image |
| 5 | 1 | CRC |

68 bytes in total = 816 bits = 408 ms, about 432 ms with the preamble and START
symbol.

- The **address** is a byte address, it must be a multiple of 64 and lower than
  `0x1D00`.
- The **index** decreases by one. The first message of the program has an index
  equal to the number of pages, the last one has index 1. Index 0 is invalid.
- Only the message with the highest index may carry the **first message flag**.
- The **CRC** is CRC-8/Maxim (reflected polynomial `0x8C`, initial value 0) over
  `ZH` (including the flag), `ZL`, index and data. After including the received
  CRC byte the result must be 0.
- An incomplete last page has to be padded, typically with `0xFF`.
- Pages that the program does not send keep their old contents.

### Example of building a message

Illustrative code for a transmitter; it has not been tested against hardware.

```python
SYMBOLS = [0x0D, 0x0E, 0x13, 0x15, 0x16, 0x19, 0x1A, 0x1C,
           0x23, 0x25, 0x26, 0x29, 0x2A, 0x2C, 0x32, 0x34]

def crc8(data):
    crc = 0
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = (crc >> 1) ^ 0x8C if crc & 1 else crc >> 1
    return crc

def message_bits(addr, index, page, first):
    """addr: page byte address, page: 64 bytes, first: first message of the program"""
    zh = (addr >> 8) | (0x80 if first else 0)
    body = bytes([zh, addr & 0xFF, index]) + page
    body += bytes([crc8(body)])

    bits = [1, 0] * 18                                   # preamble
    bits += [(0x4655 >> i) & 1 for i in range(15, -1, -1)]  # START symbol
    for b in body:
        for sym in (SYMBOLS[b >> 4], SYMBOLS[b & 0x0F]):
            bits += [(sym >> i) & 1 for i in range(5, -1, -1)]
    return bits                                          # each bit 500 µs
```

## Receiver behaviour

The link has no acknowledgement; reliability comes from repetition on the
transmitter side.

| Situation | Reaction |
|---|---|
| Invalid symbol, wrong address, index 0, wrong CRC | the message is dropped, the next START is searched for |
| Transfer not started yet, message without the first message flag | ignored |
| Transfer not started yet, message with the first message flag | the index gives the page count, the page is written |
| Transfer running, index is the expected one | the page is written, the expected index drops by 1 |
| Transfer running, index differs (duplicate, another round) | ignored, keeps waiting |
| Page with index 1 written | jump to the application |
| Transfer running and the expected page did not arrive before the timeout | application part erased, watchdog reset |

A page is written to flash only after the whole message has been verified (CRC,
address, index). Until then the data is only in the temporary page buffer.

### Timeout

It runs only after the first page has been written, and every further written
page resets it. Its length is `RX_TIMEOUT_UNITS` × 32.8 s, default 4 = about
131 s. It must be longer than one whole repetition round of the program (8 kB is
about 52 s).

After it expires, the whole application part of flash is erased (about 6 s) and
the watchdog resets the chip within 2 s. The bootloader then waits for a new
transfer starting with the first message.

### Sampling and transmitter speed

The transmitter nominally sends 500 µs per bit, the bootloader expects 512 µs
(8 × 64 µs). On the tested chip and phone the signal measured 514 µs by the chip
clock, and periods of 63–66 µs worked. Another unit may need the bit length in
the transmitter or `TIMER_READ_NTICKS` fine-tuned. The `simavr` simulation does
not match a real chip in this respect.

## Recommendations for the transmitter

1. Send the whole program 2–3 times over. In a later round the receiver picks up
   the pages it is missing. Repeating each page immediately is worse: losing all
   copies of one page ends in a timeout and erasure.
2. Leave a gap of at least 10 ms between messages (the processor is stalled for
   about 9 ms while erasing and writing a page) and send a new preamble.
3. In every round set the first message flag on the message with the highest
   index.

## Building and uploading

```sh
make                      # bootloader.hex
make flash                # upload through picoavrprg
make fuses                # fuses
```

`make flash` in `../blink` uploads the application together with the bootloader.

The bootloader is uploaded over ISP. Required fuse settings (check the exact
values against the datasheet and your circuit):

- **SELFPRGEN** programmed; without it the SPM instruction does not work.
- **8 MHz clock** (internal RC, without CKDIV8); all timing depends on it.
- **BOD** preferably enabled; writing flash during an undervoltage can corrupt
  its contents including the bootloader.

## Settings in `bootloader.S`

| Constant | Default | Meaning |
|---|---|---|
| `START_SYMBOL` | `0x1C97` (Makefile) | 16-bit pattern that starts a message; can be given to `make` |
| `BOOTLOADER_START` | `0x1D00` | start of the bootloader; must be a multiple of 256 |
| `RX_TIMEOUT_UNITS` | 4 | timeout of a transfer in progress, unit 32.8 s |
| `TIMER_READ_NTICKS` | 64 | sampling period in µs |
| `RH_ASK_RX_PIN` / `RH_ASK_RX_BIT` | `PINB` / `PB2` | input from the receiver |
| `FIRST_MSG_BIT` | 7 | bit in `ZH` marking the first message |

The debug LED is fixed on PB1.

## Known limitations

- **A power failure during a transfer** can leave a half-uploaded program in
  flash. If page 0 has already been written, reset leads into it and the
  bootloader does not start by itself; it can only be fixed over ISP.
- **The application must be able to call the bootloader.** An application that
  cannot, or that crashes before it does, can only be overwritten over ISP.
- **Without a transfer the bootloader waits forever** at full power; the timeout
  exists only for a transfer in progress.
- **A new program in the middle of a running transfer does not take over at
  once.** The receiver ignores the first message until it finishes the original
  transfer or the timeout expires.
- **The CRC has only 8 bits.** The main protection against noise is the symbol
  validity check; corruption that yields other valid symbols passes with a
  probability of 1/256.
- **No origin verification.** Anyone who knows the START symbol can upload a
  program. The Speck cipher, for which registers r0–r15 are reserved, is not in
  the code.
- **Sample timing** is derived from clearing the counter, so processing delay
  adds to the period. At 2000 b/s the PLL compensates for it; higher speeds would
  require switching to CTC mode.
