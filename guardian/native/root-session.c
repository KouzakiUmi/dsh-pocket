/* root-session.c — minimal single-device foreground root session guard.
 *
 * Scope: one explicitly launched foreground session; no boot service, daemon protocol,
 * receipts, general rootd or auto-restart. KernelSU authorization is re-queried every second;
 * a cached "allowed" is never reused. The plan runs as the App UID and the root parent only
 * lstats it, never reading or executing its contents. Cleanup covers this session's own
 * process group only: descendants that call setsid() or detach are not tracked, and this
 * program does not claim to clean them.
 *
 * CLI: root-session <app-uid> <plan-script> <lock-file> [--app-pipe [<active-marker-abs>]].
 * Exits: 0 stopped, 64 usage, 69 stopIncomplete or marker retirement failed, 70 setup/child
 * failure, 74 refused, 77 not root. Logs are fixed JSON lines (event/pid/reason) and never
 * include plan path/content, plan output, token or environment.
 *
 * --app-pipe is the App ProcessBuilder -> su -> root-session private-stdio mode. It is validated
 * before anything else can be written: fds 0/1/2 must each be a FIFO or socket; regular files and
 * terminals are refused with exit 74 and no output, because no verified destination exists yet.
 * The parent then polls fd 0 non-blocking on every loop slice and accepts exactly one "stop\n"
 * frame; stdin EOF, any other byte or a pipe error also stops the session. Input is never a shell
 * command, path or operation. The child always gets stdin=/dev/null and, in this mode, keeps
 * stdout/stderr on the verified private pipes; without the flag all three stay /dev/null. The
 * parent ignores SIGPIPE so a dead App cannot turn a log write into a fatal signal that leaves the
 * workload running; the child restores SIGPIPE to default before exec. App status writes are
 * single-attempt/best-effort: FIFO output uses an independent nonblocking proc-fd open; sockets use
 * MSG_DONTWAIT. A stalled reader cannot block cleanup, and the engine's stdout flags are untouched.
 * Dropped status lines are not acknowledgements: exit code and marker retirement decide cleanup.
 * The plan child also sets
 * PR_SET_PDEATHSIG=SIGKILL against the supervisor PID snapshotted before fork (a reparented child
 * exits 126), so a force-killed supervisor cannot leave the root engine running alone; this binds
 * only the plan child, is not a detached-descendant cleanup and the marker helper does not use it.
 * Root still never reads the plan in either mode. Fixed app-mode stop reasons: appStopCommand
 * (exact frame), appControlEof, appControlInvalid, appControlError; stdio refusals use
 * appStdioNotPrivatePipe/appStdioStatFailed and appStdioSetupFailed for the non-blocking setup.
 *
 * The optional active-marker path is the App-owned 0600 end marker. Root only lstats it (regular,
 * not a symlink, owner == app-uid, mode 0600, one link) and records dev/ino; root never opens,
 * reads, writes or unlinks the App file. After the flock is held, a fixed C helper is forked only
 * when the session ends with confirmed group cleanup (exit 0 or 70) or when it refuses before
 * forking the plan child (the first authorization snapshot is not allowed). The helper clears
 * supplementary groups, setgid/setuid to the app-uid, clears caps, sets no_new_privs, closes
 * inherited FDs and points stdio at /dev/null, then re-checks dev/ino/owner/regular and unlinks the
 * marker. The parent keeps the flock until that helper is confirmed, bounded at 2 s and never
 * blocking past it (a signal-triggered stop therefore stays well inside the 30 s rollback target).
 * Unknown authorization, stopIncomplete, an unacquired lock or an unconfirmed process group leave
 * the marker in place. Marker retirement failure keeps a nonzero exit (69) and logs reason
 * sessionNeedsReview; marker metadata refusal exits 74 and deletes nothing. No plan content is
 * executed, no arbitrary filesystem interface is exposed and no daemon is added. Fixed marker
 * reasons: markerStatFailed/markerSymlink/markerNotRegular/markerOwnerMismatch/markerModeMismatch/
 * markerLinkCount (refusals); markerRetired/cleanupConfirmed (success) and
 * markerRetireFailed/sessionNeedsReview (retirement failure).
 */
#define _GNU_SOURCE

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <ftw.h>
#include <grp.h>
#include <limits.h>
#include <poll.h>
#include <sched.h>
#include <signal.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/file.h>
#include <sys/ioctl.h>
#include <sys/mount.h>
#include <sys/prctl.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <sys/xattr.h>
#include <time.h>
#include <unistd.h>

#include "ksu-readonly-uapi.h"
#include "credential-lock.h"

#define PLAN_MAX_BYTES (128u * 1024u)
#define QUERY_INTERVAL_MS 1000u
#define UNKNOWN_LIMIT_MS 10000u
#define TERM_GRACE_MS 3000u
#define KILL_GRACE_MS 2000u
#define MARKER_GRACE_MS 2000u
#define SLICE_MS 50u
/* The end-of-session label sweep is bounded so it cannot delay marker retirement or exit. */
#define LABEL_SWEEP_BUDGET_MS 8000u
#define XATTR_SELINUX "security.selinux"
#define CHILD_SETUP_FAILED 126
/* App mode accepts exactly this one frame; anything else stops the session. */
#define CONTROL_FRAME "stop\n"
#define CONTROL_FRAME_LEN (sizeof(CONTROL_FRAME) - 1u)

enum {
    EXIT_OK = 0,
    EXIT_USAGE = 64,
    EXIT_STOP_INCOMPLETE = 69,
    EXIT_SETUP = 70,
    EXIT_REFUSED = 74,
    EXIT_NOT_ROOT = 77,
};

struct cap_header { uint32_t version; int32_t pid; };
struct cap_data { uint32_t effective, permitted, inheritable; };
#define CAP_VERSION_3 0x20080522u

enum ksu_state { KSU_UNKNOWN = 0, KSU_DENIED = 1, KSU_ALLOWED = 2 };

static volatile sig_atomic_t g_stop = 0;

static void on_signal(int sig) {
    (void)sig; /* SIGTERM/SIGINT use the same bounded stop path. */
    g_stop = 1;
}

enum status_kind { STATUS_UNSET, STATUS_DROP, STATUS_WRITE, STATUS_SOCKET };
static struct {
    enum status_kind kind;
    int fd;
    bool owned;
} status_output = {STATUS_UNSET, -1, false};

static void close_status_output(void) {
    if (status_output.owned) (void)close(status_output.fd);
    status_output.kind = STATUS_UNSET;
    status_output.fd = -1;
    status_output.owned = false;
}

/* Never change flags on the open-file description shared with the engine. A FIFO/terminal is
 * reopened through our own proc fd with independent O_NONBLOCK; sockets use per-call DONTWAIT.
 * If that safe output cannot be obtained, status is dropped, not retried on blocking stdout.
 * A caller's regular-file redirect remains foreground CLI I/O (App mode refuses it up front);
 * it has no consumer backpressure, but filesystem stalls are not given a hard deadline here. */
static void prepare_status_output(void) {
    struct stat original, copy;
    status_output.kind = STATUS_DROP;
    if (fstat(STDOUT_FILENO, &original) < 0) return;
    if (S_ISSOCK(original.st_mode)) {
        status_output.fd = STDOUT_FILENO;
        status_output.kind = STATUS_SOCKET;
        return;
    }
    if (S_ISREG(original.st_mode)) {
        status_output.fd = STDOUT_FILENO;
        status_output.kind = STATUS_WRITE;
        return;
    }
    if (!S_ISFIFO(original.st_mode) && !isatty(STDOUT_FILENO)) return;
    int fd = open("/proc/self/fd/1", O_WRONLY | O_NONBLOCK | O_CLOEXEC | O_NOCTTY);
    if (fd < 0) return;
    if (fstat(fd, &copy) < 0 || copy.st_dev != original.st_dev || copy.st_ino != original.st_ino ||
        (copy.st_mode & S_IFMT) != (original.st_mode & S_IFMT)) {
        close(fd);
        return;
    }
    status_output.fd = fd;
    status_output.kind = STATUS_WRITE;
    status_output.owned = true;
}

