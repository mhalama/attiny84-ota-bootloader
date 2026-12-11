#include "stk500.h"
#include <stdint.h>
#include <string.h>
#include "isp.h"

#define STK_OK          0x10
#define STK_FAILED      0x11
#define STK_UNKNOWN     0x12
#define STK_INSYNC      0x14
#define STK_NOSYNC      0x15
#define CRC_EOP         0x20

// See stk500.h.
void stk500_init(stk500_t *s, stk_write_fn write) {
    memset(s, 0, sizeof *s);
    s->write = write;
}

// See stk500.h.
void stk500_reset(stk500_t *s) {
    if (s->progmode) isp_leave();
    stk_write_fn w = s->write;
    stk500_init(s, w);
}

// Sends one reply byte.
static void put(stk500_t *s, uint8_t b) { s->write(&b, 1); }

// Sends a reply of the form INSYNC, data (n B), result.
static void reply(stk500_t *s, const uint8_t *data, size_t n, uint8_t result) {
    put(s, STK_INSYNC);
    if (n) s->write(data, n);
    put(s, result);
}
// Shorthands for a reply without data: success / failure.
static void ok(stk500_t *s)   { reply(s, NULL, 0, STK_OK); }
static void fail(stk500_t *s) { reply(s, NULL, 0, STK_FAILED); }

// Total command length including EOP; 0 = cannot be determined yet; SIZE_MAX = invalid.
static size_t command_length(const stk500_t *s) {
    switch (s->buf[0]) {
    case 0x41: return 3;                    // GET_PARAMETER
    case 0x40: return 4;                    // SET_PARAMETER
    case 0x42: return 22;                   // SET_DEVICE
    case 0x45:                              // SET_DEVICE_EXT
        if (s->len < 2) return 0;
        return s->buf[1] ? (size_t)s->buf[1] + 2 : SIZE_MAX;
    case 0x55: return 4;                    // LOAD_ADDRESS
    case 0x56: return 6;                    // UNIVERSAL
    case 0x60: return 4;                    // PROG_FLASH
    case 0x61: return 3;                    // PROG_DATA
    case 0x74: return 5;                    // READ_PAGE
    case 0x64: {                            // PROG_PAGE
        if (s->len < 3) return 0;
        size_t n = s->buf[1] << 8 | s->buf[2];
        return n <= STK_MAX_PAGE ? n + 5 : SIZE_MAX;
    }
    default:   return 2;                    // command without parameters
    }
}

// Reads one flash byte from the target; word = word address, high = high byte.
static uint8_t read_flash(uint16_t word, bool high) {
    return isp_cmd(high ? 0x28 : 0x20, word >> 8, word & 0xFF, 0);
}

// Writes the target page buffer into the page containing address word.
static void commit_page(uint16_t word) {
    isp_cmd(0x4C, word >> 8, word & 0xFF, 0);
    isp_wait_ready(5);
}

// Fills the page buffer from the current address and writes all affected pages.
// Advances s->address past the last written word.
static void write_flash(stk500_t *s, const uint8_t *data, size_t n) {
    uint16_t words_per_page = s->page_size / 2;
    uint16_t mask = words_per_page ? (uint16_t)~(words_per_page - 1) : 0xFFFF;
    uint16_t addr = s->address;
    uint16_t page = addr & mask;
    for (size_t i = 0; i < n; i += 2, addr++) {
        if ((addr & mask) != page) {
            commit_page(page);
            page = addr & mask;
        }
        isp_cmd(0x40, addr >> 8, addr & 0xFF, data[i]);
        isp_cmd(0x48, addr >> 8, addr & 0xFF, i + 1 < n ? data[i + 1] : 0xFF);
    }
    if (n) commit_page(page);
    s->address = addr;
}

// Writes n bytes to the target EEPROM, one at a time, waiting for completion.
static void write_eeprom(stk500_t *s, const uint8_t *data, size_t n) {
    uint16_t addr = s->address;             // byte address for EEPROM
    for (size_t i = 0; i < n; i++, addr++) {
        isp_cmd(0xC0, addr >> 8, addr & 0xFF, data[i]);
        isp_wait_ready(5);
    }
}

