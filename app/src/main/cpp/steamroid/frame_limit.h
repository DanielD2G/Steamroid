#pragma once
#include <stdint.h>

#include <frame_pacing.h>

// Spaces a game's frames, and says when Black may hear that one was shown. The game stops when all its images
// are waiting for that answer, so answering at the limit's rate holds the game itself, not only the picture.
struct FrameLimit {
    int64_t due;   // when the newest frame should be on screen
    unsigned most; // the most frames seen without an answer: the images the game may queue

    static int64_t period(unsigned limit, unsigned interval, int64_t refresh, bool even) {
        int64_t wanted = (INT64_C(1000000000) + limit / 2) / limit;
        unsigned vsyncs = even && !interval ? 1 : interval;
        int64_t least = refresh > 0 ? refresh * vsyncs : 0;
        return wanted > least ? wanted : least;
    }

    void queued(unsigned unanswered) {
        if (unanswered > most) most = unanswered;
    }

    // Returns the desired present time, 0 for as soon as possible.
    int64_t frame(int64_t now, int64_t period, DisplayTiming display, bool even) {
        int64_t target = due + period;
        // A late frame keeps the cadence only while it can be recovered: missed time is never run up as a debt.
        if (!due || target < now - period / 2 || target > now + 8 * period) {
            due = now;
            return 0;
        }
        if (even && target > now) target = snap(target, period, now, display);
        due = target;
        return even && target > now ? target : 0;
    }

    // When to answer for the newest frame. A game with `most` images starts its next frame on this answer,
    // so it lands half a period before the frame ahead of it is shown and the queue never grows. Above 125 FPS
    // that is less time than the frame, its scaling and the display take, so it lands one period earlier.
    int64_t answer(int64_t period) const {
        return due + (int64_t)(most > 1 ? most - 1 : 0) * period - period / 2 - (period < 8000000 ? period : 0);
    }

private:
    // On a refresh rate the limit divides, follow the real vsync: its period is only known to the nanosecond.
    static int64_t snap(int64_t target, int64_t period, int64_t now, DisplayTiming display) {
        const int64_t step = display.period;
        if (step <= 0 || display.vsync <= 0 || display.vsync > now || now - display.vsync > 8 * step) return target;
        int64_t off = period - (period + step / 2) / step * step;
        if (off > period / 100 || off < -period / 100) return target;
        return display.vsync + (target - display.vsync + step / 2) / step * step;
    }
};
