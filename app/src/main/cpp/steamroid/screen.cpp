// Black's own display server, plus the times Android latched each frame, a frame limit that can change while playing,
// scaling and generated frames, and a way to hand over to another build of this library.
#include <jni.h>
#include <stdint.h>

#include <android/log.h>
#include <android/surface_control.h>
#include <channel.h>
#include <fcntl.h>
#include <pthread.h>
#include <time.h>

#define LatchStats BlackLatchStats
#include <latch_stats.h>
#undef LatchStats
#define FramePacing BlackFramePacing
#include <frame_pacing.h>
#undef FramePacing
#include "frame_limit.h"
#include "output.h"
#include "picture_probe.h"

namespace steamroid {
static constexpr unsigned kLatches = 1024;
static uint32_t latched_frames;
static int64_t latches[kLatches];
} // namespace steamroid

struct LatchStats : BlackLatchStats {
    LatchWindow add(int64_t latch) {
        if (latch > last) {
            using namespace steamroid;
            uint32_t n = __atomic_load_n(&latched_frames, __ATOMIC_RELAXED);
            __atomic_store_n(&latches[n % kLatches], latch, __ATOMIC_RELAXED);
            __atomic_store_n(&latched_frames, n + 1, __ATOMIC_RELEASE);
        }
        return BlackLatchStats::add(latch);
    }
};

namespace steamroid {
static unsigned wanted_limit;
static bool wanted_even = true;

// Answers to the game in the order it presented; `hold` guards them. Taken after Black's own lock, never before.
struct Answer {
    int64_t at;
    Message msg;
    int fence;
};
static pthread_mutex_t hold = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t changed;
static Answer answers[BLACK_SLOTS];
static unsigned answers_first, answers_count, answers_ready;
static int game = -1;
static bool worker;
static FrameLimit limiter;

static int64_t now_ns() {
    timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * INT64_C(1000000000) + t.tv_nsec;
}

static Answer &answer(unsigned i) { return answers[(answers_first + i) % BLACK_SLOTS]; }

static void send_first() {
    Answer a = answer(0);
    ++answers_first;
    --answers_count;
    --answers_ready;
    int rc = send_packet(game, &a.msg, a.fence);
    if (a.fence >= 0) close(a.fence);
    if (rc) shutdown(game, SHUT_RDWR);
}

static void *send_answers(void *) {
    pthread_mutex_lock(&hold);
    for (;;) {
        if (!answers_ready) {
            pthread_cond_wait(&changed, &hold);
            continue;
        }
        int64_t at = answer(0).at;
        if (at > now_ns()) {
            timespec until = {(time_t)(at / 1000000000), (long)(at % 1000000000)};
            pthread_cond_timedwait(&changed, &hold, &until);
            continue;
        }
        send_first();
    }
}

static bool start_worker() {
    if (worker) return true;
    pthread_condattr_t monotonic;
    pthread_condattr_init(&monotonic);
    pthread_condattr_setclock(&monotonic, CLOCK_MONOTONIC);
    pthread_cond_init(&changed, &monotonic);
    pthread_condattr_destroy(&monotonic);
    pthread_t thread;
    worker = !pthread_create(&thread, nullptr, send_answers, nullptr);
    if (worker) pthread_detach(thread);
    return worker;
}

static void new_game(int fd) {
    for (unsigned i = 0; i < answers_ready; ++i)
        if (answer(i).fence >= 0) close(answer(i).fence);
    answers_first = answers_count = answers_ready = 0;
    if (game >= 0) close(game);
    game = fcntl(fd, F_DUPFD_CLOEXEC, 0);
    limiter = {};
}
} // namespace steamroid

struct FramePacing : BlackFramePacing {
    static PresentMode policy(unsigned interval, uint32_t flags) {
        return __atomic_load_n(&steamroid::wanted_even, __ATOMIC_RELAXED) ? BlackFramePacing::policy(interval, flags)
                                                                         : PresentMode::Immediate;
    }

    int64_t schedule(unsigned interval, DisplayTiming display, int64_t now, unsigned preferred = 0) {
        using namespace steamroid;
        unsigned limit = __atomic_load_n(&wanted_limit, __ATOMIC_RELAXED);
        bool even = __atomic_load_n(&wanted_even, __ATOMIC_RELAXED);
        int64_t shown = 0, at = 0;
        pthread_mutex_lock(&hold);
        limiter.queued(answers_count + 1);
        const bool halves = output.halves() && display.period > 0;
        even |= halves;
        if (limit || halves) {
            int64_t period = limit ? FrameLimit::period(limit, interval, display.period, even) : 0;
            if (halves && period < 2 * display.period) period = 2 * display.period;
            shown = limiter.frame(now, period, display, even);
            at = limiter.answer(period);
        } else {
            limiter.due = 0;
        }
        if (answers_count < BLACK_SLOTS) answer(answers_count++) = {at, {}, -1};
        pthread_mutex_unlock(&hold);
        output.beat = {display, shown};
        if (!limit && !halves) return BlackFramePacing::schedule(interval, display, now, preferred);
        target = 0;
        return shown;
    }
};

