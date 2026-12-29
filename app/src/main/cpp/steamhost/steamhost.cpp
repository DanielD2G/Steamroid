// Runs Valve's own Android Steam client in a process of its own and signs one account in, so that a
// Windows game started with Black finds a real, signed-in Steam next to it. No Linux and no window.
//
// SPDX-License-Identifier: GPL-3.0-or-later
// Based on bl-steam-host by The412Banner (Bannerlator), itself modelled on WinNative's
// wn-steam-bootstrap. See NOTICE.md.
//
//   libsteamhost.so <folder of libsteamclient.so> <home> <app id | later> [offline]
//   libsteamhost.so check <folder of libsteamclient.so>    ends with 0 if a game would find the account
//
// With "later" it signs in before there is a game, says "waiting" and learns which one it is from stdin.
//
// With "offline" it does not try to reach Steam. Without it, it only does without Steam when Steam
// cannot be reached. Either way the account must have signed in here before.
//
// stdin   account, SteamID64 and refresh token, one per line. The token is never in the arguments
//         nor in the environment. After them, "app <app id>" when it was not known. Closing stdin
//         signs out and ends the process.
// stdout  one JSON object per line: {"state": "signing_in" | "waiting" | "ready" | "offline" |
//         "online" | "failed" | "ended", ...}. "ready" says whether it is "online", and whether it relies on what
//         the client "kept" about the game, which it then asks for again.
// stderr  log. Never the token nor the account name.
//
// Valve publishes no header for the interfaces that sign in, so the numbers below belong to exactly
// one build of libsteamclient.so. The app only installs that build and Client::connect checks it.

#include <arpa/inet.h>
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#include <string>

namespace {

// Valve's build 1791918634, package bins_androidarm64_linuxarm64.
namespace build {
constexpr uintptr_t kEngineTable = 0x222dfd0, kUserTable = 0x221a880, kAppsTable = 0x221dbf0,
                    kUtilsTable = 0x221cfb0;
constexpr int kEngineGetUser = 8, kEngineGetUtils = 14, kEngineGetApps = 17;
constexpr int kUserLogOn = 1, kUserHasCachedCredentials = 49, kUserSetAccountForCachedLogin = 50,
              kUserSetLoginInformation = 54, kUserSetLoginToken = 56, kUserUpdateOwnershipTicket = 69,
              kUserCanLogOnOffline = 214, kUserLogOnOffline = 215;
constexpr int kUtilsSetOfflineMode = 16;
constexpr int kAppsRequestAppInfoUpdate = 7;
}  // namespace build

constexpr int kSignInMs = 45000, kCachedSignInMs = 4000, kAppInfoMs = 4000, kOfflineMs = 10000, kVisibleMs = 15000;
constexpr int kOk = 1;
constexpr int kMasterPort = 57343, kServicePort = 57344;

enum { kServersConnected = 101, kConnectFailure = 102, kServersDisconnected = 113, kAppInfoHere = 1020046 };

struct Callback {
    int32_t user, id;
    uint8_t* data;
    int32_t size;
};

volatile sig_atomic_t g_stop = 0;

int64_t now_ms() {
    timespec t{};
    clock_gettime(CLOCK_MONOTONIC, &t);
    return int64_t(t.tv_sec) * 1000 + t.tv_nsec / 1000000;
}

__attribute__((format(printf, 1, 2))) void note(const char* format, ...) {
    va_list args;
    va_start(args, format);
    fprintf(stderr, "steamhost %lld.%03lld: ", (long long)(now_ms() / 1000), (long long)(now_ms() % 1000));
    vfprintf(stderr, format, args);
    fputc('\n', stderr);
    va_end(args);
}

__attribute__((format(printf, 1, 2))) void say(const char* format, ...) {
    va_list args;
    va_start(args, format);
    vprintf(format, args);
    va_end(args);
    putchar('\n');
    fflush(stdout);
}

/** The client's threads outlive main, and its destructors crash under them. */
[[noreturn]] void leave(int code) {
    fflush(stdout);
    fflush(stderr);
    _exit(code);
}

[[noreturn]] void fail(const char* why, int result = 0) {
    note("failed: %s (%d)", why, result);
    say(R"({"state":"failed","why":"%s","result":%d})", why, result);
    leave(1);
}

std::string read_line() {
    std::string line;
    char c;
    while (read(STDIN_FILENO, &c, 1) == 1 && c != '\n') line.push_back(c);
    return line;
}

void wipe(std::string& s) {
    volatile char* p = s.data();
    for (size_t i = 0; i < s.size(); i++) p[i] = 0;
    s.clear();
}

/** What the app wrote after the account and nobody read yet. */
std::string g_heard;

/** The app keeps stdin open for as long as it wants the session. */
bool stopping() {
    pollfd in{STDIN_FILENO, POLLIN, 0};
    char part[64];
    if (poll(&in, 1, 0) > 0) {
        const ssize_t n = read(STDIN_FILENO, part, sizeof part);
        if (n <= 0) g_stop = 1;
        else if (g_heard.size() < 256) g_heard.append(part, size_t(n));
    }
    return g_stop;
}

/** The game that the app named, or 0 before it does. */
uint32_t named_app() {
    const size_t at = g_heard.find("app "), end = g_heard.find('\n', at == std::string::npos ? 0 : at);
    return at == std::string::npos || end == std::string::npos ? 0 : uint32_t(strtoul(g_heard.c_str() + at + 4, nullptr, 10));
}

bool port_free(int port) {
    int s = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0), yes = 1;
    if (s < 0) return true;
    setsockopt(s, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof yes);
    sockaddr_in a{};
    a.sin_family = AF_INET;
    a.sin_port = htons(uint16_t(port));
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    bool free = bind(s, reinterpret_cast<sockaddr*>(&a), sizeof a) == 0;
    close(s);
    return free;
}