static void log_event(const char *event, pid_t pid, const char *reason) {
    if (status_output.kind == STATUS_UNSET) prepare_status_output();
    if (status_output.kind == STATUS_DROP) return;
    char line[256];
    int length = snprintf(line, sizeof(line), "{\"event\":\"%s\",\"pid\":%ld,\"reason\":\"%s\"}\n",
                          event, (long)pid, reason);
    if (length <= 0 || (size_t)length >= sizeof(line)) return;
    /* One attempt. Full/closed streams, EINTR and short writes may lose a status line; App
     * stream output never makes authorization/cleanup/marker retirement wait for a consumer. */
    if (status_output.kind == STATUS_SOCKET) {
        (void)send(status_output.fd, line, (size_t)length, MSG_DONTWAIT | MSG_NOSIGNAL);
    } else {
        (void)write(status_output.fd, line, (size_t)length);
    }
}

static void usage(void) {
    fputs("usage: root-session <app-uid>=10000 <plan-script-abs> <lock-file-abs> "
          "[--app-pipe <active-marker-abs> [<app-data-root-abs>]] "
          "[--chroot <rootfs-abs> [--storage]]\n"
          "       root-session --recover-credential-lock <app-uid>\n", stderr);
}

static bool parse_uid(const char *text, uint32_t *out) {
    unsigned long long value = 0;
    if (!text || !*text) return false;
    for (const char *p = text; *p; p++) {
        if (*p < '0' || *p > '9') return false;
        value = value * 10u + (unsigned)(*p - '0');
        if (value > 0x7fffffffull) return false;
    }
    if (value < 10000ull) return false;
    *out = (uint32_t)value;
    return true;
}

static bool path_arg(const char *path) {
    size_t n = path ? strlen(path) : 0;
    return path && path[0] == '/' && path[1] != '\0' && n < (size_t)PATH_MAX;
}

struct chroot_option {
    const char *root;
    bool storage;
};

/* Optional trailing launch flags stay outside the historical argv layout. The storage grant is
 * explicit: entering a chroot must never widen this launch's filesystem boundary by default. */
static bool chroot_options(int argc, char **argv, int *base_argc, struct chroot_option *out) {
    int base = argc;
    const char *root = NULL;
    bool storage = false;
    if (base >= 2 && strcmp(argv[base - 1], "--storage") == 0) {
        storage = true;
        base--;
    }
    if (base >= 3 && strcmp(argv[base - 2], "--chroot") == 0) {
        root = argv[base - 1];
        base -= 2;
    }
    if ((root && !path_arg(root)) || (storage && !root)) return false;
    out->root = root;
    out->storage = storage;
    *base_argc = base;
    return true;
}

/* One inherited stdio descriptor must be a pipe or socket. fstat proves the type only: it cannot
 * prove the peer is the App, which is why the App side owns the ProcessBuilder wiring. Regular
 * files and character devices (including terminals) are refused. */
static const char *check_private_fd(int fd) {
    struct stat st;
    if (fstat(fd, &st) < 0) return "appStdioStatFailed";
    if (S_ISFIFO(st.st_mode) || S_ISSOCK(st.st_mode)) return NULL;
    return "appStdioNotPrivatePipe";
}

static const char *check_private_stdio(void) {
    for (int fd = 0; fd < 3; fd++) {
        const char *reason = check_private_fd(fd);
        if (reason) return reason;
    }
    return NULL;
}

static uint64_t boot_ms(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_BOOTTIME, &ts) < 0) return 0;
    return (uint64_t)ts.tv_sec * 1000u + (uint64_t)ts.tv_nsec / 1000000u;
}

/* Short slices keep signal/child-exit reaction prompt; EINTR returns immediately. */
static void sleep_ms(unsigned ms) {
    struct timespec req = {(time_t)(ms / 1000u), (long)(ms % 1000u) * 1000000L};
    if (nanosleep(&req, &req) < 0 && errno == EINTR) return;
}

/* Parent directory of an absolute file path, without modifying the caller's string. */
static bool parent_dir(const char *path, char *out, size_t cap) {
    size_t n = strlen(path);
    if (n == 0 || n >= cap) return false;
    memcpy(out, path, n + 1);
    if (out[n - 1] == '/') return false; /* not a file path */
    char *slash = strrchr(out, '/');
    if (!slash) return false;
    if (slash == out) {
        out[1] = '\0'; /* "/name" -> "/" */
        return true;
    }
    *slash = '\0';
    return true;
}

/* Absolute, non-symlink regular file owned by the App UID, <=128 KiB, not group/other
 * writable. Contents are never opened by root here. */
static const char *check_plan(const char *path, uint32_t uid) {
    struct stat st;
    if (lstat(path, &st) < 0) return "planStatFailed";
    if (!S_ISREG(st.st_mode)) return S_ISLNK(st.st_mode) ? "planSymlink" : "planNotRegular";
    if (st.st_uid != (uid_t)uid) return "planOwnerMismatch";
    if (st.st_size < 0 || (uint64_t)st.st_size > (uint64_t)PLAN_MAX_BYTES) return "planTooLarge";
    if ((st.st_mode & (S_IWGRP | S_IWOTH)) != 0) return "planGroupOrOtherWritable";
    return NULL;
}

/* Absolute path in a root-owned, non-group/other-writable directory. O_NOFOLLOW and
 * non-blocking flock mean an existing session's lock cannot be stolen: the lock file is
 * never unlinked or replaced. */
static const char *acquire_lock(const char *path, int *fd_out) {
    char dir[PATH_MAX];
    struct stat dst, st;
    if (!parent_dir(path, dir, sizeof(dir))) return "lockPathInvalid";
    if (lstat(dir, &dst) < 0) return "lockParentStatFailed";
    if (!S_ISDIR(dst.st_mode)) return "lockParentNotDirectory";
    if (dst.st_uid != 0) return "lockParentNotRoot";
    if ((dst.st_mode & (S_IWGRP | S_IWOTH)) != 0) return "lockParentGroupOrOtherWritable";

    mode_t old_mask = umask(077); /* constrains only this creation; restored immediately */
    int fd = open(path, O_RDWR | O_CREAT | O_NOFOLLOW | O_CLOEXEC, 0600);
    int open_errno = errno;
    umask(old_mask);
    if (fd < 0) return open_errno == ELOOP ? "lockSymlink" : "lockOpenFailed";

    if (fstat(fd, &st) < 0) { close(fd); return "lockStatFailed"; }
    if (!S_ISREG(st.st_mode)) { close(fd); return "lockNotRegular"; }
    if (st.st_uid != 0) { close(fd); return "lockOwnerMismatch"; }
    if ((st.st_mode & (mode_t)07777) != (mode_t)0600) { close(fd); return "lockModeMismatch"; }
    if (flock(fd, LOCK_EX | LOCK_NB) < 0) {
        int lock_errno = errno;
        close(fd);
        return lock_errno == EWOULDBLOCK ? "lockHeld" : "lockFailed";
    }
    *fd_out = fd;
    return NULL;
}

/* KernelSU read-only queries use the inherited driver FD or the official
 * magic FD-install handshake. The parent holds it CLOEXEC; the child closes fds >= 3. */
static int ksu_driver_fd(void) {
    char path[64], target[128];
    int result = -1;
    DIR *dir = opendir("/proc/self/fd");
    if (dir) {
        struct dirent *entry;
        while ((entry = readdir(dir))) {
            char *end;
            errno = 0;
            long candidate = strtol(entry->d_name, &end, 10);
            if (errno || !entry->d_name[0] || *end || candidate < 1 || candidate > INT_MAX) {
                continue;
            }
            snprintf(path, sizeof(path), "/proc/self/fd/%ld", candidate);
            ssize_t n = readlink(path, target, sizeof(target) - 1);
            if (n < 0 || (size_t)n >= sizeof(target) - 1) continue;
            target[n] = '\0';
            if (strcmp(target, "anon_inode:[ksu_driver]") &&
                strcmp(target, "anon_inode:[ksu_driver_su]")) {
                continue;
            }
            result = fcntl((int)candidate, F_DUPFD_CLOEXEC, 3);
            break;
        }
        closedir(dir);
    }
    if (result >= 0) return result;

    int installed = -1;
    (void)syscall(SYS_reboot, PROBE_INSTALL_MAGIC1, PROBE_INSTALL_MAGIC2, 0, &installed);
    if (installed < 0) return -1;
    if (fcntl(installed, F_SETFD, FD_CLOEXEC) < 0) { close(installed); return -1; }
    return installed;
}

static enum ksu_state ksu_snapshot(int fd, uint32_t uid, const char **reason) {
    struct probe_ksu_info info = {0};
    struct probe_ksu_uid grant = {.uid = uid, .granted = 0};
    struct probe_ksu_feature feature = {.feature_id = PROBE_SU_COMPAT};
    struct probe_ksu_safe safe = {0};

