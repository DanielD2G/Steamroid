#pragma once
// What Android receives for each frame of the game: its own buffer, or the one that image_stage.h made from it, with a
// generated picture before it. Everything runs on the thread that serves the game, except what Android calls back.
#include <android/surface_control.h>
#include <math.h>
#include <pthread.h>
#include <stdlib.h>
#include <time.h>

#include "image_stage.h"
#include "interleave.h"

namespace steamroid {
enum class Generator { Off, On, Unsupported };

struct Beat {
    DisplayTiming display;
    int64_t wanted;
};

// How often pictures reach the screen and how evenly, counting both kinds.
struct ShownStats {
    int64_t last, since;
    unsigned count, generated;
    double sum, squares;

    void add(int64_t latch, bool made, int64_t delay, int64_t gpu) {
        if (latch <= last) return;
        double ms = last ? (double)(latch - last) / 1e6 : 0;
        last = latch;
        if (ms <= 0 || ms > 250) return;
        if (!count) since = latch;
        ++count;
        generated += made;
        sum += ms;
        squares += ms * ms;
        if (latch - since < INT64_C(5000000000)) return;
        double mean = sum / count, spread = squares / count - mean * mean;
        STAGE_LOG("shown=%.1f/s generated=%.1f/s spread_ms=%.2f delay_ms=%.1f gpu_ms=%.2f", 1000 / mean, 1000 / mean * generated / count,
                  spread > 0 ? sqrt(spread) : 0, (double)delay / 1e6, (double)gpu / 1e6);
        count = generated = 0;
        sum = squares = 0;
    }
};

struct Output {
    static constexpr int kGame = -1, kPictures = 8;

    struct Picture {
        StageImage image;
        int released;
        bool busy;
    };

    // One transaction, until Android says that it is on screen.
    struct Shown {
        ASurfaceControl *layer;
        ASurfaceTransaction_OnComplete then;
        void *context;
        unsigned epoch;
        int displaced;
        bool staged_before; // the game's previous buffer never reached the display: `consumed` is when it was free
        bool generated;
        int consumed;
        int64_t at;
    };

    enum { kClosed, kOpening, kReady, kFailed };
    int wanted_scaler, wanted_sharpness, wanted_engine;
    int opened;
    Beat beat;

    pthread_mutex_t hold = PTHREAD_MUTEX_INITIALIZER; // the pictures and the statistics
    pthread_cond_t returned = PTHREAD_COND_INITIALIZER;
    Picture pool[kPictures];
    unsigned epoch; // of the pool
    ShownStats stats;
    int64_t delay_ns;
    uint32_t generated_frames;

    ImageStage stage;
    Interleave interleave;
    unsigned revision, idle;
    Shown next;
    int on_layer = kGame, consumed = -1;
    unsigned layer_epoch;
    bool staged, scaled_place, game_pressure, layer_pressure;
    double game_x, game_y, game_scale;

    int64_t info[9];

    // Takes effect on the game's next frame, or when the GPU is ready: starting it on the game's thread would be seen.
    void want(int scaler, int sharpness, int engine) {
        if (engine < 0 || engine > (int)Engine::ZeroFg) engine = 0;
        __atomic_store_n(&wanted_scaler, scaler >= 0 && scaler <= (int)Scaler::Gsr ? scaler : 0, __ATOMIC_RELAXED);
        __atomic_store_n(&wanted_sharpness, sharpness < 0 ? 0 : sharpness > 100 ? 100 : sharpness, __ATOMIC_RELAXED);
        __atomic_store_n(&wanted_engine, engine, __ATOMIC_RELAXED);
        int closed = kClosed;
        if ((!scaler && !engine) || !__atomic_compare_exchange_n(&opened, &closed, kOpening, false, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE))
            return;
        pthread_t thread;
        if (pthread_create(&thread, nullptr, open, this)) __atomic_store_n(&opened, kFailed, __ATOMIC_RELEASE);
        else pthread_detach(thread);
    }

    static void *open(void *self) {
        auto *o = (Output *)self;
        __atomic_store_n(&o->opened, o->stage.open() ? kReady : kFailed, __ATOMIC_RELEASE);
        return nullptr;
    }

