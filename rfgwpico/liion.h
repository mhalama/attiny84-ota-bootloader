// Hruby odhad nabiti jednoho Li-Ion clanku z napeti (maly odber, klidove
// napeti), mezi body linearne.
#ifndef LIION_H
#define LIION_H
#include <stdint.h>

static inline unsigned liion_percent(unsigned mv) {
    static const struct { uint16_t mv; uint8_t pct; } t[] = {
        {3300, 0}, {3500, 5}, {3680, 10}, {3730, 20}, {3770, 30}, {3790, 40},
        {3820, 50}, {3870, 60}, {3920, 70}, {3980, 80}, {4060, 90}, {4180, 100},
    };
    const unsigned n = sizeof t / sizeof t[0];
    if (mv <= t[0].mv) return 0;
    for (unsigned i = 1; i < n; i++)
        if (mv < t[i].mv)
            return t[i - 1].pct + (mv - t[i - 1].mv) * (t[i].pct - t[i - 1].pct)
                                  / (t[i].mv - t[i - 1].mv);
    return 100;
}
#endif
