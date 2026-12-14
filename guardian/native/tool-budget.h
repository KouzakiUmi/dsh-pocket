/* Per-session Android job accounting. Only the guardian owns the group directories. */
#include <sys/vfs.h>
#include <inttypes.h>

#define BUDGET_SLOTS 10
#define BUDGET_PER_TOOL_BYTES "4294967296"
#define BUDGET_ALL_TOOLS_BYTES "8589934592"
#define BUDGET_CGROUP2_MAGIC 0x63677270
#define BUDGET_CGROUP_MAGIC 0x27e0eb
#define BUDGET_TMPFS_MAGIC 0x01021994

struct budget_groups {
    int parent, session, jobs, engine;
    int slots[BUDGET_SLOTS];
};
struct job_budget {
    struct budget_groups life, memory;
    char name[80];
    bool ready;
};

static void budget_init(struct job_budget *b) {
    struct budget_groups blank = {.parent = -1, .session = -1, .jobs = -1, .engine = -1};
    for (int i = 0; i < BUDGET_SLOTS; i++) blank.slots[i] = -1;
    b->life = b->memory = blank;
    b->name[0] = '\0';
    b->ready = false;
}

static int budget_dir(int fd, const char *name) {
    return openat(fd, name, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
}

static int budget_new_dir(int fd, const char *name) {
    if (mkdirat(fd, name, 0755) < 0) return -1;
    int d = budget_dir(fd, name);
    if (d < 0) (void)unlinkat(fd, name, AT_REMOVEDIR);
    return d;
}

static int budget_family(const char *where, uint64_t magic) {
    int root = open(where, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    struct statfs fs;
    if (root < 0) return -1;
    int d = -1;
    if (fstatfs(root, &fs) == 0 && (uint64_t)fs.f_type == magic) {
        bool created = mkdirat(root, "DSHPocketTool", 0700) == 0;
        if (created || errno == EEXIST) {
            d = budget_dir(root, "DSHPocketTool");
            struct stat st;
            if (d >= 0 && ((created && fchmod(d, 0700) < 0) || fstat(d, &st) < 0 || st.st_uid != 0 ||
                           (st.st_mode & 0777) != 0700)) {
                close(d);
                d = -1;
            }
        }
    }
    close(root);
    return d;
}

static bool budget_write(int dir, const char *name, const char *value) {
    int fd = openat(dir, name, O_WRONLY | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0) return false;
    size_t len = strlen(value);
    ssize_t n;
    do {
        n = write(fd, value, len);
    } while (n < 0 && errno == EINTR);
    close(fd);
    return n == (ssize_t)len;
}

static bool budget_read(int dir, const char *name, char *out, size_t capacity) {
    int fd = openat(dir, name, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0) return false;
    ssize_t n;
    do {
        n = read(fd, out, capacity - 1);
    } while (n < 0 && errno == EINTR);
    close(fd);
    if (n < 0 || n == (ssize_t)capacity - 1) return false;
    out[n] = '\0';
    return true;
}

static bool budget_limit(int d, const char *field, const char *limit) {
    char buf[64];
    if (!budget_write(d, field, limit) || !budget_read(d, field, buf, sizeof(buf))) return false;
    buf[strcspn(buf, "\n")] = '\0';
    return strcmp(buf, limit) == 0;
}

static bool budget_delegate(int d, const char *name, uint32_t uid, mode_t mode) {
    int fd = openat(d, name, O_WRONLY | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0) return false;
    bool ok = fchown(fd, (uid_t)uid, (gid_t)uid) == 0 && fchmod(fd, mode) == 0;
    close(fd);
    return ok;
}

static const char *const budget_slots[BUDGET_SLOTS] = {"0", "1", "2", "3", "4", "5", "6", "7", "8", "9"};

/* Create only new per-session groups. Never adopt even an empty existing session name. */
static bool budget_prepare(struct job_budget *b, uint32_t uid) {
    uint64_t start = boot_ms();
    if (!start) return false;
    snprintf(b->name, sizeof(b->name), "s-%u-%ld-%" PRIu64, uid, (long)getpid(), start);
    b->life.parent = budget_family("/sys/fs/cgroup", BUDGET_CGROUP2_MAGIC);
    if (b->life.parent < 0) return false;
    b->memory.parent = budget_family("/dev/memcg/apps", BUDGET_CGROUP_MAGIC);
    if (b->memory.parent < 0) return false;
    b->life.session = budget_new_dir(b->life.parent, b->name);
    b->memory.session = budget_new_dir(b->memory.parent, b->name);
    if (b->life.session < 0 || b->memory.session < 0) return false;
    /* Only Bash workers enter the v1 memory subtree. The engine and tool monitors stay outside. */
    char hierarchy[16];
    if (!budget_read(b->memory.session, "memory.use_hierarchy", hierarchy, sizeof(hierarchy)) ||
        strcmp(hierarchy, "1\n") != 0 ||
        !budget_limit(b->memory.session, "memory.limit_in_bytes", BUDGET_ALL_TOOLS_BYTES) ||
        !budget_limit(b->memory.session, "memory.memsw.limit_in_bytes", BUDGET_ALL_TOOLS_BYTES))
        return false;
    b->life.engine = budget_new_dir(b->life.session, "engine");
    b->life.jobs = budget_new_dir(b->life.session, "jobs");
    if (b->life.engine < 0 || b->life.jobs < 0 ||
        !budget_delegate(b->life.session, "cgroup.procs", uid, 0600))
        return false;
    for (int i = 0; i < BUDGET_SLOTS; i++) {
        int life = b->life.slots[i] = budget_new_dir(b->life.jobs, budget_slots[i]);
        int mem = b->memory.slots[i] = budget_new_dir(b->memory.session, budget_slots[i]);
        if (life < 0 || mem < 0 || !budget_limit(mem, "memory.limit_in_bytes", BUDGET_PER_TOOL_BYTES) ||
            !budget_limit(mem, "memory.memsw.limit_in_bytes", BUDGET_PER_TOOL_BYTES) ||
            !budget_delegate(mem, "cgroup.procs", uid, 0600) ||
            !budget_delegate(life, "cgroup.procs", uid, 0600) ||
            !budget_delegate(life, "cgroup.kill", uid, 0200))
            return false;
        char events[256];
        if (!budget_read(life, "cgroup.events", events, sizeof(events)) || !strstr(events, "populated 0\n"))
            return false;
    }
    int kill_fd = openat(b->life.session, "cgroup.kill", O_WRONLY | O_NOFOLLOW | O_CLOEXEC);
    if (kill_fd < 0) return false;
    close(kill_fd);
    char session_events[256];
    if (!budget_read(b->life.session, "cgroup.events", session_events, sizeof(session_events)) ||
        !strstr(session_events, "populated 0\n")) return false;
    return b->ready = true;
}

/* Reuse only descriptors opened before the chroot. The target is created in this child's
 * freshly mounted root-owned /dev tmpfs; the App controls neither side of a privileged bind. */
/* Linux requires bind mount sources from the caller's mount namespace. Refresh the
 * root-owned parents' pinned group handles in the unshared namespace, before chroot. */
static bool budget_local_fd(int *fd, const char *base, const char *session, const char *suffix) {
    char path[192];
    if (snprintf(path,sizeof(path),"%s/DSHPocketTool/%s%s",base,session,suffix) >= (int)sizeof(path)) return false;
    int local = open(path,O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC|O_RDONLY);
    if (local < 0) return false;
    struct stat before, after;
    if (fstat(*fd,&before) < 0 || fstat(local,&after) < 0 ||
        before.st_dev != after.st_dev || before.st_ino != after.st_ino || after.st_uid != 0) {
        close(local);
        return false;
    }
    close(*fd);
    *fd=local;
    return true;
}

static bool budget_local_sources(struct job_budget *b) {
    return budget_local_fd(&b->life.jobs,"/sys/fs/cgroup",b->name,"/jobs") &&
           budget_local_fd(&b->memory.session,"/dev/memcg/apps",b->name,"");
}

static bool budget_bind_fd(int source, int target) {
    char from[64], to[64];
    snprintf(from, sizeof(from), "/proc/self/fd/%d", source);
    snprintf(to, sizeof(to), "/proc/self/fd/%d", target);
    return mount(from, to, NULL, MS_BIND, NULL) == 0;
}

static bool budget_lock(int dir, const char *name, uint32_t uid) {
    int fd = openat(dir, name, O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC | O_RDWR, 0600);
    if (fd < 0) return false;
    bool ok = fchown(fd, 0, (gid_t)uid) == 0 && fchmod(fd, 0660) == 0;
    close(fd);
    return ok;
}

static int budget_private_dev(void) {
    int dev = open("/dev", O_DIRECTORY | O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    if (dev < 0) return -1;
    struct statfs fs;
    struct stat st;
    if (fstatfs(dev, &fs) < 0 || fs.f_type != BUDGET_TMPFS_MAGIC || fstat(dev, &st) < 0 || st.st_uid != 0 ||
        (st.st_mode & 0022)) {
        close(dev);
        return -1;
    }
    return dev;
}

static bool budget_mark_required(void) {
    int dev = budget_private_dev();
    if (dev < 0) return false;
    int fd =
        openat(dev, ".dsh-tool-budget-required", O_EXCL | O_CREAT | O_NOFOLLOW | O_CLOEXEC | O_WRONLY, 0444);
    bool ok = fd >= 0 && fchmod(fd, 0444) == 0;
    if (fd >= 0) close(fd);
    close(dev);
    return ok;
}

static bool budget_publish(const struct job_budget *b, uint32_t uid, bool *entered_engine) {
    *entered_engine = false;
    if (!b->ready) return false;
    int dev = budget_private_dev();
    if (dev < 0) return false;
    bool ok = false;
    int stage = -1, locks = -1, life = -1, memory = -1;
    if (mkdirat(dev, ".dsh-tool-budget-setup", 0700) < 0) goto out;
    stage = budget_dir(dev, ".dsh-tool-budget-setup");
    if (stage < 0) goto out;
    locks = budget_new_dir(stage, "locks");
    life = budget_new_dir(stage, "life");
    memory = budget_new_dir(stage, "memory");
    if (locks < 0 || life < 0 || memory < 0 || fchmod(locks, 0755) < 0) goto out;
    for (int i = 0; i < BUDGET_SLOTS; i++)
        if (!budget_lock(locks, budget_slots[i], uid)) goto out;
    if (!budget_bind_fd(b->life.jobs, life) ||
        !budget_bind_fd(b->memory.session, memory) || !budget_write(b->life.engine, "cgroup.procs", "0"))
        goto out;
    /* Accounting ownership changed at the successful self-migration, even if publishing
     * the guest interface then fails. The on-disk required marker still makes tools fail closed. */
    *entered_engine = true;
    if (renameat(dev, ".dsh-tool-budget-setup", dev, "dsh-tool-budget") < 0) goto out;
    /* Last operation makes the complete interface accessible. A partial stage remains root-only
     * until its private namespace goes away. All capabilities/descriptors are dropped before exec. */
    ok = fchmod(stage, 0755) == 0;
out:
    if (memory >= 0) close(memory);
    if (life >= 0) close(life);
    if (locks >= 0) close(locks);
    if (stage >= 0) close(stage);
    close(dev);
    return ok;
}

/* The only callers end the whole guardian session. This kills the engine leaf and
 * all job leaves together, including separate sessions/process groups created by tools.
 * A per-job cancellation or OOM never invokes this operation. */
static bool budget_quiesce(const struct job_budget *b) {
    if (!b->ready) return true;
    if (!budget_write(b->life.session, "cgroup.kill", "1")) return false;
    uint64_t start = boot_ms();
    for (;;) {
        char events[256];
        if (!budget_read(b->life.session, "cgroup.events", events, sizeof(events))) return false;
        if (strstr(events, "populated 0\n")) return true;
        uint64_t now = boot_ms();
        if (!start || !now || now - start >= 2000) return false;
        sleep_ms(20);
    }
}

static bool budget_remove(int parent, const char *name, int fd) {
    if (fd < 0) return true;
    close(fd);
    return unlinkat(parent, name, AT_REMOVEDIR) == 0;
}

static bool budget_release(struct job_budget *b) {
    bool ok = true;
    for (int i = 0; i < BUDGET_SLOTS; i++) {
        if (!budget_remove(b->memory.session, budget_slots[i], b->memory.slots[i])) ok = false;
        if (!budget_remove(b->life.jobs, budget_slots[i], b->life.slots[i])) ok = false;
    }
    if (!budget_remove(b->life.session, "jobs", b->life.jobs)) ok = false;
    if (!budget_remove(b->life.session, "engine", b->life.engine)) ok = false;
    if (!budget_remove(b->memory.parent, b->name, b->memory.session)) ok = false;
    if (!budget_remove(b->life.parent, b->name, b->life.session)) ok = false;
    if (b->memory.parent >= 0) close(b->memory.parent);
    if (b->life.parent >= 0) close(b->life.parent);
    budget_init(b);
    return ok;
}