    if (fd < 0 || ioctl(fd, PROBE_GET_INFO, &info) < 0) {
        *reason = "driverUnavailable";
        return KSU_UNKNOWN;
    }
    if (!probe_ksu_compatible(&info)) {
        *reason = "versionMismatch";
        return KSU_UNKNOWN;
    }
    if (ioctl(fd, PROBE_UID_GRANTED, &grant) < 0) {
        *reason = "queryFailed";
        return KSU_UNKNOWN;
    }
    if (grant.granted > 1) { *reason = "unsupportedState"; return KSU_UNKNOWN; }
    /* A valid, explicit denial is final: later query failures must not turn it into
     * UNKNOWN and grant the workload another ten seconds. Likewise a disabled su feature. */
    if (!grant.granted) { *reason = "uidDenied"; return KSU_DENIED; }
    if (ioctl(fd, PROBE_GET_FEATURE, &feature) < 0) {
        *reason = "queryFailed";
        return KSU_UNKNOWN;
    }
    if (!(feature.supported & PROBE_FEATURE_SUPPORTED)) {
        *reason = "unsupportedState";
        return KSU_UNKNOWN;
    }
    if (feature.value == 0) { *reason = "suDisabled"; return KSU_DENIED; }
    if (ioctl(fd, PROBE_SAFE_MODE, &safe) < 0) {
        *reason = "queryFailed";
        return KSU_UNKNOWN;
    }
    if (safe.in_safe_mode > 1) { *reason = "unsupportedState"; return KSU_UNKNOWN; }
    if (safe.in_safe_mode) { *reason = "safeMode"; return KSU_DENIED; }
    *reason = "uidAllowed";
    return KSU_ALLOWED;
}

/* Prove no effective/permitted/inheritable capability remains after setuid(). Lowering is
 * always permitted; if capset() is refused, capget() must show an already-empty set. */
static int drop_all_caps(void) {
    struct cap_header header = {CAP_VERSION_3, 0};
    struct cap_data data[2] = {{0, 0, 0}, {0, 0, 0}};
    if (syscall(SYS_capset, &header, data) == 0) return 0;

    struct cap_header query_header = {CAP_VERSION_3, 0};
    struct cap_data query[2] = {{0, 0, 0}, {0, 0, 0}};
    if (syscall(SYS_capget, &query_header, query) < 0) return -1;
    return (query[0].effective | query[0].permitted | query[0].inheritable |
            query[1].effective | query[1].permitted | query[1].inheritable) ? -1 : 0;
}

static void close_inherited_fds(void) {
#ifdef SYS_close_range
    if (syscall(SYS_close_range, 3u, ~0u, 0u) == 0) return;
#endif
    struct rlimit limit;
    rlim_t max_fd = 65536;
    if (getrlimit(RLIMIT_NOFILE, &limit) == 0 && limit.rlim_cur != RLIM_INFINITY) {
        max_fd = limit.rlim_cur;
    }
    if (max_fd > 1048576ull) max_fd = 1048576ull;
    for (rlim_t fd = 3; fd < max_fd; fd++) close((int)fd);
}

/* Parent-side control frame: at most "stop\n", possibly delivered in several reads. The fixed
 * frame is the whole protocol; input is never parsed as a shell command or path. */
struct control_frame {
    char bytes[CONTROL_FRAME_LEN];
    size_t len;
};

/* One non-blocking control step. Returns NULL while the session may continue, otherwise a fixed
 * stop reason. poll(0) plus a single bounded read never waits for the App. A frame split across
 * reads continues on the next call; EOF, a mismatched byte or an I/O error stops the session. */
static const char *app_control_poll(int fd, struct control_frame *frame) {
    struct pollfd pfd = {.fd = fd, .events = POLLIN, .revents = 0};
    int ready;
    do {
        ready = poll(&pfd, 1, 0);
    } while (ready < 0 && errno == EINTR);
    if (ready < 0) return "appControlError";
    if (ready == 0) return NULL;
    if (pfd.revents & (POLLERR | POLLNVAL)) return "appControlError";

    char chunk[CONTROL_FRAME_LEN];
    size_t room = CONTROL_FRAME_LEN - frame->len;
    ssize_t n;
    do {
        n = read(fd, chunk, room);
    } while (n < 0 && errno == EINTR);
    if (n < 0) return (errno == EAGAIN || errno == EWOULDBLOCK) ? NULL : "appControlError";
    if (n == 0) return "appControlEof";
    for (ssize_t i = 0; i < n; i++) {
        if (chunk[i] != CONTROL_FRAME[frame->len]) return "appControlInvalid";
        frame->len++;
    }
    return frame->len == CONTROL_FRAME_LEN ? "appStopCommand" : NULL;
}

/* Bind this dropped plan child to the supervisor's lifetime. The expected PID is snapshotted
 * before fork; a child reparented after the supervisor died refuses to continue. This binds only
 * the plan child (the marker helper stays independent) and is not a detached-descendant cleanup. */
static void bind_parent_lifetime(pid_t expected_parent) {
    if (prctl(PR_SET_PDEATHSIG, SIGKILL, 0, 0, 0) < 0) _exit(CHILD_SETUP_FAILED);
    if (getppid() != expected_parent) _exit(CHILD_SETUP_FAILED); /* parent died before the prctl */
}

static bool check_sweep_root(const char *root, uint32_t uid);

/* Resolve a mountpoint without following an App-supplied symlink outside the selected rootfs.
 * The App prepares these directories before launch; root only validates and mounts fixed sources. */
static bool chroot_target(const char *root, const char *relative, char *out, size_t cap) {
    int n = snprintf(out, cap, "%s/%s", root, relative);
    if (n <= 0 || (size_t)n >= cap) return false;
    char resolved[PATH_MAX];
    if (!realpath(out, resolved) || strcmp(out, resolved) != 0) return false;
    size_t root_len = strlen(root);
    if (strncmp(resolved, root, root_len) != 0 ||
        (resolved[root_len] != '\0' && resolved[root_len] != '/')) return false;
    struct stat st;
    return lstat(out, &st) == 0 && S_ISDIR(st.st_mode);
}

static bool bind_directory(const char *root, const char *relative, const char *source, bool recursive) {
    char target[PATH_MAX];
    if (!chroot_target(root, relative, target, sizeof(target))) return false;
    return mount(source, target, NULL, MS_BIND | (recursive ? MS_REC : 0), NULL) == 0;
}

static bool bind_device_node(const char *root, const char *source, const char *name) {
    char target[PATH_MAX];
    int n = snprintf(target, sizeof(target), "%s/dev/%s", root, name);
    if (n <= 0 || (size_t)n >= sizeof(target)) return false;
    int fd = open(target, O_RDWR | O_CREAT | O_NOFOLLOW | O_CLOEXEC, 0600);
    if (fd < 0) return false;
    close(fd);
    return mount(source, target, NULL, MS_BIND, NULL) == 0;
}

/* GPU/DRM nodes every Android app already has in its own /dev. The chroot's private tmpfs would
 * otherwise hide them and Vulkan/OpenCL report "no valid GPU" while sysfs and the kernel driver
 * are fine. Only character devices are bound; a source missing on this device (no such GPU, a
 * different vendor) is skipped and must not fail the session. */
static void bind_optional_device(const char *root, const char *source, const char *name) {
    struct stat st;
    if (lstat(source, &st) != 0 || !S_ISCHR(st.st_mode)) return;
    char target[PATH_MAX];
    int n = snprintf(target, sizeof(target), "%s/dev/%s", root, name);
    if (n <= 0 || (size_t)n >= sizeof(target)) return;
    int fd = open(target, O_RDWR | O_CREAT | O_NOFOLLOW | O_CLOEXEC, 0600);
    if (fd < 0) return;
    close(fd);
    (void)mount(source, target, NULL, MS_BIND, NULL);
}

/* A private /dev avoids modifying the host /dev just to create an shm mountpoint. Device nodes
 * are individual fixed binds; /dev/shm is a private tmpfs directory, not the host's /dev/shm.
 * /dev/pts is a private devpts instance served through a /dev/ptmx -> pts/ptmx symlink: the host's
 * legacy /dev/ptmx node cannot be opened in this mount namespace, so a PTY could not be allocated
 * (see below). GPU/DRM nodes are bound when this device has them, because the App UID engine has
 * no CAP_MKNOD to create them. */