namespace steamroid {
static int send(int fd, const Message *msg, int fence) {
    if (msg->type == CONNECTED) {
        pictures.new_game();
        output.end();
        pthread_mutex_lock(&hold);
        new_game(fd);
        pthread_mutex_unlock(&hold);
    }
    if (msg->type != COMPLETE) return send_packet(fd, msg, fence);
    pthread_mutex_lock(&hold);
    int rc = 0;
    // A frame presented without a policy has no entry: that is not a local game.
    if (!answers_ready && (!answers_count || answer(0).at <= now_ns() || !start_worker())) {
        if (answers_count) ++answers_first, --answers_count;
        rc = send_packet(fd, msg, fence);
    } else {
        Answer &a = answer(answers_ready++);
        a.msg = *msg;
        a.fence = fence < 0 ? -1 : fcntl(fence, F_DUPFD_CLOEXEC, 0);
        if (fence >= 0 && a.fence < 0) rc = -errno;
        pthread_cond_signal(&changed);
    }
    pthread_mutex_unlock(&hold);
    return rc;
}

// Without even spacing a frame must not wait behind the one before it either.
static void back_pressure(ASurfaceTransaction *t, ASurfaceControl *layer, bool on) {
    output.pressure(t, layer, on && __atomic_load_n(&wanted_even, __ATOMIC_RELAXED));
}

static void set_buffer(ASurfaceTransaction *t, ASurfaceControl *layer, AHardwareBuffer *buffer, int fence) {
    pictures.offer(buffer, fence);
    output.show(t, layer, buffer, fence);
}

static void set_position(ASurfaceTransaction *t, ASurfaceControl *layer, double x, double y) { output.position(t, layer, x, y); }

static void set_scale(ASurfaceTransaction *t, ASurfaceControl *layer, double x, double y) { output.scale(t, layer, x, y); }

// Frames of the game that Android has not answered yet.
static unsigned in_flight;
static ASurfaceTransaction_OnComplete black_answer;

// When the game came back to a window, until its next frame is there.
static int64_t back_at;

static void answered(void *context, ASurfaceTransactionStats *stats) {
    const int64_t back = __atomic_exchange_n(&back_at, 0, __ATOMIC_ACQ_REL);
    if (back) __android_log_print(ANDROID_LOG_INFO, "BlackScreen", "First frame %.1f ms after coming back",
                                  (double)(ASurfaceTransactionStats_getLatchTime(stats) - back) / 1e6);
    black_answer(context, stats);
    __atomic_sub_fetch(&in_flight, 1, __ATOMIC_RELEASE);
}

static void on_complete(ASurfaceTransaction *t, void *context, ASurfaceTransaction_OnComplete then) {
    black_answer = then;
    __atomic_add_fetch(&in_flight, 1, __ATOMIC_RELAXED);
    output.on_complete(t, context, answered);
}

static int release_fence(ASurfaceTransactionStats *, ASurfaceControl *) { return previous_release; }

// What the open game shows. Black hangs it from the window it starts in; a game that goes on in another window has it
// moved to a layer of that one. Black's own lock guards them.
struct Shown {
    ASurfaceControl *picture, *place;
    int width, height; // of the window that Black laid the picture out for
};
static Shown shown;
static ASurfaceControl *open_picture(ANativeWindow *window, const char *name);
static void close_picture();

static void reparent(ASurfaceTransaction *t, ASurfaceControl *layer, ASurfaceControl *parent) {
    if (!parent) {
        output.end();
        close_picture();
    }
    ASurfaceTransaction_reparent(t, layer, parent);
}
} // namespace steamroid

namespace steamroid {
static int listener = -1;

static int listening_channel(uid_t uid, int server) {
    int fd = channel(uid, server);
    __atomic_store_n(&listener, fd, __ATOMIC_RELEASE);
    return fd;
}
} // namespace steamroid

