#include <stdlib.h>
#include <string.h>
#include "detect.h"

// ---- pulse capture (runs on the sampling core) ----------------------------

#define RING 8                      // power of two

static pulse_frame_t ring[RING];
static volatile uint8_t head, tail;

static bool stable, pending;        // accepted level, unconfirmed change
static uint32_t edge_us, change_us; // start of the current pulse / of the change
static pulse_frame_t cur;

void pulse_init(void) {
    head = tail = 0;
    stable = pending = false;
    edge_us = change_us = 0;
    cur.n = 0;
}

static void frame_end(uint32_t gap) {
    uint16_t n = cur.n;
    cur.n = 0;
    if (n && !(n & 1)) n--;         // the frame ends with a high pulse
    if (n < MIN_PULSES) return;
    uint8_t next = (head + 1) & (RING - 1);
    if (next == tail) return;       // ring full, drop
    pulse_frame_t *f = &ring[head];
    f->n = n;
    f->gap = gap;
    memcpy(f->dur, cur.dur, n * sizeof cur.dur[0]);
    __sync_synchronize();
    head = next;
}

// A pulse of level `level` lasting `us` has just ended.
static void pulse_end(bool level, uint32_t us) {
    if (!level && us >= GAP_US) {
        frame_end(us < MAX_GAP_US ? us : MAX_GAP_US);
    } else if (us < MIN_PULSE_US || us >= GAP_US) {
        frame_end(0);               // noise or a too long high
    } else if (cur.n || level) {    // a frame starts with a high pulse
        cur.dur[cur.n++] = (uint16_t)us;
        if (cur.n == MAX_PULSES) frame_end(0);
    }
}

void pulse_sample(bool level, uint32_t now_us) {
    if (level == stable) {
        pending = false;
        // close the last frame even if no other edge comes
        if (cur.n && !stable && now_us - edge_us >= MAX_GAP_US) frame_end(MAX_GAP_US);
        return;
    }
    if (!pending) {
        pending = true;
        change_us = now_us;
    } else if (now_us - change_us >= DEBOUNCE_US) {
        pulse_end(stable, change_us - edge_us);
        stable = level;
        edge_us = change_us;
        pending = false;
    }
}

bool pulse_get(pulse_frame_t *f) {
    if (tail == head) return false;
    *f = ring[tail];
    __sync_synchronize();
    tail = (tail + 1) & (RING - 1);
    return true;
}

// ---- analysis -------------------------------------------------------------

const char *detect_proto_name(sig_proto_t p) {
    static const char *const names[] = { "pwm", "ppm", "raw", "radiohead" };
    return names[p];
}

typedef struct {
    int      groups;        // 1 = all pulses similar, 2 = short and long
    uint16_t lo, hi;        // mean widths
    uint16_t threshold;
} widths_t;

static int cmp_u16(const void *a, const void *b) {
    return *(const uint16_t *)a - *(const uint16_t *)b;
}

// Splits every second pulse, starting at `first`, into groups of similar width.
// Real transmitters use two widths (plus an odd sync or start pulse), noise is spread
// all over the range: require 90 % of the pulses within 25 % of the two typical widths.
static bool classify(const pulse_frame_t *f, int first, int count, widths_t *w) {
    static uint16_t v[MAX_PULSES / 2];
    for (int i = 0; i < count; i++) v[i] = f->dur[first + 2 * i];
    qsort(v, count, sizeof v[0], cmp_u16);

    int best_n = 0, second_n = 0;
    uint32_t best = 0, second = 0;
    for (int i = 0; i < count;) {
        uint32_t sum = 0;
        int j = i;
        while (j < count && v[j] * 5u <= v[i] * 9u) sum += v[j++];   // up to 1.8x
        int n = j - i;
        if (n > best_n) {
            second_n = best_n; second = best;
            best_n = n; best = sum / n;
        } else if (n > second_n) {
            second_n = n; second = sum / n;
        }
        i = j;
    }
    int close = 0;
    for (int i = 0; i < count; i++)
        if (abs((int)v[i] - (int)best) * 4 <= (int)best ||
            (second_n && abs((int)v[i] - (int)second) * 4 <= (int)second))
            close++;
    if (close * 10 < count * 9) return false;
    // a lone outlier is not a second width
    w->groups = second_n * 10 >= count ? 2 : 1;
    if (w->groups == 1) second = best;
    w->lo = (uint16_t)(best < second ? best : second);
    w->hi = (uint16_t)(best < second ? second : best);
    w->threshold = (uint16_t)((w->lo + w->hi) / 2);
    return true;
}

static void set_bit(signal_t *s, int bit) {
    s->data[s->len - 1 - bit / 8] |= 1u << (bit % 8);
}