static bool prepare_chroot_dev(const char *root) {
    char dev[PATH_MAX];
    if (!chroot_target(root, "dev", dev, sizeof(dev))) return false;
    if (mount("tmpfs", dev, "tmpfs", MS_NOSUID, "mode=0755") < 0) return false;
    char path[PATH_MAX];
    for (const char **name = (const char *[]){"pts", "shm", "dri", "dma_heap", NULL}; *name; name++) {
        if (snprintf(path, sizeof(path), "%s/%s", dev, *name) >= (int)sizeof(path)) return false;
        if (mkdir(path, 0755) < 0 && errno != EEXIST) return false;
    }
    if (snprintf(path, sizeof(path), "%s/shm", dev) >= (int)sizeof(path) || chmod(path, 01777) < 0) return false;
    if (snprintf(path, sizeof(path), "%s/fd", dev) >= (int)sizeof(path) ||
        symlink("/proc/self/fd", path) < 0) return false;
    for (int fd = 0; fd < 3; fd++) {
        const char *name = fd == 0 ? "stdin" : fd == 1 ? "stdout" : "stderr";
        char source[32];
        if (snprintf(path, sizeof(path), "%s/%s", dev, name) >= (int)sizeof(path) ||
            snprintf(source, sizeof(source), "/proc/self/fd/%d", fd) >= (int)sizeof(source) ||
            symlink(source, path) < 0) return false;
    }
    if (!bind_device_node(root, "/dev/null", "null") ||
        !bind_device_node(root, "/dev/zero", "zero") ||
        !bind_device_node(root, "/dev/full", "full") ||
        !bind_device_node(root, "/dev/urandom", "random") ||
        !bind_device_node(root, "/dev/urandom", "urandom")) return false;
    bind_optional_device(root, "/dev/kgsl-3d0", "kgsl-3d0");
    bind_optional_device(root, "/dev/mali0", "mali0");
    bind_optional_device(root, "/dev/dri/card0", "dri/card0");
    bind_optional_device(root, "/dev/dri/renderD128", "dri/renderD128");
    bind_optional_device(root, "/dev/dma_heap/system", "dma_heap/system");
    char pts[PATH_MAX];
    if (snprintf(pts, sizeof(pts), "%s/pts", dev) >= (int)sizeof(pts)) return false;
    /* A fresh devpts instance, not a bind of the host one. In this private mount namespace the
     * host's legacy /dev/ptmx node is unusable (open() fails with ENOENT even though the character
     * device is visible), which made forkpty() fail and left the terminal without a PTY. The
     * instance's own ptmx node takes its place through the usual /dev/ptmx symlink;
     * ptmxmode=0666 lets the downgraded app uid open it and mode=0620 makes each pts node
     * writable by the uid that created it. */
    if (mount("devpts", pts, "devpts", MS_NOSUID | MS_NOEXEC,
              "newinstance,ptmxmode=0666,mode=0620") < 0) return false;
    if (snprintf(path, sizeof(path), "%s/ptmx", dev) >= (int)sizeof(path) ||
        symlink("pts/ptmx", path) < 0) return false;
    return true;
}

/* Fixed privileged setup only. Nothing here executes or reads the App's rootfs files. The new
 * mount namespace is destroyed with its last process; a setup failure never falls back to PRoot. */
#include "tool-budget.h"

static const char *enter_chroot(const char *root, uint32_t uid, bool storage, struct job_budget *budget) {
    if (!check_sweep_root(root, uid)) return "chrootRootRefused";
    /* A plain setns(fd, CLONE_NEWNS) on Android may join the same namespace instead of
     * creating a private one. unshare() first, then prove / propagation is private before
     * mounting anything: otherwise these mounts leak into the host namespace. */
    if (unshare(CLONE_NEWNS) < 0) return "chrootUnshareFailed";
    if (mount(NULL, "/", NULL, MS_REC | MS_PRIVATE, NULL) < 0) return "chrootPropagationFailed";
    if (budget && budget->ready && !budget_local_sources(budget)) {
        budget->ready = false;
        log_event("toolBudget",0,"namespaceSourceUnavailable");
    }
    if (!prepare_chroot_dev(root)) return "chrootDevFailed";
    if (!bind_directory(root, "proc", "/proc", true)) return "chrootProcFailed";
    if (!bind_directory(root, "sys", "/sys", true)) return "chrootSysFailed";
    char selinux[PATH_MAX], empty[PATH_MAX];
    if (chroot_target(root, "sys/fs/selinux", selinux, sizeof(selinux)) &&
        chroot_target(root, "var/lib/dsh-app/empty", empty, sizeof(empty)) &&
        mount(empty, selinux, NULL, MS_BIND, NULL) < 0) return "chrootSelinuxMaskFailed";
    if (!bind_directory(root, "system", "/system", true) ||
        !bind_directory(root, "apex", "/apex", true)) return "chrootAndroidFailed";
    if (storage && (!bind_directory(root, "sdcard", "/storage/emulated/0", true) ||
                    !bind_directory(root, "storage", "/storage", true))) return "chrootStorageFailed";
    /* The direct Plan retains physical rootfs paths. A same-spelling recursive alias makes those
     * names valid inside the chroot too, including the mounts prepared above. */
    char alias[PATH_MAX], relative[PATH_MAX];
    if (snprintf(relative, sizeof(relative), "%s", root + 1) >= (int)sizeof(relative) ||
        !chroot_target(root, relative, alias, sizeof(alias))) return "chrootAliasUnavailable";
    if (mount(root, alias, NULL, MS_BIND | MS_REC, NULL) < 0) return "chrootAliasFailed";
    if (chroot(root) < 0) return "chrootEnterFailed";
    if (chdir("/") < 0) return "chrootCwdFailed";
    return NULL;
}

static bool valid_plan_fd(int fd, uint32_t uid) {
    struct stat st;
    return fstat(fd, &st) == 0 && S_ISREG(st.st_mode) && st.st_uid == (uid_t)uid &&
        st.st_size >= 0 && (uint64_t)st.st_size <= (uint64_t)PLAN_MAX_BYTES &&
        (st.st_mode & (S_IWGRP | S_IWOTH)) == 0;
}

/* The cleanup helper stays in the original Android namespace, opens the child's mountinfo,
 * and drops to the App UID before inspecting or signalling anything. The private /dev tmpfs
 * in that mountinfo is a stable session identity even after the leader has exited. */
static int open_session_namespace(pid_t child, const struct chroot_option *chroot) {
    if (!chroot || !chroot->root) return -1;
    char path[64];
    if (snprintf(path, sizeof(path), "/proc/%ld/mountinfo", (long)child) >= (int)sizeof(path)) return -1;
    return open(path, O_RDONLY | O_CLOEXEC);
}

/* Compare the private /dev tmpfs device id in mountinfo, not the namespace's proc inode: after
 * the last visible child exits the latter can be recycled and no longer identifies this session. */
static bool same_session_mountinfo(int expected_fd, pid_t pid) {
    char path[64];
    if (snprintf(path, sizeof(path), "/proc/%ld/mountinfo", (long)pid) >= (int)sizeof(path)) return false;
    if (lseek(expected_fd, 0, SEEK_SET) < 0) return false;
    FILE *expected = fdopen(dup(expected_fd), "r");
    FILE *actual = fopen(path, "r");
    if (!expected || !actual) {
        if (expected) fclose(expected);
        if (actual) fclose(actual);
        return false;
    }
    char a[PATH_MAX + 256], b[PATH_MAX + 256];
    bool match = false;
    while (fgets(a, sizeof(a), expected) && fgets(b, sizeof(b), actual)) {
        unsigned a_major, a_minor, b_major, b_minor;
        if (sscanf(a, "%*u %*u %u:%u", &a_major, &a_minor) == 2 &&
            sscanf(b, "%*u %*u %u:%u", &b_major, &b_minor) == 2 &&
            a_major == b_major && a_minor == b_minor && strcmp(a, b) == 0) {
            match = true;
            break;
        }
    }
    fclose(expected);
    fclose(actual);
    return match;
}

static bool same_namespace(int expected_fd, pid_t pid) {
    return same_session_mountinfo(expected_fd, pid);
}

