#pragma once
#include <stdint.h>

#include <frame_pacing.h>

// Places a generated picture halfway between two frames of the game. The generated one needs the newer frame, so that
// frame waits half a period: it is the least delay that keeps both evenly spaced.
struct Interleave {
    struct Plan {
        int64_t middle, real; // desired present times, 0 for as soon as possible
        bool between;         // whether there is a generated picture
    };

    int64_t period;  // of the game's frames
    int64_t shown;   // when the newest frame should be on screen
    int64_t arrived; // the last frame's own time
    int64_t delay;   // from the frame's own time to when the generated picture can be shown
    int64_t newest;  // the last present time given out
    unsigned behind; // frames in a row whose generated picture found its refresh taken

    static constexpr int64_t kGap = INT64_C(100000000);
    static constexpr unsigned kBehind = 8;

    // `wanted` is when the game's frame was due, 0 if it had no time of its own. `work` is how long after now the
    // generated picture is expected to be ready.
    Plan frame(int64_t now, int64_t wanted, int64_t work, DisplayTiming display, bool history) {
        const int64_t step = display.period;
        int64_t own = wanted > now ? wanted : now;
        int64_t since = arrived ? own - arrived : 0;
        arrived = own;
        bool gap = since <= 0 || since > kGap || (period && since > 5 * period / 2 && since > 4 * step);
        if (gap || !period) period = since > 0 && since <= kGap ? since : 0;
        else period += (since - period) / 8;

        // FrameLimit shows a frame up to a period and a half after the game hands it over, in case the next ones take
        // longer. The slowest of the last frames says how much of that is needed, so it can also be negative.
        int64_t need = now + work - own;
        if (need > kGap) need = kGap;
        delay = need > delay || gap ? need : delay - (delay - need) / 32;

        int64_t ready = own + delay;
        // Two pictures need two refreshes: FrameLimit holds the game to that, but not from its first frame.
        if (gap || !history || period / 2 < step - step / 10) {
            shown = ready + period / 2;
            newest = 0;
            return {0, 0, false};
        }
        int64_t middle = shown + period / 2, error = ready - middle;
        middle += error > period / 2 || error < -period ? error : error / 8;
        shown = middle + period / 2;
        Plan plan = {snap(middle, now, display), snap(shown, now, display), true};
        // When the pictures fill every refresh there is no choosing between two of them, and those already waiting can
        // only be caught up with by leaving one out.
        if (newest && period < 5 * step / 2 && middle > newest + step / 4 && middle < newest + 7 * step / 4) plan.middle = newest + step;
        behind = plan.middle > newest ? 0 : behind + 1;
        if (plan.middle < newest || behind >= kBehind) {
            plan.between = false;
            behind = 0;
        } else if (plan.middle <= newest) {
            plan.middle = newest + step;
        }
        int64_t first = plan.between ? plan.middle : newest;
        if (plan.real <= first || (plan.between && period < 5 * step / 2)) plan.real = first + step;
        newest = plan.real;
        return plan;
    }

private:
    static int64_t snap(int64_t at, int64_t now, DisplayTiming display) {
        const int64_t step = display.period;
        if (step <= 0 || display.vsync <= 0 || display.vsync > now || now - display.vsync > 8 * step) return at;
        return display.vsync + (at - display.vsync + step / 2) / step * step;
    }
};