#define channel steamroid::listening_channel
#define ASurfaceControl_createFromWindow steamroid::open_picture
#define send_packet steamroid::send
#define ASurfaceTransaction_setEnableBackPressure steamroid::back_pressure
#define ASurfaceTransaction_setBuffer steamroid::set_buffer
#define ASurfaceTransaction_setPosition steamroid::set_position
#define ASurfaceTransaction_setScale steamroid::set_scale
#define ASurfaceTransaction_setOnComplete steamroid::on_complete
#define ASurfaceTransaction_reparent steamroid::reparent
#define ASurfaceTransactionStats_getPreviousReleaseFenceFd steamroid::release_fence
#include <screen.cpp>
#undef ASurfaceTransactionStats_getPreviousReleaseFenceFd
#undef ASurfaceTransaction_reparent
#undef ASurfaceTransaction_setOnComplete
#undef ASurfaceTransaction_setScale
#undef ASurfaceTransaction_setPosition
#undef ASurfaceTransaction_setBuffer
#undef ASurfaceTransaction_setEnableBackPressure
#undef send_packet
#undef ASurfaceControl_createFromWindow
#undef channel

namespace steamroid {
static ASurfaceControl *open_picture(ANativeWindow *window, const char *name) {
    ASurfaceControl *layer = ASurfaceControl_createFromWindow(window, name);
    pthread_mutex_lock(&lock);
    shown = {layer, nullptr, width, height};
    pthread_mutex_unlock(&lock);
    return layer;
}

static void close_picture() {
    pthread_mutex_lock(&lock);
    ASurfaceControl *place = shown.place;
    shown = {};
    pthread_mutex_unlock(&lock);
    if (place) ASurfaceControl_release(place);
}

static void hang_picture(ASurfaceControl *place) {
    ASurfaceTransaction *t = ASurfaceTransaction_create();
    if (place) ASurfaceTransaction_setZOrder(t, place, 1);
    ASurfaceTransaction_reparent(t, shown.picture, place);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
    if (shown.place) ASurfaceControl_release(shown.place);
    shown.place = place;
}

// The picture keeps the size it was laid out for, so what changes with the window is the place it hangs from.
static bool move_picture(ANativeWindow *to, int w, int h) {
    if (!shown.picture || shown.width <= 0 || shown.height <= 0) return false;
    ASurfaceControl *place = ASurfaceControl_createFromWindow(to, "Black place");
    if (!place) return false;
    const float x = (float)w / (float)shown.width, y = (float)h / (float)shown.height, scale = x < y ? x : y;
    if (w != shown.width || h != shown.height) {
        ASurfaceTransaction *t = ASurfaceTransaction_create();
        ASurfaceTransaction_setPosition(t, place, (int32_t)(((float)w - (float)shown.width * scale) / 2),
                                        (int32_t)(((float)h - (float)shown.height * scale) / 2));
        ASurfaceTransaction_setScale(t, place, scale, scale);
        ASurfaceTransaction_apply(t);
        ASurfaceTransaction_delete(t);
    }
    hang_picture(place);
    return true;
}
} // namespace steamroid

// The window goes away and the game stays, stopped by the app, with its connection and its picture. False when no game
// shows anything. With enter() this takes the place of display(), which ends the game instead.
extern "C" JNIEXPORT jboolean JNICALL Java_com_danielg_droiddeck_black_BlackActivity_leave(JNIEnv *, jclass) {
    pthread_mutex_lock(&lock);
    ANativeWindow *old = active >= 0 && steamroid::shown.picture ? window : nullptr;
    if (old) {
        window = nullptr;
        pad = {};
        if (input) black_input_write(input, attached || touchscreen, &pad);
        steamroid::hang_picture(nullptr);
    }
    pthread_mutex_unlock(&lock);
    if (!old) return JNI_FALSE;
    player.vibrate({});
    ANativeWindow_release(old);
    return JNI_TRUE;
}