static int sweep_session_processes(int expected_fd, uint32_t uid, int signal) {
    DIR *dir = opendir("/proc");
    if (!dir) return -1;
    struct dirent *entry;
    int count = 0;
    while ((entry = readdir(dir)) != NULL) {
        char *end = NULL;
        long value = strtol(entry->d_name, &end, 10);
        if (!end || *end != '\0' || value <= 0 || value > INT32_MAX) continue;
        pid_t pid = (pid_t)value;
        if (pid == getpid() || !same_namespace(expected_fd, pid)) continue;
        char status_path[64];
        if (snprintf(status_path, sizeof(status_path), "/proc/%ld", (long)pid) >= (int)sizeof(status_path)) continue;
        struct stat st;
        if (stat(status_path, &st) < 0 || st.st_uid != (uid_t)uid) continue;
        if (kill(pid, signal) == 0 || errno == EPERM) count++;
    }
    closedir(dir);
    return count;
}

static int reap_detached_session_processes(int expected_fd, uint32_t uid) {
    if (expected_fd < 0) return 0;
    if (sweep_session_processes(expected_fd, uid, SIGTERM) < 0) return -1;
    for (int attempt = 0; attempt < 40; attempt++) {
        int remaining = sweep_session_processes(expected_fd, uid, 0);
        if (remaining < 0) return -1;
        if (remaining == 0) return 0;
        sleep_ms(50);
    }
    if (sweep_session_processes(expected_fd, uid, SIGKILL) < 0) return -1;
    for (int attempt = 0; attempt < 20; attempt++) {
        int remaining = sweep_session_processes(expected_fd, uid, 0);
        if (remaining < 0) return -1;
        if (remaining == 0) return 0;
        sleep_ms(50);
    }
    return -1;
}

/* Fork only after the privileged namespace was captured. The helper's process-identity check
 * excludes itself; the parent remains in the original namespace and reaps this helper. */
static int cleanup_detached_session_processes(int ns_fd, uint32_t uid) {
    if (ns_fd < 0) return 0;
    pid_t helper = fork();
    if (helper < 0) { close(ns_fd); return -1; }
    if (helper == 0) {
        if (setgroups(0, NULL) < 0 || setgid((gid_t)uid) < 0 || setuid((uid_t)uid) < 0) _exit(120);
        if (drop_all_caps() < 0) _exit(121);
        _exit(reap_detached_session_processes(ns_fd, uid) == 0 ? 0 : 1);
    }
    close(ns_fd);
    int status = 0;
    int rc = -1;
    uint64_t start = boot_ms();
    for (;;) {
        rc = waitpid(helper, &status, WNOHANG);
        if (rc == helper || (rc < 0 && errno != EINTR)) break;
        uint64_t now = boot_ms();
        if (now == 0 || now - start >= 5000) {
            (void)kill(helper, SIGKILL);
            do { rc = waitpid(helper, &status, 0); } while (rc < 0 && errno == EINTR);
            break;
        }
        sleep_ms(20);
    }
    return rc == helper && WIFEXITED(status) && WEXITSTATUS(status) == 0 ? 0 : -1;
}

static bool drop_to_app(uid_t uid) {
    if (setgroups(0, NULL) < 0 || setgid(uid) < 0 || setuid(uid) < 0) return false;
    if (getuid() != uid || geteuid() != uid || getgid() != uid || getegid() != uid) return false;
    if (drop_all_caps() < 0) return false;
    (void)prctl(PR_CAP_AMBIENT, PR_CAP_AMBIENT_CLEAR_ALL, 0, 0, 0);
    return prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) == 0;
}

/* KernelSU module only. Neither a user-supplied lock path nor a plan is accepted. */
static int recover_credentials_command(const char *app_uid) {
    uint32_t uid;
    if (!parse_uid(app_uid, &uid) || uid >= 100000) return EXIT_USAGE;
    if (getuid() != 0 || geteuid() != 0) return EXIT_NOT_ROOT;
    int lock_fd;
    const char *reason = acquire_lock("/data/adb/dsh-pocket/engine.lock", &lock_fd);
    if (reason) return strcmp(reason, "lockHeld") == 0 ? CREDENTIAL_BUSY : CREDENTIAL_UNSAFE;
    if (!drop_to_app(uid)) { close(lock_fd); return EXIT_SETUP; }
    enum credential_result result = recover_credential_lock(false);
    close(lock_fd);
    if (result == CREDENTIAL_REMOVED) { puts("removed"); return 0; }
    if (result == CREDENTIAL_RECORDED) { puts("recorded"); return 0; }
    return result;
}

/* Child path: own group, optional fixed chroot, App UID, no groups/caps, no inherited FDs,
 * fixed stdio, minimal non-secret environment, bound to the supervisor's lifetime. The plan
 * script owns its own full quoting/environment; HOME is only a placeholder for the initial shell.
 * In chroot mode the verified Plan is read by the dropped shell on stdin (root never reads it),
 * and the script restores stdin=/dev/null before exec'ing the engine. In direct mode stdin is
 * /dev/null from the start; in app mode stdout/stderr stay on the verified private pipes. */