    // Whether the game has to leave every second refresh to a generated picture.
    bool halves() const {
        return __atomic_load_n(&opened, __ATOMIC_ACQUIRE) == kReady && stage.makes((Engine)__atomic_load_n(&wanted_engine, __ATOMIC_RELAXED));
    }

    static int64_t clock_ns() {
        timespec t;
        clock_gettime(CLOCK_MONOTONIC, &t);
        return t.tv_sec * INT64_C(1000000000) + t.tv_nsec;
    }

    void end() {
        stage.drop();
        drop_pictures();
        if (consumed >= 0) close(consumed);
        consumed = -1;
        on_layer = kGame;
        staged = scaled_place = game_pressure = layer_pressure = false;
        interleave = {};
        for (int64_t &i : info) __atomic_store_n(&i, 0, __ATOMIC_RELAXED);
    }

    // Black places the layer when a game starts and when it changes size, with new buffers both times.
    void position(ASurfaceTransaction *t, ASurfaceControl *layer, double x, double y) {
        game_x = x;
        game_y = y;
        scaled_place = false;
        stage.forget_imports();
        stage.history = false;
        ASurfaceTransaction_setPosition(t, layer, (int32_t)x, (int32_t)y);
    }

    void scale(ASurfaceTransaction *t, ASurfaceControl *layer, double x, double y) {
        game_scale = x;
        ASurfaceTransaction_setScale(t, layer, (float)x, (float)y);
    }

    void pressure(ASurfaceTransaction *t, ASurfaceControl *layer, bool on) {
        game_pressure = layer_pressure = on;
        ASurfaceTransaction_setEnableBackPressure(t, layer, on);
    }

    void show(ASurfaceTransaction *t, ASurfaceControl *layer, AHardwareBuffer *buffer, int ready) {
        AHardwareBuffer_Desc size;
        AHardwareBuffer_describe(buffer, &size);
        const uint32_t w = (uint32_t)lround(size.width * game_scale), h = (uint32_t)lround(size.height * game_scale);
        Scaler scaler = (Scaler)__atomic_load_n(&wanted_scaler, __ATOMIC_RELAXED);
        if (w <= size.width || h <= size.height) scaler = Scaler::Android;
        const Engine engine = (Engine)__atomic_load_n(&wanted_engine, __ATOMIC_RELAXED);
        Generator state = engine != Engine::None ? Generator::On : Generator::Off;
        const int64_t wanted_info[] = {size.width, size.height, w, h};
        for (unsigned i = 0; i < 4; ++i) __atomic_store_n(&info[i], wanted_info[i], __ATOMIC_RELAXED);

        const int64_t now = clock_ns();
        next = {layer, nullptr, nullptr, layer_epoch, on_layer, staged, false, consumed, now};
        consumed = -1;
        bool shown = (scaler != Scaler::Android || engine != Engine::None) &&
                     show_staged(t, layer, buffer, ready, size, w, h, scaler, engine, now, &state);
        if (shown) {
            if (ready >= 0) close(ready);
            idle = 0;
        } else {
            scaler = Scaler::Android;
            place(t, layer, false, 0, 0);
            if (layer_pressure != game_pressure) {
                layer_pressure = game_pressure;
                ASurfaceTransaction_setEnableBackPressure(t, layer, game_pressure);
            }
            ASurfaceTransaction_setBuffer(t, layer, buffer, ready);
            stage.history = false;
            on_layer = kGame;
            // The memory goes back when nothing has used it for a while.
            if (stage.width && ++idle == 120) {
                stage.drop();
                drop_pictures();
            }
        }
        staged = shown;
        __atomic_store_n(&info[4], (int64_t)scaler, __ATOMIC_RELAXED);
        __atomic_store_n(&info[5], (int64_t)state, __ATOMIC_RELAXED);
        __atomic_store_n(&info[7], shown ? stage.gpu_ns : 0, __ATOMIC_RELAXED);
    }