// The game that stayed goes on in this window, once the app lets it. False when it is gone.
extern "C" JNIEXPORT jboolean JNICALL Java_com_danielg_droiddeck_black_BlackActivity_enter(JNIEnv *env, jclass, jobject surface,
                                                                                         jint w, jint h) {
    ANativeWindow *next = ANativeWindow_fromSurface(env, surface);
    if (!next) return JNI_FALSE;
    pthread_mutex_lock(&lock);
    const bool moved = active >= 0 && !window && steamroid::move_picture(next, w, h);
    if (moved) {
        window = next;
        width = w;
        height = h;
    }
    pthread_mutex_unlock(&lock);
    if (!moved) {
        ANativeWindow_release(next);
        return JNI_FALSE;
    }
    // Black gives up on a frame that takes seconds, and the time it was stopped counts.
    for (int i = 0; i < 100 && __atomic_load_n(&steamroid::in_flight, __ATOMIC_ACQUIRE); ++i) usleep(2000);
    LOG("Back in a window of %dx%d, %u frames in flight", w, h, __atomic_load_n(&steamroid::in_flight, __ATOMIC_ACQUIRE));
    __atomic_store_n(&steamroid::back_at, monotonic_ns(), __ATOMIC_RELEASE);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jint JNICALL Java_com_danielg_droiddeck_black_BlackActivity_frames(JNIEnv *, jclass) {
    return static_cast<jint>(__atomic_load_n(&steamroid::latched_frames, __ATOMIC_RELAXED));
}

extern "C" JNIEXPORT jint JNICALL Java_com_danielg_droiddeck_black_BlackActivity_picture(JNIEnv *, jclass) {
    return __atomic_load_n(&steamroid::pictures.seen, __ATOMIC_ACQUIRE);
}

JNI(limit)(JNIEnv *, jclass, jint fps, jboolean even) {
    __atomic_store_n(&steamroid::wanted_limit, fps > 0 ? (unsigned)fps : 0, __ATOMIC_RELAXED);
    __atomic_store_n(&steamroid::wanted_even, even != JNI_FALSE, __ATOMIC_RELAXED);
}

JNI(output)(JNIEnv *, jclass, jint scaler, jint sharpness, jint engine) {
    steamroid::output.want(scaler, sharpness, engine);
}

// The size the game draws, the size shown, the scaler in use, the state of the generated frames, how many there were,
// and in nanoseconds the GPU's work for each frame and the time from a frame to the screen.
JNI(outputInfo)(JNIEnv *env, jclass, jlongArray out) {
    using steamroid::output;
    __atomic_store_n(&output.info[6], (int64_t)__atomic_load_n(&output.generated_frames, __ATOMIC_RELAXED), __ATOMIC_RELAXED);
    constexpr jsize count = sizeof(output.info) / sizeof(*output.info);
    jsize room = env->GetArrayLength(out);
    for (jsize i = 0; i < count && i < room; ++i) {
        jlong value = __atomic_load_n(&output.info[i], __ATOMIC_RELAXED);
        env->SetLongArrayRegion(out, i, 1, &value);
    }
}

// Copies the latch times from frame `since` on and returns the count so far; the caller asks again from there.
extern "C" JNIEXPORT jint JNICALL Java_com_danielg_droiddeck_black_BlackActivity_latches(JNIEnv *env, jclass, jint since,
                                                                                       jlongArray out) {
    using namespace steamroid;
    uint32_t count = __atomic_load_n(&latched_frames, __ATOMIC_ACQUIRE);
    uint32_t n = count - (uint32_t)since;
    uint32_t room = (uint32_t)env->GetArrayLength(out);
    if (room > kLatches) room = kLatches;
    if (n > room) n = room;
    for (uint32_t i = 0; i < n; ++i) {
        jlong at = __atomic_load_n(&latches[(count - n + i) % kLatches], __ATOMIC_RELAXED);
        env->SetLongArrayRegion(out, (jsize)i, 1, &at);
    }
    return static_cast<jint>(count);
}

// Only valid while serve() runs, which owns and closes the listener.
JNI(stopServing)(JNIEnv *env, jclass type) {
    Java_com_danielg_droiddeck_black_BlackActivity_display(env, type, nullptr, 0, 0, -1, -1);
    int fd = __atomic_exchange_n(&steamroid::listener, -1, __ATOMIC_ACQ_REL);
    if (fd >= 0) shutdown(fd, SHUT_RDWR);
    pthread_mutex_lock(&steamroid::hold);
    steamroid::new_game(-1);
    pthread_mutex_unlock(&steamroid::hold);
}

// ART binds a native method to the first library that has it. Registering moves BlackActivity to the one loaded last, so
// every native method of BlackActivity must be listed here.
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass type = env->FindClass("com/danielg/droiddeck/black/BlackActivity");
    if (!type) return JNI_ERR;
#define METHOD(name, signature) \
    {#name, signature, reinterpret_cast<void *>(Java_com_danielg_droiddeck_black_BlackActivity_##name)}
    const JNINativeMethod methods[] = {
        METHOD(serve, "()V"),
        METHOD(stopServing, "()V"),
        METHOD(display, "(Landroid/view/Surface;IIII)V"),
        METHOD(leave, "()Z"),
        METHOD(enter, "(Landroid/view/Surface;II)Z"),
        METHOD(refresh, "(FJ)V"),
        METHOD(vsync, "(J)V"),
        METHOD(controller, "(ZZISSSSII)V"),
        METHOD(frames, "()I"),
        METHOD(picture, "()I"),
        METHOD(limit, "(IZ)V"),
        METHOD(latches, "(I[J)I"),
        METHOD(output, "(III)V"),
        METHOD(outputInfo, "([J)V"),
#ifdef BLACK_SCALER
        METHOD(replaceScaler, "(Z)V"),
        METHOD(gameScaler, "([I)V"),
#endif
    };
#undef METHOD
    // An older app may lack one of them.
    for (const JNINativeMethod &method : methods)
        if (env->RegisterNatives(type, &method, 1)) env->ExceptionClear();
    return JNI_VERSION_1_6;
}