static void run_plan_as_app(const char *plan, uint32_t uid, bool app_pipe, pid_t expected_parent,
                            const struct chroot_option *chroot, int ready_fd, struct job_budget *budget) {
    if (setpgid(0, 0) < 0) _exit(CHILD_SETUP_FAILED);
    int plan_fd = -1;
    if (chroot && chroot->root) {
        plan_fd = open(plan, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
        if (plan_fd < 0 || !valid_plan_fd(plan_fd, uid)) _exit(CHILD_SETUP_FAILED);
        const char *reason = enter_chroot(chroot->root, uid, chroot->storage, budget);
        if (reason) {
            log_event("refused", 0, reason);
            _exit(CHILD_SETUP_FAILED);
        }
        char ready = 'R';
        if (budget) {
            if (!budget_mark_required()) {
                log_event("refused", 0, "toolBudgetMarkerUnavailable");
                _exit(CHILD_SETUP_FAILED);
            }
            bool entered_engine = false;
            if (budget_publish(budget,uid,&entered_engine)) log_event("toolBudget",0,"ready");
            else log_event("toolBudget",0,"unavailable");
            if (entered_engine) ready = 'B'; /* Exact ownership, independent of the guest interface. */
        }
        if (ready_fd >= 0) {
            if (write(ready_fd, &ready, 1) != 1) _exit(CHILD_SETUP_FAILED);
            close(ready_fd);
            ready_fd = -1;
        }
    }
    if (!drop_to_app(uid)) _exit(CHILD_SETUP_FAILED);
    /* A force-killed supervisor must not leave the root engine running alone. */
    bind_parent_lifetime(expected_parent);

    /* Only the production chroot under the daily engine lock has a job budget.
     * The parent keeps the lock through this check and the entire engine run. */
    if (budget && chroot && chroot->root) {
        enum credential_result result = recover_credential_lock(true);
        if (result == CREDENTIAL_REMOVED) log_event("credentialLock", 0, "emptyLockRemoved");
        else if (result == CREDENTIAL_BUSY) log_event("credentialLock", 0, "writerActive");
        else if (result == CREDENTIAL_UNSAFE || result == CREDENTIAL_ERROR)
            log_event("credentialLock", 0, "recoveryRefused");
    }

    /* An ignored disposition survives exec; the parent ignores SIGPIPE only in app mode, so
     * restore the default here for the plan. */
    struct sigaction sigpipe_dfl;
    memset(&sigpipe_dfl, 0, sizeof(sigpipe_dfl));
    sigpipe_dfl.sa_handler = SIG_DFL;
    sigemptyset(&sigpipe_dfl.sa_mask);
    if (sigaction(SIGPIPE, &sigpipe_dfl, NULL) < 0) _exit(CHILD_SETUP_FAILED);

    int devnull = open("/dev/null", O_RDWR);
    if (devnull < 0) _exit(CHILD_SETUP_FAILED);
    if (plan_fd >= 0) {
        if (dup2(plan_fd, 0) < 0) _exit(CHILD_SETUP_FAILED);
        if (plan_fd > 2) close(plan_fd);
    } else if (dup2(devnull, 0) < 0) _exit(CHILD_SETUP_FAILED);
    if (!app_pipe && (dup2(devnull, 1) < 0 || dup2(devnull, 2) < 0)) _exit(CHILD_SETUP_FAILED);
    if (devnull > 2) close(devnull);
    close_inherited_fds();

    const bool chrooted = chroot && chroot->root;
#if defined(__ANDROID__)
    const char *shell = chrooted ? "/bin/sh" : "/system/bin/sh";
    char *const direct_envp[] = {"PATH=/system/bin:/system/xbin", "HOME=/", NULL};
    char *const chroot_envp[] = {"PATH=/usr/local/bin:/usr/bin:/bin", "HOME=/root", NULL};
    char *const *envp = chrooted ? chroot_envp : direct_envp;
#else
    const char *shell = "/bin/sh";
    char *const envp[] = {"PATH=/usr/local/bin:/usr/bin:/bin", chrooted ? "HOME=/root" : "HOME=/", NULL};
#endif
    if (chrooted) {
        char *const argv[] = {(char *)shell, "-s", NULL};
        execve(shell, argv, envp);
    } else {
        char *const argv[] = {(char *)shell, (char *)plan, NULL};
        execve(shell, argv, envp);
    }
    _exit(CHILD_SETUP_FAILED);
}

/* Detect leader exit WITHOUT reaping (WNOWAIT); 1 exited, 0 running, -1 unavailable. */
static int child_exited(pid_t pid, int *status, int *code) {
    siginfo_t info;
    memset(&info, 0, sizeof(info));
    int rc;
    do {
        rc = waitid(P_PID, (id_t)pid, &info, WEXITED | WNOHANG | WNOWAIT);
    } while (rc < 0 && errno == EINTR);
    if (rc < 0) return -1;
    if (info.si_pid != pid) return 0;
    if (status) *status = info.si_status;
    if (code) *code = info.si_code;
    return 1;
}

/* 1 alive, 0 confirmed gone (ESRCH), -1 cannot confirm. */
static int group_alive(pid_t pgid) {
    if (kill(-pgid, 0) == 0) return 1;
    return errno == ESRCH ? 0 : -1;
}

/* TERM the group, fixed 3 s grace, then KILL. The whole KILL phase shares one 2 s deadline:
 * the leader is reaped only after waitid(WNOWAIT) confirms exit, and waitpid uses WNOHANG, so
 * an unkillable (D-state) process can never block the return. stopped requires ESRCH. On
 * stopIncomplete this process still exits and frees the lock: start a new session only after
 * manually confirming the old process group is gone. */
static int stop_session(pid_t pid, const char *reason) {
    log_event("stopping", pid, reason);
    (void)kill(-pid, SIGTERM);

    uint64_t grace_start = boot_ms();
    for (;;) {
        uint64_t now = boot_ms(); /* not reaping is what keeps the PGID reserved */
        if (now == 0 || now - grace_start >= TERM_GRACE_MS) break;
        sleep_ms(SLICE_MS);
    }

    (void)kill(-pid, SIGKILL);
    uint64_t kill_start = boot_ms();
    int leader_reaped = 0;
    for (;;) {
        if (!leader_reaped && child_exited(pid, NULL, NULL) != 0) {
            int rc;
            do { rc = waitpid(pid, NULL, WNOHANG); } while (rc < 0 && errno == EINTR);
            if (rc == pid || (rc < 0 && errno == ECHILD)) leader_reaped = 1;
        }
        if (group_alive(pid) == 0) {
            log_event("stopped", pid, reason);
            return 0;
        }
        uint64_t now = boot_ms();
        if (now == 0 || now - kill_start >= KILL_GRACE_MS) break;
        sleep_ms(20);
    }
    log_event("stopIncomplete", pid, reason);
    return 1;
}

/* Recorded identity of the App-owned end marker. Root only lstats it; the unlink happens in the
 * dropped helper, which re-checks this identity so a replaced file is never deleted. */
struct marker_identity {
    dev_t dev;
    ino_t ino;
    uid_t uid;
};

/* Metadata-only check: regular file (lstat, so a symlink is refused), owned by the target UID,
 * mode 0600, exactly one link. The marker contents are never opened or read. */
static const char *marker_metadata(const char *path, uint32_t uid, struct marker_identity *out) {
    struct stat st;
    if (lstat(path, &st) < 0) return "markerStatFailed";
    if (S_ISLNK(st.st_mode)) return "markerSymlink";
    if (!S_ISREG(st.st_mode)) return "markerNotRegular";
    if (st.st_uid != (uid_t)uid) return "markerOwnerMismatch";
    if ((st.st_mode & (mode_t)07777) != (mode_t)0600) return "markerModeMismatch";
    if (st.st_nlink != 1) return "markerLinkCount";
    out->dev = st.st_dev;
    out->ino = st.st_ino;
    out->uid = (uid_t)uid;
    return NULL;
}

/* Dropped helper body (runs as the App UID): re-check the recorded identity, then unlink. Only
 * lstat and unlink on this one path; no open, read, exec or other filesystem interface. */
static int marker_retire_verified(const char *path, const struct marker_identity *want) {
    struct stat st;
    if (lstat(path, &st) < 0) return -1;
    if (S_ISLNK(st.st_mode) || !S_ISREG(st.st_mode)) return -2;
    if (st.st_uid != want->uid) return -3;
    if (st.st_dev != want->dev || st.st_ino != want->ino) return -4;
    if ((st.st_mode & (mode_t)07777) != (mode_t)0600) return -5;
    if (st.st_nlink != 1) return -6;
    if (unlink(path) < 0) return -7;
    return 0;
}

/* Fork the fixed helper: clear groups, setgid/setuid, caps and no_new_privs, close inherited FDs,
 * point stdio at /dev/null, then retire the marker. Nothing is exec'd. */
static int marker_retire_start(const char *path, const struct marker_identity *want, pid_t *helper_out) {
    pid_t helper = fork();
    if (helper < 0) return -1;
    if (helper == 0) {
        if (setgroups(0, NULL) < 0) _exit(120);
        if (setgid(want->uid) < 0) _exit(121);
        if (setuid(want->uid) < 0) _exit(122);
        if (getuid() != want->uid || geteuid() != want->uid ||
            getgid() != want->uid || getegid() != want->uid) {
            _exit(123);
        }
        if (drop_all_caps() < 0) _exit(124);
        (void)prctl(PR_CAP_AMBIENT, PR_CAP_AMBIENT_CLEAR_ALL, 0, 0, 0);
        if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) < 0) _exit(125);
        close_inherited_fds();
        int devnull = open("/dev/null", O_RDWR);
        if (devnull < 0) _exit(126);
        for (int fd = 0; fd < 3; fd++) if (dup2(devnull, fd) < 0) _exit(127);
        if (devnull > 2) close(devnull);
        _exit(marker_retire_verified(path, want) == 0 ? 0 : 1);
    }
    *helper_out = helper;
    return 0;
}

/* Wait for the helper with a fixed 2 s bound; never blocks past it. Returns 0 on a confirmed
 * successful unlink, 1 on a confirmed failure or an unconfirmable child state, -1 when the bound
 * expires while the helper is still our child. A child whose state cannot be read, or whose
 * identity was already lost (ECHILD), is never signalled by the stale PID. */
static int marker_retire_wait(pid_t helper) {
    uint64_t start = boot_ms();
    for (;;) {
        int status = 0, code = 0;
        int exited = child_exited(helper, &status, &code);
        if (exited < 0) return 1; /* state unavailable: no timeout kill by a stale PID */
        if (exited > 0) {
            int rc;
            do { rc = waitpid(helper, NULL, WNOHANG); } while (rc < 0 && errno == EINTR);
            if (rc == helper) return (code == CLD_EXITED && status == 0) ? 0 : 1;
            if (rc < 0 && errno == ECHILD) return 1; /* identity lost: not a confirmation */
        }
        uint64_t now = boot_ms();
        if (now == 0 || now - start >= MARKER_GRACE_MS) break;
        sleep_ms(20);
    }
    (void)kill(helper, SIGKILL);
    (void)waitpid(helper, NULL, WNOHANG);
    return -1;
}

/* Retire the marker only where the session's cleanup is confirmed (or nothing was forked). */
static int retire_marker(const char *path, const struct marker_identity *want) {
    pid_t helper = -1;
    if (marker_retire_start(path, want, &helper) != 0) return -1;
    return marker_retire_wait(helper);
}

/* ---------------- session-end SELinux label sweep ----------------
 *
 * Every root-context process in a session creates files under the App's own data tree labelled
 * app_data_file:s0 WITHOUT the App's categories. The App domain (e.g.
 * u:r:untrusted_app_27:s0:cNNN,cMNNN,c512,c768) can no longer read or unlink them: the next
 * start then fails its PRoot-link tidy, resolv.conf update and any other write in that tree.
 * setcon/fscreate are not granted to the KernelSU su domain (verified on device), so files keep
 * arriving category-less; the only durable repair is relabelling them here, while this session's
 * supervisor still holds the lock.
 *
 * The sweep runs after confirmed group cleanup (or a refusal before the plan fork), bounded by
 * LABEL_SWEEP_BUDGET_MS, and only under the App's verified package data root. Entries already
 * carrying the exact expected context are untouched; app_data_file entries with any other level
 * are rewritten to the App's own level; unexpected types are counted but left alone. */

