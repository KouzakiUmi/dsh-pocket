/* dsh-atomic-write creates the lock with "wx", writes PID + LF and only
 * then closes the writer. A closed zero-byte lock cannot identify its owner
 * and Core will time out on every startup. Never read the credentials file. */
#ifndef DSH_CREDENTIAL_LOCK_H
#define DSH_CREDENTIAL_LOCK_H

#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdbool.h>
#include <sys/stat.h>
#include <unistd.h>

#define CREDENTIAL_LOCK ".credentials.yaml.lock"
enum credential_result {
    CREDENTIAL_ABSENT, CREDENTIAL_REMOVED, CREDENTIAL_BUSY,
    CREDENTIAL_UNSAFE, CREDENTIAL_ERROR, CREDENTIAL_RECORDED
};

static bool credential_lock_owned(const struct stat *st) {
    return S_ISREG(st->st_mode) && st->st_uid == geteuid() &&
           (st->st_mode & 07777) == 0600 && st->st_nlink == 1;
}

/* The caller has already dropped to the app UID and holds engine.lock.
 * A read lease also excludes a writer between exclusive create and PID write,
 * including a writer outside the managed engine. No age or PID guessing. */
static enum credential_result retire_empty_credential_lock(int dir) {
    struct stat before, now;
    if (fstatat(dir, CREDENTIAL_LOCK, &before, AT_SYMLINK_NOFOLLOW) < 0)
        return errno == ENOENT ? CREDENTIAL_ABSENT : CREDENTIAL_ERROR;
    if (!credential_lock_owned(&before)) return CREDENTIAL_UNSAFE;
    if (before.st_size != 0) return CREDENTIAL_RECORDED;

    int fd = openat(dir, CREDENTIAL_LOCK, O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
    if (fd < 0) return errno == ENOENT ? CREDENTIAL_ABSENT : CREDENTIAL_ERROR;
    enum credential_result result = CREDENTIAL_ERROR;
    struct sigaction saved, ignore = {.sa_handler = SIG_IGN};
    sigemptyset(&ignore.sa_mask);
    if (sigaction(SIGIO, &ignore, &saved) < 0) { close(fd); return result; }
    if (fstat(fd, &now) < 0 || now.st_dev != before.st_dev || now.st_ino != before.st_ino) {
        result = CREDENTIAL_UNSAFE;
    } else if (fcntl(fd, F_SETLEASE, F_RDLCK) < 0) {
        if (errno == EAGAIN) result = CREDENTIAL_BUSY;
    } else if (fstatat(dir, CREDENTIAL_LOCK, &now, AT_SYMLINK_NOFOLLOW) < 0 ||
               now.st_dev != before.st_dev || now.st_ino != before.st_ino ||
               !credential_lock_owned(&now) || now.st_size != 0) {
        result = CREDENTIAL_UNSAFE;
    } else if (unlinkat(dir, CREDENTIAL_LOCK, 0) == 0) {
        result = CREDENTIAL_REMOVED;
    }
    close(fd); /* also releases the lease */
    sigaction(SIGIO, &saved, NULL);
    return result;
}

/* Both callers use the same path, starting inside the chroot on engine launch
 * or from the package directory for the unlocked-boot hook and module action. */
static enum credential_result recover_credential_lock(bool chrooted) {
    const char *const parts[] = {"/data/user/0/io.github.kouzakiumi.dsh_pocket",
                                 "files", "runtime", "rootfs", "root", ".dsh", NULL};
    int dir = AT_FDCWD;
    for (int i = chrooted ? 4 : 0; parts[i]; ++i) {
        int next = openat(dir, parts[i], O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC | O_RDONLY);
        int err = errno;
        if (dir != AT_FDCWD) close(dir);
        if (next < 0) return err == ENOENT ? CREDENTIAL_ABSENT : CREDENTIAL_ERROR;
        struct stat st;
        if (fstat(next, &st) < 0 || st.st_uid != geteuid()) {
            close(next);
            return CREDENTIAL_UNSAFE;
        }
        dir = next;
    }
    enum credential_result result = retire_empty_credential_lock(dir);
    close(dir);
    return result;
}
#endif
