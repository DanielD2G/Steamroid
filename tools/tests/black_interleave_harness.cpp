// Plays a game against Interleave and prints one line per picture on screen: microseconds, and 1 if it is a generated one.
#include "interleave.h"

#include <stdio.h>
#include <stdlib.h>

int main(int, char **argv) {
    const double fps = atof(argv[1]), hz = atof(argv[2]);
    const int64_t work = atoll(argv[3]) * 1000, jitter = atoll(argv[4]) * 1000;
    const bool limited = atoi(argv[5]);
    const int burst = atoi(argv[6]);
    const int64_t refresh = (int64_t)(1e9 / hz), period = (int64_t)(1e9 / fps);
    Interleave pace = {};
    int64_t last = 0, due = 1000000000;
    unsigned noise = 1;
    for (int i = 0; i < 1200; ++i) {
        noise = noise * 1103515245 + 12345;
        // After its pause at frame 600 the game sends a few at once.
        due += i == 600 ? 400000000 : i > 600 && i <= 600 + burst ? 1000000 : period;
        int64_t early = limited ? period / 2 : 0;
        int64_t now = due - early + (jitter ? (int64_t)(noise >> 8) % jitter : 0);
        DisplayTiming display = {now / refresh * refresh, refresh, 0};
        Interleave::Plan plan = pace.frame(now, limited ? due : 0, work, display, i > 0);
        for (int made = plan.between; made >= 0; --made) {
            int64_t at = made ? plan.middle : plan.real, ready = now + work;
            int64_t latch = ((at > ready ? at : ready) + refresh / 2) / refresh * refresh;
            if (latch <= last) latch = last + refresh;
            last = latch;
            printf("%lld %d %lld\n", (long long)latch / 1000, made, (long long)(latch - now) / 1000);
        }
    }
}
