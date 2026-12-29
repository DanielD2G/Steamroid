// Plays a game against FrameLimit the way Black and SurfaceFlinger do, and prints one line per frame:
// when the game started it, when it was shown, in microseconds.
#include "frame_limit.h"

#include <stdio.h>
#include <stdlib.h>
#include <vector>

int main(int, char **argv) {
    const unsigned limit = atoi(argv[1]), images = atoi(argv[2]), interval = atoi(argv[3]);
    const bool even = atoi(argv[4]);
    const int64_t refresh = (int64_t)(1e9 / atof(argv[5])), render = atoll(argv[6]) * 1000;
    const int count = 1200, stall = 600;
    FrameLimit pace = {};
    std::vector<int64_t> answered, shown, started;
    int64_t now = 1000000000, last = 0;
    for (int i = 0; i < count; ++i) {
        // Black records a frame once an image is free: the one on screen and the ones on their way are not.
        int needed = i - (int)images + 1;
        if (needed >= 0 && answered[needed] > now) now = answered[needed];
        started.push_back(now);
        now += i == stall ? 100000000 : render;
        unsigned waiting = 1;
        for (int j = i; j-- > 0 && answered[j] > now;) ++waiting;
        DisplayTiming display = {now / refresh * refresh, refresh, 0};
        int64_t period = FrameLimit::period(limit, interval, refresh, even);
        pace.queued(waiting);
        int64_t target = pace.frame(now, period, display, even), at = pace.answer(period);
        int64_t from = target > now ? target : now;
        int64_t latch = (from + refresh - 1) / refresh * refresh;
        if (interval && latch <= last) latch = last + refresh;
        last = latch;
        shown.push_back(latch);
        answered.push_back(at > latch ? at : latch);
        if (i && answered[i] < answered[i - 1]) answered[i] = answered[i - 1];
    }
    for (int i = 0; i < count; ++i) printf("%lld %lld\n", (long long)started[i] / 1000, (long long)shown[i] / 1000);
}
