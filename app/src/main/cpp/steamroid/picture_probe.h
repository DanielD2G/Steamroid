#pragma once
// Tells when a game first shows something: many games present black frames for a while. Until then a few frames per
// second are reduced to a small grid on the GPU and read back; after that nothing runs.
#include <stdint.h>

namespace steamroid {
static constexpr int kGridWidth = 32, kGridHeight = 18;

// The brightest of the samples of each cell. A single lit cell may be noise or a cursor.
static bool lit(const uint8_t *rgba) {
    int cells = 0;
    for (int i = 0; i < kGridWidth * kGridHeight; ++i) {
        const uint8_t *c = rgba + i * 4;
        cells += c[0] >= 32 || c[1] >= 32 || c[2] >= 32;
    }
    return cells >= 4;
}
} // namespace steamroid

#ifdef __ANDROID__
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/hardware_buffer.h>
#include <fcntl.h>
#include <poll.h>
#include <pthread.h>
#include <stddef.h>
#include <time.h>
#include <unistd.h>

namespace steamroid {
struct Grid {
    EGLDisplay display;
    EGLContext context;
    EGLSurface surface;
    GLuint program, target, texture, frame;
    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC client;
    PFNEGLCREATEIMAGEKHRPROC create;
    PFNEGLDESTROYIMAGEKHRPROC destroy;
    void (*attach)(GLenum, void *);

    // The display is the app's own too, so it is never terminated.
    void close() {
        if (context) {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            eglDestroyContext(display, context);
        }
        if (surface) eglDestroySurface(display, surface);
        eglReleaseThread();
        *this = {};
    }

    static GLuint shader(GLenum type, const char *text) {
        GLuint s = glCreateShader(type);
        glShaderSource(s, 1, &text, nullptr);
        glCompileShader(s);
        return s;
    }

    bool open() {
        if (context) return true;
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (!eglInitialize(display, nullptr, nullptr)) return false;
        const EGLint wanted[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_NONE};
        const EGLint small[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
        const EGLint version[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_NONE};
        EGLConfig config;
        EGLint n = 0;
        if (!eglChooseConfig(display, wanted, &config, 1, &n) || !n) return false;
        surface = eglCreatePbufferSurface(display, config, small);
        context = eglCreateContext(display, config, EGL_NO_CONTEXT, version);
        if (!surface || !context || !eglMakeCurrent(display, surface, surface, context)) return false;
        client = (PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC)eglGetProcAddress("eglGetNativeClientBufferANDROID");
        create = (PFNEGLCREATEIMAGEKHRPROC)eglGetProcAddress("eglCreateImageKHR");
        destroy = (PFNEGLDESTROYIMAGEKHRPROC)eglGetProcAddress("eglDestroyImageKHR");
        attach = (void (*)(GLenum, void *))eglGetProcAddress("glEGLImageTargetTexture2DOES");
        if (!client || !create || !destroy || !attach) return false;
        GLuint vertex = shader(GL_VERTEX_SHADER,
            "#version 300 es\n"
            "void main() { gl_Position = vec4(vec2(gl_VertexID & 1, gl_VertexID >> 1) * 4.0 - 1.0, 0, 1); }");
        GLuint fragment = shader(GL_FRAGMENT_SHADER,
            "#version 300 es\n"
            "precision highp float;\n"
            "uniform sampler2D image;\n"
            "out vec4 brightest;\n"
            "void main() {\n"
            "    vec2 cell = floor(gl_FragCoord.xy);\n"
            "    brightest = vec4(0);\n"
            "    for (int i = 0; i < 64; ++i) {\n"
            "        vec2 at = (cell + (vec2(i & 7, i >> 3) + 0.5) / 8.0) / vec2(32, 18);\n"
            "        brightest = max(brightest, textureLod(image, at, 0.0));\n"
            "    }\n"
            "}");
        program = glCreateProgram();
        glAttachShader(program, vertex);
        glAttachShader(program, fragment);
        glLinkProgram(program);
        GLint linked = 0;
        glGetProgramiv(program, GL_LINK_STATUS, &linked);
        glGenTextures(1, &target);
        glBindTexture(GL_TEXTURE_2D, target);
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, kGridWidth, kGridHeight);
        glGenFramebuffers(1, &frame);
        glBindFramebuffer(GL_FRAMEBUFFER, frame);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, target, 0);
        return linked && glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    }

