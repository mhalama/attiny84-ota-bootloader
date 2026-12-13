// Host test: simulated data pin -> pulse_sample()/ask_rx_sample() -> events.
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "ask_rx.h"
#include "detect.h"

#define STEP_US 4

static uint32_t now, next_ask;
static signal_t events[64];
static int n_events;

static void collect(const signal_t *s) {
    assert(n_events < 64);
    events[n_events++] = *s;
}

static void poll(void) {
    signal_t s, out;
    ask_frame_t a;
    while (ask_rx_get(&a)) {
        detect_radiohead(a.data, a.len, &s);
        if (detect_add(&s, now / 1000, &out)) collect(&out);
    }
    static pulse_frame_t f;
    while (pulse_get(&f))
        if (detect_analyze(&f, &s) && detect_add(&s, now / 1000, &out)) collect(&out);
    if (detect_flush(now / 1000, &out)) collect(&out);
}

static void level(bool v, uint32_t us) {
    for (uint32_t end = now + us; now < end; now += STEP_US) {
        pulse_sample(v, now);
        if (now * 2 >= next_ask) {
            ask_rx_sample(v);
            next_ask += 125;
        }
        if (now % 10000 < STEP_US) poll();
    }
}

static void reset(void) {
    now = next_ask = 0;
    n_events = 0;
    pulse_init();
    ask_rx_init();
    detect_reset();
}

static int jitter(int us) { return us + rand() % 61 - 30; }
static void pulse(int high, int low) { level(1, jitter(high)); level(0, jitter(low)); }
static void silence(void) { level(0, 600000); }

static void send_ev1527(uint32_t code, int bits, int copies) {
    while (copies--) {
        for (int i = bits - 1; i >= 0; i--)
            if (code >> i & 1) pulse(1050, 350); else pulse(350, 1050);
        pulse(350, 10850);
    }
}

static void send_ppm(uint64_t code, int bits, int copies) {
    while (copies--) {
        for (int i = bits - 1; i >= 0; i--) pulse(500, code >> i & 1 ? 2000 : 1000);
        pulse(500, 4000);
    }
}

// three widths, unknown coding
static void send_unknown(int copies) {
    static const int w[] = { 300, 700 };
    while (copies--) {
        for (int i = 0; i < 20; i++) pulse(w[i % 3 == 0], w[i % 5 < 2]);
        pulse(300, 9000);
    }
}

// same framing as attiny/sensor*/ask_tx.c
static void send_radiohead(const uint8_t *msg, int len, int copies) {
    static const uint8_t sym[16] = { 0x0d, 0x0e, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c,
                                     0x23, 0x25, 0x26, 0x29, 0x2a, 0x2c, 0x32, 0x34 };
    uint8_t out[96] = { 0x2a, 0x2a, 0x2a, 0x2a, 0x2a, 0x2a, 0x38, 0x2c }, b[40];
    int n = 8, m = 0;
    b[m++] = (uint8_t)(len + 3);
    memcpy(b + m, msg, len);
    m += len;
    uint16_t crc = 0xffff;
    for (int i = 0; i < m; i++) {
        uint8_t d = b[i] ^ (uint8_t)crc;
        d ^= d << 4;
        crc = (uint16_t)(((uint16_t)d << 8 | (crc >> 8)) ^ (d >> 4) ^ ((uint16_t)d << 3));
    }
    crc = ~crc;
    b[m++] = crc & 0xff;
    b[m++] = crc >> 8;
    for (int i = 0; i < m; i++) {
        out[n++] = sym[b[i] >> 4];
        out[n++] = sym[b[i] & 0xf];
    }
    while (copies--) {
        for (int i = 0; i < n * 6; i++) level(out[i / 6] >> (i % 6) & 1, 500);
        level(0, 20000);
    }
}

static void noise(uint32_t us, int min, int max) {
    bool v = 0;
    for (uint32_t end = now + us; now < end; v = !v) level(v, min + rand() % (max - min));
}

int main(void) {
    srand(1);

    reset();
    send_ev1527(0x5a3c91, 24, 8);
    silence();
    assert(n_events == 1 && events[0].proto == SIG_PWM && events[0].bits == 24);
    assert(events[0].len == 3 && !memcmp(events[0].data, "\x5a\x3c\x91", 3));
    assert(events[0].repeats == 8);
    assert(abs(events[0].short_us - 350) < 40 && abs(events[0].long_us - 1050) < 40);

    reset();                                    // noise around the transmission
    noise(200000, 20, 1500);
    send_ev1527(0xabc, 12, 6);
    noise(200000, 20, 1500);
    silence();
    assert(n_events == 1 && events[0].proto == SIG_PWM && events[0].bits == 12);
    assert(!memcmp(events[0].data, "\x0a\xbc", 2) && events[0].repeats >= 5);

    reset();
    send_ppm(0x9f1234567ULL, 36, 5);
    silence();
    assert(n_events == 1 && events[0].proto == SIG_PPM && events[0].bits == 36);
    assert(!memcmp(events[0].data, "\x09\xf1\x23\x45\x67", 5) && events[0].repeats == 5);

    reset();
    send_unknown(4);
    silence();
    assert(n_events == 1 && events[0].proto == SIG_RAW && events[0].repeats == 4);

    reset();                                    // one unknown frame is ignored
    send_unknown(1);
    silence();
    assert(n_events == 0);

    reset();
    const uint8_t msg[] = { 255, 255, 7, 0, 'H', 'e', 'l', 'l', 'o', 0, 1, 2, 3, 4 };
    send_radiohead(msg, sizeof msg, 4);
    silence();
    assert(n_events == 1 && events[0].proto == SIG_RADIOHEAD && events[0].repeats == 4);
    assert(events[0].len == sizeof msg && !memcmp(events[0].data, msg, sizeof msg));

    static const int ranges[][2] = {
        { 20, 500 }, { 60, 1500 }, { 100, 1000 }, { 100, 3500 }, { 200, 2000 }
    };
    for (unsigned i = 0; i < sizeof ranges / sizeof ranges[0]; i++) {
        reset();
        noise(60000000, ranges[i][0], ranges[i][1]);
        silence();
        printf("noise %d-%d us: %d false events in 60 s\n",
               ranges[i][0], ranges[i][1], n_events);
        assert(n_events == 0);
    }

    puts("OK");
    return 0;
}