/**
 * The client keeps what Steam says about a game, so a game that got it a few days ago finds it there and only the first
 * start waits for it. Steam renews the proof of ownership about every three weeks.
 */
constexpr time_t kKeptSeconds = 7 * 24 * 3600;

bool recent(const std::string& mark) {
    struct stat s{};
    if (stat(mark.c_str(), &s)) return false;
    const time_t age = time(nullptr) - s.st_mtime;
    return age >= 0 && age < kKeptSeconds;
}

void remember(const std::string& mark) {
    const int fd = open(mark.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (fd < 0) return;
    futimens(fd, nullptr);
    close(fd);
}

/** Android keeps one file for each authority; the client wants them in one. */
std::string certificates(const std::string& home) {
    const std::string bundle = home + "/cacerts.pem";
    FILE* out = fopen(bundle.c_str(), "we");
    if (!out) fail("home");
    for (const char* folder : {"/apex/com.android.conscrypt/cacerts", "/system/etc/security/cacerts"}) {
        DIR* dir = opendir(folder);
        if (!dir) continue;
        int copied = 0;
        while (dirent* entry = readdir(dir)) {
            FILE* in = fopen((std::string(folder) + "/" + entry->d_name).c_str(), "re");
            if (!in) continue;
            char block[8192];
            for (size_t n; (n = fread(block, 1, sizeof block, in)) > 0; copied++) fwrite(block, 1, n, out);
            fputc('\n', out);
            fclose(in);
        }
        closedir(dir);
        if (copied) break;
    }
    fclose(out);
    return bundle;
}

/** Everything here is read by the client while it loads. */
void prepare(const std::string& libs, const std::string& home, const char* app) {
    const std::string steam = home + "/Steam";
    for (const std::string& dir : {home, steam, steam + "/config", steam + "/logs", home + "/dumps"})
        if (mkdir(dir.c_str(), 0700) && errno != EEXIST) fail("home");
    // Without these two files the client gives up without a word.
    for (const char* name : {"/config/config.vdf", "/config/local.vdf"}) {
        int fd = open((steam + name).c_str(), O_WRONLY | O_CREAT | O_CLOEXEC, 0600);
        if (fd < 0) fail("home");
        close(fd);
    }
    const std::string master = "127.0.0.1:" + std::to_string(kMasterPort);
    const std::string service = "127.0.0.1:" + std::to_string(kServicePort);
    setenv("HOME", home.c_str(), 1);
    setenv("STEAM_BASE_FOLDER", steam.c_str(), 1);
    setenv("BREAKPAD_DUMP_LOCATION", (home + "/dumps").c_str(), 1);
    setenv("STEAM_SSL_CERT_FILE", certificates(home).c_str(), 1);
    setenv("LD_LIBRARY_PATH", libs.c_str(), 1);
    setenv("Steam3Master", master.c_str(), 1);
    setenv("SteamClientService", service.c_str(), 1);
    if (*app) {
        setenv("SteamAppId", app, 1);
        setenv("SteamGameId", app, 1);
    }
    setenv("_STEAM_SETENV_MANAGER", "1", 1);
    setenv("STEAMVIDEOTOKEN", "1", 1);
    setenv("SteamOS", "1", 1);
}

/** What a game does first: connect to the Steam that runs and ask for its account. */
int check(const std::string& libs) {
    void* lib = dlopen((libs + "/libsteamclient.so").c_str(), RTLD_NOW | RTLD_LOCAL);
    auto create = lib ? reinterpret_cast<void* (*)(const char*, int*)>(dlsym(lib, "CreateInterface")) : nullptr;
    void* client = create ? create("SteamClient023", nullptr) : nullptr;
    if (!client) return 2;
    void** slots = *static_cast<void***>(client);
    const int pipe = reinterpret_cast<int (*)(void*)>(slots[0])(client);
    return pipe && reinterpret_cast<int (*)(void*, int)>(slots[2])(client, pipe) ? 0 : 1;
}

class Client {
    int pipe_ = 0, user_ = 0;
    void *engine_ = nullptr, *account_ = nullptr, *utils_ = nullptr;
    uintptr_t base_ = 0;
    bool without_steam_ = false;
    void* (*create_)(const char*, int*) = nullptr;
    int (*create_user_)(int*) = nullptr;
    bool (*logged_on_)(int, int) = nullptr;
    bool (*next_)(int, Callback*) = nullptr;
    void (*free_)(int) = nullptr;
    void (*log_off_)(int, int) = nullptr;
    void (*release_user_)(int, int) = nullptr;
    bool (*release_pipe_)(int) = nullptr;

    template <typename... A, typename R = bool>
    R call(void* object, int slot, A... args) {
        return reinterpret_cast<R (*)(void*, A...)>((*static_cast<void***>(object))[slot])(object, args...);
    }

    /** For the methods that answer with one of Steam's results. */
    template <typename... A>
    int ask(void* object, int slot, A... args) {
        return reinterpret_cast<int (*)(void*, A...)>((*static_cast<void***>(object))[slot])(object, args...);
    }

    void* interface(int slot, const char* version) {
        using Get = void* (*)(void*, int, int, const char*);
        return reinterpret_cast<Get>((*static_cast<void***>(engine_))[slot])(engine_, user_, pipe_, version);
    }

    /** An object of another class would mean another build, where every slot could be something else. */
    void expect(void* object, uintptr_t table, const char* what) {
        if (!object || *static_cast<uintptr_t*>(object) != base_ + table) {
            note("%s is not the one of the known build", what);
            fail("build");
        }
    }

    template <typename F>
    void resolve(void* lib, F& f, const char* name) {
        f = reinterpret_cast<F>(dlsym(lib, name));
        if (!f) {
            note("%s: %s", name, dlerror());
            fail("build");
        }
    }

public:
    int last_result = 0;
    uint32_t app_wanted = 0;
    bool app_info = false;

    void load(const std::string& libs) {
        void* service = nullptr;
        for (const char* name : {"libtier0_s.so", "libvstdlib_s.so", "libsteamnetworkingsockets.so", "steamservice.so"})
            if (!(service = dlopen((libs + "/" + name).c_str(), RTLD_NOW | RTLD_GLOBAL))) {
                note("%s", dlerror());
                fail("library");
            }
        // The client looks the service up under this very name; with any other, whatever goes through it hangs.
        void* (*start)(const char*) = nullptr;
        resolve(service, start, "SteamService_StartThread");
        start(("SteamClientService_" + std::to_string(getpid())).c_str());

        void* lib = dlopen((libs + "/libsteamclient.so").c_str(), RTLD_NOW | RTLD_GLOBAL);
        if (!lib) {
            note("%s", dlerror());
            fail("library");
        }
        resolve(lib, create_, "CreateInterface");
        resolve(lib, create_user_, "Steam_CreateGlobalUser");
        resolve(lib, logged_on_, "Steam_BLoggedOn");
        resolve(lib, next_, "Steam_BGetCallback");
        resolve(lib, free_, "Steam_FreeLastCallback");
        resolve(lib, log_off_, "Steam_LogOff");
        resolve(lib, release_user_, "Steam_ReleaseUser");
        resolve(lib, release_pipe_, "Steam_BReleaseSteamPipe");
        Dl_info info{};
        if (!dladdr(reinterpret_cast<void*>(create_), &info)) fail("library");
        base_ = reinterpret_cast<uintptr_t>(info.dli_fbase);
    }

    void connect() {
        user_ = create_user_(&pipe_);
        if (!user_ || !pipe_) fail("client");
        engine_ = create_("CLIENTENGINE_INTERFACE_VERSION005", nullptr);
        expect(engine_, build::kEngineTable, "IClientEngine");
        account_ = interface(build::kEngineGetUser, "CLIENTUSER_INTERFACE_VERSION001");
        expect(account_, build::kUserTable, "IClientUser");
        using Get = void* (*)(void*, int, const char*);
        utils_ = reinterpret_cast<Get>((*static_cast<void***>(engine_))[build::kEngineGetUtils])(engine_, pipe_, "CLIENTUTILS_INTERFACE_VERSION001");
        expect(utils_, build::kUtilsTable, "IClientUtils");
    }

    bool online() { return logged_on_(pipe_, user_); }

    /** The client only advances while its callbacks are read. */
    void pump() {
        Callback c{};
        while (next_(pipe_, &c)) {
            int result = c.data && c.size >= 4 ? *reinterpret_cast<int32_t*>(c.data) : 0;
            if (c.id == kServersConnected) last_result = 0;
            if (c.id == kConnectFailure || c.id == kServersDisconnected) {
                last_result = result;
                note("%s, result %d", c.id == kConnectFailure ? "sign-in refused" : "disconnected", result);
            }
            // One for each app of the account, with its number, once what Steam says about it is here.
            if (c.id == kAppInfoHere && uint32_t(result) == app_wanted) app_info = true;
            free_(pipe_);
        }
    }

    template <typename Done>
    bool wait(int ms, Done done) {
        for (int64_t end = now_ms() + ms; now_ms() < end && !stopping(); usleep(50000)) {
            pump();
            if (done()) return true;
        }
        return false;
    }

    /** With what the client kept when the account last signed in here. */
    bool sign_in_offline(const std::string& name) {
        if (!call(account_, build::kUserHasCachedCredentials, name.c_str())) {
            note("this account never signed in here, so it cannot do without Steam");
            return false;
        }
        call(utils_, build::kUtilsSetOfflineMode, true);
        call(account_, build::kUserSetAccountForCachedLogin, name.c_str(), true);
        int result = 0;
        if (!wait(kOfflineMs, [&] { return (result = ask(account_, build::kUserCanLogOnOffline)) == kOk; })) {
            note("signing in without Steam is not possible, result %d", result);
            return false;
        }
        result = ask(account_, build::kUserLogOnOffline, false);
        note("signed in without Steam, result %d", result);
        return without_steam_ = result == kOk;
    }

    bool sign_in(const std::string& name, uint64_t id, const std::string& token) {
        call(utils_, build::kUtilsSetOfflineMode, false);
        // Once signed in here the client keeps, and renews, credentials of its own.
        if (call(account_, build::kUserHasCachedCredentials, name.c_str())) {
            call(account_, build::kUserSetAccountForCachedLogin, name.c_str(), true);
            call(account_, build::kUserLogOn, id);
            if (wait(kCachedSignInMs, [&] { return online(); })) return true;
            if (g_stop) return false;
            note("the credentials kept from last time did not work in time");
        }
        call(account_, build::kUserSetLoginInformation, name.c_str(), "", true);
        call(account_, build::kUserSetLoginToken, token.c_str(), name.c_str());
        call(account_, build::kUserLogOn, id);
        // The client tries other servers by itself, so one that did not answer means nothing yet.
        const int64_t patience = now_ms() + kOfflineMs;
        wait(kSignInMs, [&] { return online() || refused(last_result) || (unreachable(last_result) && now_ms() > patience); });
        return online();
    }

    /** Answers that waiting does not change. */
    static bool refused(int result) {
        switch (result) {
            case 5: case 15: case 17: case 18: case 37: case 50: case 63: case 65: case 84: case 85: return true;
            default: return false;
        }
    }

    /** NoConnection, ServiceUnavailable, TryAnotherCM and similar. */
    static bool unreachable(int result) { return result == 3 || result == 16 || result == 20 || result == 48; }

    /** Games ask for both while they start, and wait if they are not there. */
    bool prepare_app() {
        const uint32_t app = app_wanted;
        void* apps = interface(build::kEngineGetApps, "CLIENTAPPS_INTERFACE_VERSION001");
        expect(apps, build::kAppsTable, "IClientApps");
        call(apps, build::kAppsRequestAppInfoUpdate, static_cast<const uint32_t*>(&app), 1);
        if (!wait(kAppInfoMs, [&] { return app_info; })) note("no answer about app %u yet", app);
        bool ticket = false;
        wait(kAppInfoMs, [&] { return ticket = call(account_, build::kUserUpdateOwnershipTicket, app, false); });
        return ticket;
    }

    /**
     * The first time an account signs in here, other processes only see it some time after this one does. A game that
     * starts before that finds nobody and ends.
     */
    bool wait_until_visible(const std::string& libs) {
        const int64_t start = now_ms();
        const std::string self = "/proc/self/exe";
        const char* args[] = {self.c_str(), "check", libs.c_str(), nullptr};
        for (int tries = 1; now_ms() - start < kVisibleMs && !stopping(); tries++) {
            const pid_t child = fork();
            if (child < 0) return false;
            if (!child) {
                const int none = open("/dev/null", O_RDWR);
                dup2(none, STDIN_FILENO);
                dup2(none, STDOUT_FILENO);
                execv(args[0], const_cast<char**>(args));
                _exit(127);
            }
            int status = 0;
            const int64_t late = now_ms() + kAppInfoMs;
            while (waitpid(child, &status, WNOHANG) == 0) {
                pump();
                if (now_ms() > late || stopping()) kill(child, SIGKILL);
                usleep(10000);
            }
            if (WIFEXITED(status) && WEXITSTATUS(status) == 0) {
                note("visible to games after %lld ms, %d tries", (long long)(now_ms() - start), tries);
                return true;
            }
            for (int i = 0; i < 10; i++, usleep(20000)) pump();
        }
        note("not visible to games");
        return false;
    }

    /**
     * Only an account that is in may sign out. A sign-out while the client still connects makes Steam revoke the saved
     * login, and the player would have to sign in again; to Steam, a client that just goes away is a lost connection.
     */
    void end() {
        const bool in = online() || without_steam_;
        if (in) log_off_(pipe_, user_);
        for (int i = 0; i < 25; i++, usleep(20000)) pump();
        if (!in) return;
        release_user_(pipe_, user_);
        release_pipe_(pipe_);
    }
};

}  // namespace

