// Generic OOK/ASK signal detector, independent of the hardware (see test_detect.c).
//
// pulse_sample() measures the pulse widths on the data pin and cuts them into frames,
// detect_analyze() tells signals from receiver noise and decodes the bits,
// detect_add()/detect_flush() merge the repeated copies into one event.
#ifndef DETECT_H
#define DETECT_H
#include <stdbool.h>
#include <stdint.h>

#define DEBOUNCE_US     60      // shorter spikes are filtered out
#define MIN_PULSE_US    100     // a shorter pulse = noise, ends the frame
#define GAP_US          3500    // a longer low ends the frame
#define MAX_GAP_US      40000   // a frame is closed at the latest after this silence
#define MIN_PULSES      23      // 12 bits (11 pairs + the last high as sync)
#define MIN_BITS        12
#define MAX_PULSES      256
#define RAW_TIMINGS     64      // pulse widths kept for undecoded signals
#define MAX_DATA        32
#define REPEAT_MS       300     // copies closer than this belong to one event
#define EVENT_MAX_MS    2000    // continuous transmission is reported at least this often

typedef struct {
    uint16_t n;                  // number of pulses, dur[0] is high, then alternating
    uint16_t dur[MAX_PULSES];    // us
    uint32_t gap;                // low after the frame, us
} pulse_frame_t;

void pulse_init(void);
// One sample of the data pin; call as often as possible, from one core only.
void pulse_sample(bool level, uint32_t now_us);
// Fetches the next frame; may run on the other core.
bool pulse_get(pulse_frame_t *f);

typedef enum {
    SIG_PWM,            // bit given by the width of the high pulse (EV1527, PT2262...)
    SIG_PPM,            // constant high, bit given by the width of the low
    SIG_RAW,            // structured, but unknown coding
    SIG_RADIOHEAD,      // RadioHead RH_ASK 2000 bps frame with a valid CRC
} sig_proto_t;

typedef struct {
    sig_proto_t proto;
    uint16_t repeats;
    uint16_t bits;                    // PWM/PPM
    uint8_t  len;                     // bytes in data[]
    uint8_t  data[MAX_DATA];          // PWM/PPM: right aligned number, MSB first
    uint16_t short_us, long_us;       // typical pulse widths
    uint32_t gap_us;
    uint16_t pulses;
    uint16_t timings[RAW_TIMINGS];    // SIG_RAW: first min(pulses, RAW_TIMINGS) widths
} signal_t;

const char *detect_proto_name(sig_proto_t p);
// false = noise (or too short)
bool detect_analyze(const pulse_frame_t *f, signal_t *s);
// RadioHead frame (to,from,id,flags,payload) from ask_rx
void detect_radiohead(const uint8_t *data, uint8_t len, signal_t *s);

void detect_reset(void);
// Adds a received copy. Returns true if an older event is finished; it is in *out.
bool detect_add(const signal_t *s, uint32_t now_ms, signal_t *out);
// Returns true if the pending event is finished.
bool detect_flush(uint32_t now_ms, signal_t *out);
#endif