struct label_sweep {
    char expected[192]; /* u:object_r:app_data_file:s0:cNNN,cMNNN,c512,c768 */
    uint64_t deadline_ms;
    unsigned fixed, skipped, untouched, unreadable;
    bool expired;
};

static bool app_selinux_level(uint32_t uid, char *out, size_t cap) {
    unsigned app_id = uid - 10000u;
    int n = snprintf(out, cap, "s0:c%u,c%u,c512,c768",
                     app_id & 0xffu, 256u + ((app_id >> 8) & 0xffu));
    return n > 0 && (size_t)n < cap;
}

/* The swept root must be a real directory owned by the App UID inside a package component:
 * /data/user/<U>/<pkg>[/...] or /data/user_de/<U>/<pkg>[/...], nothing shallower. A deeper
 * path (e.g. <pkg>/files) is a narrower sweep and equally valid. */
static bool check_sweep_root(const char *root, uint32_t uid) {
    if (!root || strstr(root, "..") != NULL) return false;
    size_t prefix = strncmp(root, "/data/user/", 11) == 0 ? 11 :
                    strncmp(root, "/data/user_de/", 14) == 0 ? 14 : 0;
    if (prefix == 0) return false;
    const char *pkg = strchr(root + prefix, '/');
    if (!pkg || pkg[1] == '\0' || pkg[1] == '/') return false;
    struct stat st;
    if (lstat(root, &st) < 0 || !S_ISDIR(st.st_mode)) return false;
    return st.st_uid == (uid_t)uid;
}

/* nftw's FTW has no userdata on bionic; pass context through a file-local. */
static struct label_sweep *sweep_ctx;

static int sweep_visit(const char *path, const struct stat *st, int flag, struct FTW *w) {
    (void)st; (void)flag; (void)w;
    struct label_sweep *sweep = sweep_ctx;
    if (!sweep) return 0;
    uint64_t now = boot_ms();
    /* A nonzero callback result stops nftw before it walks the rest of the app tree. */
    if (now == 0 || now > sweep->deadline_ms) { sweep->expired = true; return 1; }

    char ctx[256];
    ssize_t n = lgetxattr(path, XATTR_SELINUX, ctx, sizeof(ctx) - 1);
    if (n < 0) { sweep->unreadable++; return 0; }
    ctx[n] = '\0';
    if (strcmp(ctx, sweep->expected) == 0) { sweep->skipped++; return 0; }
    if (strstr(ctx, ":app_data_file:") == NULL) { sweep->untouched++; return 0; }
    if (lsetxattr(path, XATTR_SELINUX, sweep->expected, strlen(sweep->expected) + 1, 0) == 0) {
        sweep->fixed++;
    } else {
        sweep->unreadable++;
    }
    return 0;
}

static void log_sweep(const char *event, const struct label_sweep *sweep, const char *reason) {
    if (status_output.kind == STATUS_UNSET) prepare_status_output();
    if (status_output.kind == STATUS_DROP) return;
    char line[320];
    int length = snprintf(line, sizeof(line),
        "{\"event\":\"%s\",\"fixed\":%u,\"untouched\":%u,\"unreadable\":%u,\"reason\":\"%s\"}\n",
        event, sweep->fixed, sweep->untouched, sweep->unreadable, reason);
    if (length <= 0 || (size_t)length >= sizeof(line)) return;
    if (status_output.kind == STATUS_SOCKET) {
        (void)send(status_output.fd, line, (size_t)length, MSG_DONTWAIT | MSG_NOSIGNAL);
    } else {
        (void)write(status_output.fd, line, (size_t)length);
    }
}

static void sweep_app_labels(const char *root, uint32_t uid) {
    char level[64];
    if (!app_selinux_level(uid, level, sizeof(level))) return;
    struct label_sweep sweep = {0};
    int n = snprintf(sweep.expected, sizeof(sweep.expected), "u:object_r:app_data_file:%s", level);
    if (n <= 0 || (size_t)n >= sizeof(sweep.expected)) return;
    if (!check_sweep_root(root, uid)) {
        log_sweep("labelSweep", &sweep, "sweepRootRefused");
        return;
    }
    uint64_t start = boot_ms();
    if (start == 0) { log_sweep("labelSweep", &sweep, "clockUnavailable"); return; }
    sweep.deadline_ms = start + LABEL_SWEEP_BUDGET_MS;
    sweep_ctx = &sweep;
    /* FTW_DEPTH relabels children before parents; no symlink following. */
    (void)nftw(root, sweep_visit, 20, FTW_PHYS | FTW_DEPTH);
    sweep_ctx = NULL;
    log_sweep("labelSweep", &sweep, sweep.expired ? "sweepBudgetExpired" : "sweepDone");
}