    void on_complete(ASurfaceTransaction *t, void *context, ASurfaceTransaction_OnComplete then) {
        next.then = then;
        next.context = context;
        follow(t, next);
    }

private:
    bool show_staged(ASurfaceTransaction *t, ASurfaceControl *layer, AHardwareBuffer *buffer, int ready, const AHardwareBuffer_Desc &size,
                     uint32_t w, uint32_t h, Scaler scaler, Engine engine, int64_t now, Generator *state) {
        int ready_now = __atomic_load_n(&opened, __ATOMIC_ACQUIRE);
        if (ready_now != kReady) {
            if (engine != Engine::None && ready_now == kFailed) *state = Generator::Unsupported;
            return false;
        }
        if (engine != Engine::None && !stage.makes(engine)) {
            *state = Generator::Unsupported;
            engine = Engine::None;
            if (scaler == Scaler::Android) return false;
        }
        const bool generate = engine != Engine::None;
        const bool scaled = scaler != Scaler::Android;
        Interleave::Plan plan = {};
        // Android takes a picture for a refresh about one refresh before it.
        if (generate) plan = interleave.frame(now, beat.wanted, stage.lag_ns + beat.display.period, beat.display, stage.history);
        else interleave = {};
        bool ok = stage.prepare(size.width, size.height, scaled ? w : size.width, scaled ? h : size.height, scaler, engine);
        if (revision != stage.revision) {
            revision = stage.revision;
            drop_pictures();
        }
        if (!ok) return false;

        int middle = plan.between && !stage.late() ? take() : -1;
        int real = take();
        if (real < 0) {
            give_back(middle);
            return false;
        }
        ImageStage::Job job = {buffer, ready, middle >= 0 ? &pool[middle].image : nullptr, &pool[real].image,
                               middle >= 0 ? pool[middle].released : -1, pool[real].released,
                               (float)__atomic_load_n(&wanted_sharpness, __ATOMIC_RELAXED) / 100, generate};
        ImageStage::Done done;
        if (!stage.run(job, now, &done)) {
            for (int fd : {done.consumed, done.middle, done.real})
                if (fd >= 0) close(fd);
            give_back(middle);
            give_back(real);
            return false;
        }
        for (int i : {middle, real}) {
            if (i < 0 || pool[i].released < 0) continue;
            close(pool[i].released);
            pool[i].released = -1;
        }
        if (done.made) {
            ASurfaceTransaction *before = ASurfaceTransaction_create();
            place(before, layer, scaled, w, h);
            hold_back(before, layer);
            ASurfaceTransaction_setDesiredPresentTime(before, plan.middle);
            ASurfaceTransaction_setBuffer(before, layer, pool[middle].image.buffer, done.middle);
            follow(before, {layer, nullptr, nullptr, layer_epoch, on_layer, true, true, -1, now});
            ASurfaceTransaction_apply(before);
            ASurfaceTransaction_delete(before);
            next.displaced = middle;
            next.epoch = epoch;
        } else {
            give_back(middle);
        }
        place(t, layer, scaled, w, h);
        if (generate) hold_back(t, layer);
        if (plan.real) ASurfaceTransaction_setDesiredPresentTime(t, plan.real);
        ASurfaceTransaction_setBuffer(t, layer, pool[real].image.buffer, done.real);
        on_layer = real;
        layer_epoch = epoch;
        consumed = done.consumed;
        return true;
    }

    void place(ASurfaceTransaction *t, ASurfaceControl *layer, bool scaled, uint32_t w, uint32_t h) {
        if (scaled == scaled_place) return;
        scaled_place = scaled;
        if (scaled) {
            double width = stage.width * game_scale, height = stage.height * game_scale;
            ASurfaceTransaction_setPosition(t, layer, (int32_t)lround(game_x + (width - w) / 2), (int32_t)lround(game_y + (height - h) / 2));
            ASurfaceTransaction_setScale(t, layer, 1, 1);
        } else {
            ASurfaceTransaction_setPosition(t, layer, (int32_t)game_x, (int32_t)game_y);
            ASurfaceTransaction_setScale(t, layer, (float)game_scale, (float)game_scale);
        }
    }