// Reads n bytes of flash (type 'F') or EEPROM ('E') and sends them as the reply.
static void read_page(stk500_t *s, size_t n, uint8_t type) {
    uint8_t out[STK_MAX_PAGE];
    if (type == 'F') {
        for (size_t i = 0; i < n; i++)
            out[i] = read_flash(s->address + i / 2, i & 1);
        s->address += (n + 1) / 2;
    } else {
        uint16_t addr = s->address;         // byte address for EEPROM
        for (size_t i = 0; i < n; i++, addr++)
            out[i] = isp_cmd(0xA0, addr >> 8, addr & 0xFF, 0);
    }
    reply(s, out, n, STK_OK);
}

// Values for GET_PARAMETER; unknown parameters are answered with 0.
static uint8_t parameter(uint8_t p) {
    switch (p) {
    case 0x80: return 2;        // HW version
    case 0x81: return 1;        // SW major
    case 0x82: return 18;       // SW minor
    case 0x93: return 'S';      // serial programmer
    default:   return 0;
    }
}

// Executes the complete command stored in s->buf.
static void execute(stk500_t *s) {
    const uint8_t *b = s->buf;

    // Commands that touch the target require programming mode
    switch (b[0]) {
    case 0x52: case 0x56: case 0x60: case 0x61:
    case 0x64: case 0x74: case 0x75:
        if (!s->progmode) { fail(s); return; }
    }

    switch (b[0]) {
    case 0x30: ok(s); break;                            // GET_SYNC
    case 0x31:                                          // GET_SIGN_ON
        reply(s, (const uint8_t *)"AVR ISP", 7, STK_OK);
        break;
    case 0x41: { uint8_t v = parameter(b[1]); reply(s, &v, 1, STK_OK); break; }
    case 0x40: case 0x45: ok(s); break;
    case 0x42:                                          // SET_DEVICE
        s->page_size = b[13] << 8 | b[14];
        ok(s);
        break;
    case 0x50:                                          // ENTER_PROGMODE
        if (!s->progmode) s->progmode = isp_enter();
        if (s->progmode) ok(s); else fail(s);
        break;
    case 0x51:                                          // LEAVE_PROGMODE
        if (s->progmode) isp_leave();
        s->progmode = false;
        ok(s);
        break;
    case 0x52:                                          // CHIP_ERASE
        isp_cmd(0xAC, 0x80, 0, 0);
        isp_wait_ready(10);
        ok(s);
        break;
    case 0x55:                                          // LOAD_ADDRESS (LE)
        s->address = b[1] | b[2] << 8;
        ok(s);
        break;
    case 0x56: {                                        // UNIVERSAL
        uint8_t r = isp_cmd(b[1], b[2], b[3], b[4]);
        if (b[1] == 0xAC) isp_wait_ready(10);           // erase / fuse / lock
        else if (b[1] == 0xC0) isp_wait_ready(5);       // EEPROM write
        reply(s, &r, 1, STK_OK);
        break;
    }
    case 0x60: case 0x61: ok(s); break;                 // not used by avrdude
    case 0x64: {                                        // PROG_PAGE
        size_t n = b[1] << 8 | b[2];
        if (b[3] == 'F')      { write_flash(s, b + 4, n);  ok(s); }
        else if (b[3] == 'E') { write_eeprom(s, b + 4, n); ok(s); }
        else fail(s);
        break;
    }
    case 0x74: {                                        // READ_PAGE
        size_t n = b[1] << 8 | b[2];
        if (n <= STK_MAX_PAGE && (b[3] == 'F' || b[3] == 'E')) read_page(s, n, b[3]);
        else fail(s);
        break;
    }
    case 0x75: {                                        // READ_SIGN
        uint8_t sig[3];
        for (int i = 0; i < 3; i++) sig[i] = isp_cmd(0x30, 0, i, 0);
        reply(s, sig, 3, STK_OK);
        break;
    }
    default: put(s, STK_UNKNOWN); break;
    }
}

// See stk500.h.
void stk500_feed(stk500_t *s, uint8_t byte) {
    if (s->len == 0 && byte == CRC_EOP) {   // resynchronization
        put(s, STK_NOSYNC);
        return;
    }
    s->buf[s->len++] = byte;
    size_t need = command_length(s);
    if (need == SIZE_MAX || need > STK_BUF_SIZE) {
        s->len = 0;
        put(s, STK_NOSYNC);
        return;
    }
    if (need == 0 || s->len < need) return;
    if (s->buf[need - 1] == CRC_EOP) execute(s);
    else put(s, STK_NOSYNC);
    s->len = 0;
}
