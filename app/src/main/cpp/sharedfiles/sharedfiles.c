// Preloaded into Black for a game whose files another app holds. SharedGames.kt leaves an empty file of the right
// size, marked with the sticky bit, where each file belongs; opening one asks Steamroid for the real descriptor.
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdarg.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/un.h>
#include <unistd.h>

// A game asks for thousands of files while it loads, from many threads at once, and each answer goes through two apps.
#define LINKS 6
struct link { pthread_mutex_t lock; int fd; pid_t pid; };
static struct link links[LINKS] = {[0 ... LINKS - 1] = {PTHREAD_MUTEX_INITIALIZER, -1, 0}};

// The first free link, so that a single thread always uses the same one; the caller unlocks it.
static struct link *take_link(void) {
    static unsigned turn;
    for (int i = 0; i < LINKS; i++) if (!pthread_mutex_trylock(&links[i].lock)) return &links[i];
    struct link *link = &links[__atomic_fetch_add(&turn, 1, __ATOMIC_RELAXED) % LINKS];
    pthread_mutex_lock(&link->lock);
    return link;
}

static void drop_link(struct link *link) {
    if (link->fd >= 0) close(link->fd);
    link->fd = -1;
}

static int connect_app(struct link *link) {
    if (link->fd >= 0 && link->pid == getpid()) return link->fd;
    drop_link(link);
    const char *name = getenv("STEAMROID_FILES_SOCKET");
    struct sockaddr_un at = {.sun_family = AF_UNIX};
    size_t len = name ? strlen(name) : 0;
    if (!len || len >= sizeof(at.sun_path) - 1) return -1;
    memcpy(at.sun_path + 1, name, len);
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return -1;
    if (connect(fd, (struct sockaddr *)&at, offsetof(struct sockaddr_un, sun_path) + 1 + len)) {
        close(fd);
        return -1;
    }
    link->pid = getpid();
    return link->fd = fd;
}

// The descriptor, -1 when the app refused, -2 when the link broke.
static int ask(struct link *link, const char *path, size_t len) {
    int fd = connect_app(link);
    if (fd < 0) return -2;
    for (size_t sent = 0; sent < len;) {
        ssize_t n = send(fd, path + sent, len - sent, MSG_NOSIGNAL);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -2;
        sent += (size_t)n;
    }
    char status = 0;
    union { struct cmsghdr align; char bytes[CMSG_SPACE(sizeof(int))]; } control;
    struct iovec io = {&status, 1};
    struct msghdr msg = {.msg_iov = &io, .msg_iovlen = 1, .msg_control = &control, .msg_controllen = sizeof(control)};
    ssize_t n;
    do n = recvmsg(fd, &msg, MSG_CMSG_CLOEXEC); while (n < 0 && errno == EINTR);
    if (n != 1) return -2;
    struct cmsghdr *c = CMSG_FIRSTHDR(&msg);
    if (status != 1 || !c || c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS) return -1;
    int out;
    memcpy(&out, CMSG_DATA(c), sizeof(out));
    return out;
}

static int resolve(int fd, int flags) {
    if (fd < 0 || (flags & O_ACCMODE) != O_RDONLY || (flags & (O_PATH | O_DIRECTORY))) return fd;
    int saved = errno;
    struct stat st, real;
    if (fstat(fd, &st) || !S_ISREG(st.st_mode) || !(st.st_mode & S_ISVTX)) {
        errno = saved;
        return fd;
    }
    char proc[40], path[4097];
    snprintf(proc, sizeof(proc), "/proc/self/fd/%d", fd);
    ssize_t len = readlink(proc, path, sizeof(path) - 1);
    close(fd);
    int out = -1;
    if (len > 0 && len < (ssize_t)sizeof(path) - 1 && !memchr(path, '\n', (size_t)len)) {
        path[len++] = '\n';
        struct link *link = take_link();
        for (int i = 0; i < 2 && (out = ask(link, path, (size_t)len)) == -2; i++) drop_link(link);
        pthread_mutex_unlock(&link->lock);
    }
    // A file the other app replaced since the last sync would mix two versions of the game.
    if (out >= 0 && (fstat(out, &real) || real.st_size != st.st_size)) {
        close(out);
        out = -1;
    }
    if (out < 0) {
        fprintf(stderr, "sharedfiles: no real file for %.*s\n", (int)(len > 0 ? len - 1 : 0), path);
        errno = EIO;
        return -1;
    }
    errno = saved;
    return out;
}

static mode_t mode_of(int flags, va_list args) {
    return (flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE ? (mode_t)va_arg(args, int) : 0;
}

#define EXPORT __attribute__((visibility("default")))

EXPORT int openat(int dir, const char *path, int flags, ...) {
    va_list args;
    va_start(args, flags);
    mode_t mode = mode_of(flags, args);
    va_end(args);
    return resolve((int)syscall(SYS_openat, dir, path, flags, mode), flags);
}

EXPORT int open(const char *path, int flags, ...) {
    va_list args;
    va_start(args, flags);
    mode_t mode = mode_of(flags, args);
    va_end(args);
    return resolve((int)syscall(SYS_openat, AT_FDCWD, path, flags, mode), flags);
}

EXPORT int open64(const char *path, int flags, ...) __attribute__((alias("open")));
EXPORT int openat64(int dir, const char *path, int flags, ...) __attribute__((alias("openat")));