    // Without it Android would skip the generated picture when the game's own is already there.
    void hold_back(ASurfaceTransaction *t, ASurfaceControl *layer) {
        if (layer_pressure) return;
        layer_pressure = true;
        ASurfaceTransaction_setEnableBackPressure(t, layer, true);
    }

    void follow(ASurfaceTransaction *t, const Shown &shown) {
        auto *copy = (Shown *)malloc(sizeof(Shown));
        if (!copy) abort();
        *copy = shown;
        ASurfaceControl_acquire(copy->layer);
        ASurfaceTransaction_setOnComplete(t, copy, completed);
    }

    static void completed(void *context, ASurfaceTransactionStats *stats);

    // A picture that the display has let go of, or room for another one. -1 when Android holds them all.
    int take() {
        timespec until;
        clock_gettime(CLOCK_REALTIME, &until);
        until.tv_nsec += 100000000;
        if (until.tv_nsec >= 1000000000) until.tv_nsec -= 1000000000, ++until.tv_sec;
        pthread_mutex_lock(&hold);
        for (;;) {
            int found = -1, empty = -1;
            for (int i = 0; i < kPictures; ++i) {
                Picture &p = pool[i];
                if (p.busy) continue;
                if (!p.image.handle) {
                    if (empty < 0) empty = i;
                    continue;
                }
                pollfd fence = {p.released, POLLIN, 0};
                if (p.released < 0 || poll(&fence, 1, 0) == 1) {
                    found = i;
                    break;
                }
                if (found < 0) found = -2 - i;
            }
            if (found < 0 && empty >= 0 && stage.output(pool[empty].image)) {
                pool[empty].released = -1;
                found = empty;
            } else if (found < -1) {
                found = -2 - found;
            }
            if (found >= 0) pool[found].busy = true;
            if (found >= 0 || pthread_cond_timedwait(&returned, &hold, &until)) {
                pthread_mutex_unlock(&hold);
                return found;
            }
        }
    }

    void give_back(int i) {
        if (i < 0) return;
        pthread_mutex_lock(&hold);
        pool[i].busy = false;
        pthread_mutex_unlock(&hold);
    }

    void drop_pictures() {
        pthread_mutex_lock(&hold);
        ++epoch;
        for (Picture &p : pool) {
            if (!p.image.handle) continue;
            if (p.released >= 0) close(p.released);
            stage.destroy(p.image);
            p = {{}, -1, false};
        }
        pthread_mutex_unlock(&hold);
    }
};

static Output output;
// What Black reads as the release of the game's previous buffer, inside its own callback.
static __thread int previous_release;

inline void Output::completed(void *context, ASurfaceTransactionStats *result) {
    Shown shown = *(Shown *)context;
    free(context);
    int fence = ASurfaceTransactionStats_getPreviousReleaseFenceFd(result, shown.layer);
    int64_t latch = ASurfaceTransactionStats_getLatchTime(result);
    pthread_mutex_lock(&output.hold);
    if (shown.displaced >= 0) {
        if (shown.epoch == output.epoch) {
            output.pool[shown.displaced].released = fence;
            output.pool[shown.displaced].busy = false;
            pthread_cond_signal(&output.returned);
        } else if (fence >= 0) {
            close(fence);
        }
        fence = -1;
    }
    if (shown.generated) {
        __atomic_add_fetch(&output.generated_frames, 1, __ATOMIC_RELAXED);
    } else if (latch > shown.at) {
        output.delay_ns += output.delay_ns ? (latch - shown.at - output.delay_ns) / 16 : latch - shown.at;
        __atomic_store_n(&output.info[8], output.delay_ns, __ATOMIC_RELAXED);
    }
    output.stats.add(latch, shown.generated, output.delay_ns, __atomic_load_n(&output.info[7], __ATOMIC_RELAXED));
    pthread_mutex_unlock(&output.hold);
    ASurfaceControl_release(shown.layer);
    if (!shown.then) return;
    if (shown.staged_before) {
        if (fence >= 0) close(fence);
        fence = shown.consumed;
    }
    previous_release = fence;
    shown.then(shown.context, result);
}
} // namespace steamroid