int main(int argc, char** argv) {
    if (argc == 3 && !strcmp(argv[1], "check")) leave(check(argv[2]));
    const bool alone = argc == 5 && !strcmp(argv[4], "offline");
    if (argc != 4 && !alone) fail("arguments");
    // Another program of this app, the game included, cannot read this one's memory.
    prctl(PR_SET_DUMPABLE, 0);
    signal(SIGPIPE, SIG_IGN);
    struct sigaction stop{};
    stop.sa_handler = [](int) { g_stop = 1; };
    sigaction(SIGTERM, &stop, nullptr);
    sigaction(SIGINT, &stop, nullptr);

    std::string name = read_line(), id = read_line(), token = read_line();
    const uint64_t steam_id = strtoull(id.c_str(), nullptr, 10);
    if (name.empty() || token.empty() || !steam_id) fail("credentials");
    // The client of the Linux session, or a host that did not end, would answer the game instead of this one.
    if (!port_free(kMasterPort) || !port_free(kServicePort)) fail("busy");

    const int64_t start = now_ms();
    const std::string libs = argv[1];
    const bool later = !strcmp(argv[3], "later");
    prepare(libs, argv[2], later ? "" : argv[3]);
    say(R"({"state":"signing_in","pid":%d})", getpid());
    Client client;
    client.load(libs);
    client.connect();
    client.app_wanted = uint32_t(strtoul(argv[3], nullptr, 10));
    bool online = !alone && client.sign_in(name, steam_id, token);
    wipe(token);
    const int result = client.last_result;
    // Steam not answering in time is the same as not reaching it. A refusal is not.
    const bool in = online || (!stopping() && (alone || !result || Client::unreachable(result)) && client.sign_in_offline(name));
    if (!in) {
        // Without signing out: see Client::end.
        if (g_stop) {
            say(R"({"state":"ended"})");
            leave(0);
        }
        fail(result ? "sign_in" : "timeout", result);
    }
    note("signed in after %lld ms", (long long)(now_ms() - start));
    // Tells the app when the account loses Steam and when it is back.
    const auto watch = [&] {
        client.pump();
        if (client.online() == online) return;
        online = !online;
        note("%s", online ? "online" : "offline");
        say(R"({"state":"%s","result":%d})", online ? "online" : "offline", client.last_result);
    };
    if (later) {
        client.wait_until_visible(libs);
        say(R"({"state":"waiting","online":%s,"ms":%lld})", online ? "true" : "false", (long long)(now_ms() - start));
        for (; !stopping() && !(client.app_wanted = named_app()); usleep(10000)) watch();
    }
    const int64_t asked = later ? now_ms() : start;
    const std::string known = std::string(argv[2]) + "/known-" + std::to_string(client.app_wanted);
    const bool kept = online && recent(known);
    bool ticket = online && !kept && !g_stop && client.prepare_app();
    if (!later) client.wait_until_visible(libs);
    if (!g_stop) say(R"({"state":"ready","online":%s,"ticket":%s,"kept":%s,"ms":%lld})", online ? "true" : "false",
        ticket ? "true" : "false", kept ? "true" : "false", (long long)(now_ms() - asked));
    if (kept) {
        ticket = client.prepare_app();
        note("what Steam says about the game %s after %lld ms", ticket ? "came" : "did not come", (long long)(now_ms() - start));
    }
    if (ticket) remember(known);

    for (; !stopping(); usleep(20000)) watch();
    client.end();
    say(R"({"state":"ended"})");
    leave(0);
}