int main(int argc, char **argv) {
    if (argc == 3 && strcmp(argv[1], "--recover-credential-lock") == 0)
        return recover_credentials_command(argv[2]);
    struct chroot_option chroot = {0};
    int base_argc = argc;
    bool options_ok = chroot_options(argc, argv, &base_argc, &chroot);
    /* App mode is detected before anything can be written: its stdio must already be the verified
     * private pipes, otherwise a refusal has no safe destination and stays silent (exit 74). */
    bool app_pipe = base_argc >= 5 && strcmp(argv[4], "--app-pipe") == 0;
    if (app_pipe && check_private_stdio() != NULL) return EXIT_REFUSED;

    if (app_pipe) {
        /* A dead App must not kill the parent through EPIPE before group cleanup runs. */
        struct sigaction sigpipe_ignore;
        memset(&sigpipe_ignore, 0, sizeof(sigpipe_ignore));
        sigpipe_ignore.sa_handler = SIG_IGN;
        sigemptyset(&sigpipe_ignore.sa_mask);
        if (sigaction(SIGPIPE, &sigpipe_ignore, NULL) < 0) {
            log_event("refused", 0, "signalSetupFailed");
            return EXIT_SETUP;
        }
    }

    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = on_signal;
    sigemptyset(&sa.sa_mask);
    if (sigaction(SIGTERM, &sa, NULL) < 0 || sigaction(SIGINT, &sa, NULL) < 0) {
        log_event("refused", 0, "signalSetupFailed");
        return EXIT_SETUP;
    }
    /* SIG_IGN/SA_NOCLDWAIT inherited across exec would auto-reap and break PGID reservation. */
    struct sigaction dfl = {.sa_handler = SIG_DFL};
    (void)sigaction(SIGCHLD, &dfl, NULL);

    uint32_t uid = 0;
    bool args_ok = options_ok && (base_argc == 4 || (base_argc == 5 && app_pipe) ||
        (base_argc == 6 && app_pipe && path_arg(argv[5])) ||
        (base_argc == 7 && app_pipe && path_arg(argv[5]) && path_arg(argv[6])));
    if (!args_ok || !parse_uid(argv[1], &uid) || !path_arg(argv[2]) || !path_arg(argv[3])) {
        usage();
        return EXIT_USAGE;
    }
    const char *plan = argv[2], *lock_path = argv[3];
    const char *marker_path = (base_argc >= 6 && app_pipe) ? argv[5] : NULL;
    const char *sweep_root = (base_argc == 7 && app_pipe) ? argv[6] : NULL;

    if (getuid() != 0 || geteuid() != 0) {
        log_event("refused", 0, "rootRequired");
        return EXIT_NOT_ROOT;
    }

    if (app_pipe) {
        int flags = fcntl(0, F_GETFL);
        if (flags < 0 || fcntl(0, F_SETFL, flags | O_NONBLOCK) < 0) {
            log_event("refused", 0, "appStdioSetupFailed");
            return EXIT_SETUP;
        }
    }

    /* The optional App-owned end marker is checked metadata-only here; the dropped helper
     * re-checks dev/ino before unlinking, so a replaced file is never removed. */
    struct marker_identity marker_id = {0};
    if (marker_path) {
        const char *marker_reason = marker_metadata(marker_path, uid, &marker_id);
        if (marker_reason) {
            log_event("refused", 0, marker_reason);
            return EXIT_REFUSED;
        }
    }

    struct job_budget budget;
    budget_init(&budget);
    const bool needs_budget = app_pipe && chroot.root &&
        strcmp(lock_path,"/data/adb/dsh-pocket/engine.lock") == 0 &&
        (strcmp(chroot.root,"/data/user/0/io.github.kouzakiumi.dsh_pocket/files/runtime/rootfs") == 0 ||
         strcmp(chroot.root,"/data/data/io.github.kouzakiumi.dsh_pocket/files/runtime/rootfs") == 0);
    int lock_fd = -1, ksu_fd = -1, exit_code = EXIT_REFUSED;
    bool plan_forked = false;
    bool initial_refused = false; /* first snapshot != allowed, no plan child forked */
    const char *reason = check_plan(plan, uid);
    if (reason) goto refuse;

    reason = acquire_lock(lock_path, &lock_fd);
    if (reason) goto refuse;

    ksu_fd = ksu_driver_fd();
    enum ksu_state initial_state = ksu_snapshot(ksu_fd, uid, &reason);
    if (initial_state != KSU_ALLOWED) {
        initial_refused = true;
        goto refuse;
    }

    uint64_t last_allowed = boot_ms();
    if (last_allowed == 0) { reason = "clockUnavailable"; goto refuse; }

    if (needs_budget && !budget_prepare(&budget, uid))
        log_event("toolBudget",0,"cgroupsUnavailable");
    /* Snapshot the supervisor PID before fork so the child can detect an already-dead parent. */
    pid_t expected_parent = getpid();
    pid_t child = -1;
    int ready_pipe[2] = {-1, -1};
    if (chroot.root && pipe2(ready_pipe, O_CLOEXEC) < 0) {
        reason = "chrootReadyPipeFailed";
        exit_code = EXIT_SETUP;
        goto refuse;
    }
    child = fork();
    if (child < 0) { reason = "forkFailed"; exit_code = EXIT_SETUP; goto refuse; }
    plan_forked = true;
    if (child == 0) {
        if (ready_pipe[0] >= 0) close(ready_pipe[0]);
        run_plan_as_app(plan, uid, app_pipe, expected_parent, &chroot, ready_pipe[1], needs_budget ? &budget : NULL); /* never returns */
    }
    if (ready_pipe[1] >= 0) close(ready_pipe[1]);
    bool cgroup_owns_engine = false;
    if (ready_pipe[0] >= 0) {
        char ready = 0;
        ssize_t n;
        do { n = read(ready_pipe[0], &ready, 1); } while (n < 0 && errno == EINTR);
        close(ready_pipe[0]);
        cgroup_owns_engine = n == 1 && ready == 'B' && needs_budget && budget.ready;
        if (n != 1 || (ready != 'R' && !cgroup_owns_engine)) {
            reason = "chrootSetupFailed";
            exit_code = EXIT_SETUP;
            goto refuse;
        }
    }
    int session_mountinfo = cgroup_owns_engine ? -1 : open_session_namespace(child, &chroot);
    if (chroot.root && !cgroup_owns_engine && session_mountinfo < 0) {
        (void)kill(child, SIGKILL);
        (void)waitpid(child, NULL, WNOHANG);
        reason = "chrootMountinfoFailed";
        exit_code = EXIT_SETUP;
        goto refuse;
    }
    (void)setpgid(child, child);               /* child also sets its own group first */
    if (getpgid(child) != child) {
        /* Without a confirmed own group, group cleanup would be a false claim. */
        (void)kill(child, SIGKILL);
        (void)waitpid(child, NULL, WNOHANG); /* bounded: never block on a D-state child */
        log_event("refused", child, "processGroupUnavailable");
        exit_code = EXIT_SETUP;
        goto done;
    }
    log_event("started", child, "uidAllowed");

    uint64_t last_query = last_allowed;
    const char *stop_reason = "parentSignal";
    struct control_frame control = {0};
    int child_failed = 0;
    for (;;) {
        int child_status = 0, child_code = 0;
        int exited = child_exited(child, &child_status, &child_code);
        if (exited != 0) {
            int normal = exited > 0 && child_code == CLD_EXITED && child_status == 0;
            child_failed = !normal;
            if (normal) stop_reason = "childExited";
            else if (exited > 0 && child_status == CHILD_SETUP_FAILED) stop_reason = "childSetupFailed";
            else if (exited > 0) stop_reason = "childAbnormalExit";
            else stop_reason = "childStateUnavailable";
            break;
        }
        if (g_stop) break;
        /* Polling happens once per slice (<=50 ms) and never blocks the KSU/exit checks. */
        if (app_pipe) {
            const char *control_reason = app_control_poll(0, &control);
            if (control_reason) { stop_reason = control_reason; break; }
        }

        uint64_t now = boot_ms();
        if (now == 0) { stop_reason = "clockUnavailable"; break; }
        if (now - last_query >= QUERY_INTERVAL_MS) {
            const char *query_reason = NULL;
            enum ksu_state state = ksu_snapshot(ksu_fd, uid, &query_reason);
            last_query = now;
            if (state == KSU_ALLOWED) {
                last_allowed = now;
            } else if (state == KSU_DENIED) {
                stop_reason = query_reason;
                break;
            } else if (now - last_allowed >= UNKNOWN_LIMIT_MS) {
                stop_reason = "authorizationUnknownTimeout";
                break;
            }
        }

        uint64_t due = last_query + QUERY_INTERVAL_MS;
        unsigned wait_ms = SLICE_MS;
        if (now < due && due - now < (uint64_t)wait_ms) wait_ms = (unsigned)(due - now);
        sleep_ms(wait_ms ? wait_ms : 1u);
    }

    bool group_incomplete = stop_session(child, stop_reason) != 0;
    bool jobs_incomplete = !budget_quiesce(&budget);
    if (jobs_incomplete) log_event("stopIncomplete",child,"sessionCgroupPopulated");
    if (group_incomplete || jobs_incomplete) {
        exit_code = EXIT_STOP_INCOMPLETE;
        goto done; /* group cleanup not confirmed: keep the marker */
    }
    /* The child acknowledged actual placement before executing its workload. The kernel has
     * now confirmed the entire private subtree empty. Only legacy/uncovered sessions need
     * their original namespace sweep; avoid inspecting peer processes for a covered run. */
    if (!cgroup_owns_engine && cleanup_detached_session_processes(session_mountinfo, uid) != 0) {
        log_event("stopIncomplete", child, "sessionNamespaceCleanupFailed");
        exit_code = EXIT_STOP_INCOMPLETE;
        goto done;
    }
    bool provisioned = budget.ready;
    if (!budget_release(&budget) && provisioned) {
        log_event("stopIncomplete",child,"jobSlotReleaseFailed");
        exit_code = EXIT_STOP_INCOMPLETE;
        goto done;
    }
    /* Group cleanup is confirmed: restore App-readable labels for whatever this session's
     * root context left behind, before the App can start again with locked-out files. */
    if (sweep_root) sweep_app_labels(sweep_root, uid);
    if (marker_path) {
        if (retire_marker(marker_path, &marker_id) != 0) {
            log_event("markerRetireFailed", 0, "sessionNeedsReview");
            exit_code = EXIT_STOP_INCOMPLETE;
            goto done;
        }
        log_event("markerRetired", 0, "cleanupConfirmed");
    }
    exit_code = child_failed ? EXIT_SETUP : EXIT_OK;
    goto done;

refuse:
    log_event("refused", 0, reason);
    /* Lock held, no plan child forked and the first authorization snapshot was not allowed
     * (denied or unknown): no workload exists, so retire the App marker. Clock/fork failures
     * and a stop that was not confirmed keep it. */
    if (marker_path && lock_fd >= 0 && !plan_forked && initial_refused) {
        if (sweep_root) sweep_app_labels(sweep_root, uid);
        if (retire_marker(marker_path, &marker_id) != 0) {
            log_event("markerRetireFailed", 0, "sessionNeedsReview");
            exit_code = EXIT_STOP_INCOMPLETE;
        } else {
            log_event("markerRetired", 0, "cleanupConfirmed");
        }
    }
done:
    if (budget.life.parent >= 0 || budget.memory.parent >= 0) {
        if (!budget_quiesce(&budget)) log_event("stopIncomplete",0,"sessionCgroupPopulated");
        if (!budget_release(&budget)) log_event("stopIncomplete",0,"jobSlotReleaseFailed");
    }
    close_status_output();
    if (ksu_fd >= 0) close(ksu_fd);
    if (lock_fd >= 0) close(lock_fd);
    return exit_code;
}