    // 1 when the buffer shows something, 0 when it is black and -1 when it cannot be read.
    int look(AHardwareBuffer *buffer) {
        if (!open()) return -1;
        EGLImageKHR image = create(display, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, client(buffer), nullptr);
        if (!image) return -1;
        glGenTextures(1, &texture);
        glBindTexture(GL_TEXTURE_2D, texture);
        attach(GL_TEXTURE_2D, image);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glViewport(0, 0, kGridWidth, kGridHeight);
        glUseProgram(program);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        static uint8_t cells[kGridWidth * kGridHeight * 4];
        glReadPixels(0, 0, kGridWidth, kGridHeight, GL_RGBA, GL_UNSIGNED_BYTE, cells);
        bool read = glGetError() == GL_NO_ERROR;
        glDeleteTextures(1, &texture);
        destroy(display, image);
        return read ? lit(cells) : -1;
    }
};

struct PictureProbe {
    static constexpr int64_t kEvery = INT64_C(100000000);

    pthread_mutex_t hold = PTHREAD_MUTEX_INITIALIZER;
    pthread_cond_t offered = PTHREAD_COND_INITIALIZER;
    AHardwareBuffer *buffer = nullptr;
    int fence = -1;
    int64_t last = 0;
    unsigned game = 0;
    bool started = false;
    // 1 once the game showed something, 0 before, -1 when that cannot be told.
    int seen = 0;

    static int64_t now() {
        timespec t;
        clock_gettime(CLOCK_MONOTONIC, &t);
        return t.tv_sec * INT64_C(1000000000) + t.tv_nsec;
    }

    void drop() {
        if (buffer) AHardwareBuffer_release(buffer);
        if (fence >= 0) close(fence);
        buffer = nullptr;
        fence = -1;
    }

    void new_game() {
        pthread_mutex_lock(&hold);
        drop();
        ++game;
        last = 0;
        __atomic_store_n(&seen, 0, __ATOMIC_RELEASE);
        pthread_mutex_unlock(&hold);
    }

    // The fence stays the caller's.
    void offer(AHardwareBuffer *next, int ready) {
        if (__atomic_load_n(&seen, __ATOMIC_ACQUIRE)) return;
        pthread_mutex_lock(&hold);
        int64_t at = now();
        if (!buffer && at - last >= kEvery) {
            if (!started) {
                pthread_t thread;
                started = !pthread_create(&thread, nullptr, run, this);
                if (started) pthread_detach(thread);
                else __atomic_store_n(&seen, -1, __ATOMIC_RELEASE);
            }
            if (started) {
                last = at;
                AHardwareBuffer_acquire(next);
                buffer = next;
                fence = ready < 0 ? -1 : fcntl(ready, F_DUPFD_CLOEXEC, 0);
                pthread_cond_signal(&offered);
            }
        }
        pthread_mutex_unlock(&hold);
    }

    static void *run(void *self) {
        static_cast<PictureProbe *>(self)->watch();
        return nullptr;
    }

    void watch() {
        Grid grid = {};
        unsigned of = 0;
        int lit_before = 0;
        pthread_mutex_lock(&hold);
        for (;;) {
            if (!buffer) {
                pthread_cond_wait(&offered, &hold);
                continue;
            }
            AHardwareBuffer *image = buffer;
            int ready = fence;
            buffer = nullptr;
            fence = -1;
            if (of != game) lit_before = 0;
            of = game;
            pthread_mutex_unlock(&hold);
            if (ready >= 0) {
                pollfd wait = {ready, POLLIN, 0};
                poll(&wait, 1, 1000);
                close(ready);
            }
            int state = grid.look(image);
            AHardwareBuffer_release(image);
            pthread_mutex_lock(&hold);
            if (of != game) continue;
            // The game may be drawing into the buffer again by now, so one lit look is not enough.
            lit_before = state > 0 ? lit_before + 1 : 0;
            if (state < 0 || lit_before >= 2) {
                __atomic_store_n(&seen, state, __ATOMIC_RELEASE);
                pthread_mutex_unlock(&hold);
                grid.close();
                pthread_mutex_lock(&hold);
            }
        }
    }
};

static PictureProbe pictures;
} // namespace steamroid
#endif