bool detect_analyze(const pulse_frame_t *f, signal_t *s) {
    if (f->n < MIN_PULSES || f->n > MAX_PULSES) return false;
    int pairs = f->n / 2;                    // high + low; the last high is left over

    widths_t h, l;
    if (!classify(f, 0, pairs, &h) || !classify(f, 1, pairs, &l)) return false;

    memset(s, 0, sizeof *s);
    s->repeats = 1;
    s->pulses = f->n;
    s->gap_us = f->gap;

    // PWM: the high pulse gives the bit; PPM: constant high, the low gives the bit
    bool pwm = h.groups == 2, ppm = h.groups == 1 && l.groups == 2;
    if ((pwm || ppm) && pairs >= MIN_BITS && pairs <= MAX_DATA * 8) {
        const widths_t *w = pwm ? &h : &l;
        s->proto = pwm ? SIG_PWM : SIG_PPM;
        s->bits = (uint16_t)pairs;
        s->len = (uint8_t)((pairs + 7) / 8);
        s->short_us = w->lo;
        s->long_us = w->hi;
        bool ok = true;
        for (int i = 0; i < pairs && ok; i++) {
            bool high_long = f->dur[2 * i] > h.threshold;
            bool low_long = f->dur[2 * i + 1] > l.threshold;
            // two-width PWM: short+long = 0, long+short = 1
            if (pwm && l.groups == 2 && high_long == low_long) ok = false;
            if (pwm ? high_long : low_long) set_bit(s, pairs - 1 - i);
        }
        if (ok) return true;
        memset(s->data, 0, sizeof s->data);
        s->bits = s->len = 0;
    }

    s->proto = SIG_RAW;
    s->short_us = h.lo < l.lo ? h.lo : l.lo;
    s->long_us = h.hi > l.hi ? h.hi : l.hi;
    int n = f->n < RAW_TIMINGS ? f->n : RAW_TIMINGS;
    memcpy(s->timings, f->dur, n * sizeof s->timings[0]);
    return true;
}

void detect_radiohead(const uint8_t *data, uint8_t len, signal_t *s) {
    memset(s, 0, sizeof *s);
    s->proto = SIG_RADIOHEAD;
    s->repeats = 1;
    s->len = len < MAX_DATA ? len : MAX_DATA;
    memcpy(s->data, data, s->len);
}

// ---- merging of repeated copies -------------------------------------------

#define RADIOHEAD_MASK_MS 500

static signal_t held;
static bool have, had_radiohead;
static uint32_t first_ms, last_ms, radiohead_ms;

void detect_reset(void) {
    have = had_radiohead = false;
}

static bool same(const signal_t *a, const signal_t *b) {
    if (a->proto != b->proto) return false;
    if (a->proto == SIG_RAW) {          // same length, 90 % of the widths within 30 %
        if (a->pulses != b->pulses) return false;
        int n = a->pulses < RAW_TIMINGS ? a->pulses : RAW_TIMINGS, match = 0;
        for (int i = 0; i < n; i++)
            if (abs(a->timings[i] - b->timings[i]) * 10 <= a->timings[i] * 3) match++;
        return match * 10 >= n * 9;
    }
    return a->bits == b->bits && a->len == b->len && !memcmp(a->data, b->data, a->len);
}

// Transmitters send several copies. Without a CRC, a signal seen only once is not
// reported, it is most likely noise.
static bool take(signal_t *out) {
    have = false;
    if (held.proto != SIG_RADIOHEAD && held.repeats < 2) return false;
    *out = held;
    return true;
}

bool detect_add(const signal_t *s, uint32_t now_ms, signal_t *out) {
    bool done = detect_flush(now_ms, out);
    if (s->proto == SIG_RADIOHEAD) {
        had_radiohead = true;
        radiohead_ms = now_ms;
        // the pulses of a RadioHead frame also look like an unknown signal
        if (have && held.proto == SIG_RAW) have = false;
    } else if (s->proto == SIG_RAW && had_radiohead &&
               now_ms - radiohead_ms < RADIOHEAD_MASK_MS) {
        return done;
    }
    if (have && same(&held, s)) {
        held.repeats++;
        last_ms = now_ms;
        return done;
    }
    if (have) done = take(out);     // flush above did not finish it, so done was false
    held = *s;
    have = true;
    first_ms = last_ms = now_ms;
    return done;
}

bool detect_flush(uint32_t now_ms, signal_t *out) {
    if (!have || (now_ms - last_ms < REPEAT_MS && now_ms - first_ms < EVENT_MAX_MS))
        return false;
    return take(out);
}
