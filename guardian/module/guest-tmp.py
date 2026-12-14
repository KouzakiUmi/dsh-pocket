"""Select the disk-backed guest /tmp for this Android boot and retire older generations."""
import contextlib
import ctypes
import errno
import fcntl
import json
import os
import re
import stat
import sys
import uuid
from pathlib import Path

DIRECTORY = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
TARGET = "var/tmp/dsh-go-boots/"
GENERATION = re.compile(r"boot-(0|[1-9][0-9]*)")
NEXT_LINK = ".dsh-go-tmp-next"


@contextlib.contextmanager
def opened(path, flags, parent=None, mode=0o600):
    fd = os.open(path, flags | os.O_CLOEXEC, mode, dir_fd=parent)
    try:
        yield fd
    finally:
        os.close(fd)


def info(parent, name):
    try:
        return os.stat(name, dir_fd=parent, follow_symlinks=False)
    except FileNotFoundError:
        return None


def directory_owner(fd):
    if os.fstat(fd).st_uid != os.geteuid():
        raise ValueError("unexpected directory owner")


def mount_id(fd):
    for line in Path(f"/proc/self/fdinfo/{fd}").read_text().splitlines():
        if line.startswith("mnt_id:"):
            return int(line.split()[1])
    raise RuntimeError("mount identity unavailable")


def checked_target(link, boot):
    if not link.startswith(TARGET) or not (m := GENERATION.fullmatch(link[len(TARGET):])):
        raise ValueError("unrecognized guest /tmp link")
    if int(m[1]) > boot:
        raise ValueError("Android BOOT_COUNT older than active /tmp generation")


def app_label(runtime):
    uid = os.geteuid()
    app = uid - 10000
    expected = f"u:object_r:app_data_file:s0:c{app & 255},c{256 + (app >> 8)},c512,c768".encode()
    label = os.getxattr(runtime, "security.selinux")
    if label.rstrip(b"\0") != expected:
        raise ValueError("unrecognized Android app data label")
    return label


def apply_label(file, label, **kwargs):
    key = "security.selinux"
    if os.getxattr(file, key, **kwargs) != label:
        os.setxattr(file, key, label, **kwargs)
        if os.getxattr(file, key, **kwargs) != label:
            raise PermissionError("could not verify Android app data label")


def rename_new(parent, old, new):
    # The Android host may create the POSIX lock concurrently. Publishing must
    # never replace the inode locked by that host.
    libc = ctypes.CDLL(None, use_errno=True)
    if libc.renameat2(parent, os.fsencode(old), parent, os.fsencode(new), 1) != 0:
        e = ctypes.get_errno()
        if e == errno.EEXIST:
            return False
        raise OSError(e, os.strerror(e))
    os.fsync(parent)
    return True


@contextlib.contextmanager
def generation_lock(base, label):
    name = "tmp-generation.lock"
    if info(base, name) is None:
        stage = ".tmp-generation-lock-" + uuid.uuid4().hex
        with opened(stage, os.O_RDWR | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, base) as fd:
            try:
                apply_label(fd, label)
                rename_new(base, stage, name)
            finally:
                if info(base, stage) is not None:
                    os.unlink(stage, dir_fd=base)
    with opened(name, os.O_RDWR | os.O_NOFOLLOW | os.O_NONBLOCK, base) as lock:
        meta = os.fstat(lock)
        if not stat.S_ISREG(meta.st_mode) or meta.st_nlink != 1 or meta.st_uid != os.geteuid():
            raise ValueError("unexpected tmp-generation.lock")
        apply_label(lock, label)
        fcntl.lockf(lock, fcntl.LOCK_EX)
        yield


def ensure_directory(parent, name, mode, label):
    if info(parent, name) is not None:
        return
    stage = ".dsh-tmp-dir-" + uuid.uuid4().hex
    os.mkdir(stage, 0o700, dir_fd=parent)
    try:
        with opened(stage, DIRECTORY, parent) as fd:
            apply_label(fd, label)
            os.fchmod(fd, mode)
            os.fsync(fd)
        rename_new(parent, stage, name)
    finally:
        if info(parent, stage) is not None:
            os.rmdir(stage, dir_fd=parent)


def select(root, gens, boot, label):
    name = f"boot-{boot}"
    target = TARGET + name
    old = info(root, "tmp")
    backing = info(gens, name)
    if backing is not None and (not stat.S_ISDIR(backing.st_mode) or backing.st_uid != os.geteuid()):
        raise ValueError("boot generation is not an app-owned directory")

    old_link = None
    if old is not None and stat.S_ISLNK(old.st_mode):
        old_link = os.readlink("tmp", dir_fd=root)
        checked_target(old_link, boot)
    adopting = old is not None and old_link is None
    empty_tmp = False
    if adopting:
        if not stat.S_ISDIR(old.st_mode):
            raise ValueError("unexpected guest /tmp type")
        with opened("tmp", DIRECTORY, root) as current:
            directory_owner(current)
            if mount_id(current) != mount_id(gens):
                raise ValueError("mounted guest /tmp")
            apply_label(current, label)
            if stat.S_IMODE(old.st_mode) != 0o1777:
                os.fchmod(current, 0o1777)
            if backing is not None:
                empty_tmp = not os.listdir(current)
    elif backing is None:
        ensure_directory(gens, name, 0o1777, label)
        backing = info(gens, name)

    if backing is not None:
        with opened(name, DIRECTORY, gens) as dest:
            directory_owner(dest)
            if mount_id(dest) != mount_id(gens):
                raise ValueError("generation is mounted")
            if adopting and not empty_tmp and os.listdir(dest):
                raise ValueError("cannot adopt two populated temporary directories")
            apply_label(dest, label)
            if stat.S_IMODE(backing.st_mode) != 0o1777:
                os.fchmod(dest, 0o1777)
                os.fsync(dest)

    staged = info(root, NEXT_LINK)
    if staged is not None:
        if not stat.S_ISLNK(staged.st_mode):
            raise ValueError("unexpected temporary link entry")
        checked_target(os.readlink(NEXT_LINK, dir_fd=root), boot)
        os.unlink(NEXT_LINK, dir_fd=root)
    if old_link == target:
        apply_label(f"/proc/self/fd/{root}/tmp", label, follow_symlinks=False)
        return

    # Prepare and read back the App-addressable link before moving an existing
    # physical /tmp. The next host/module call can finish an interrupted rename.
    os.symlink(target, NEXT_LINK, dir_fd=root)
    try:
        apply_label(f"/proc/self/fd/{root}/{NEXT_LINK}", label, follow_symlinks=False)
        if adopting:
            if empty_tmp:
                os.rmdir("tmp", dir_fd=root)
            else:
                if backing is not None:
                    os.rmdir(name, dir_fd=gens)
                os.rename("tmp", name, src_dir_fd=root, dst_dir_fd=gens)
                os.fsync(gens)
            os.fsync(root)
        os.replace(NEXT_LINK, "tmp", src_dir_fd=root, dst_dir_fd=root)
        os.fsync(root)
    finally:
        if info(root, NEXT_LINK) is not None:
            os.unlink(NEXT_LINK, dir_fd=root)


def remove_entry(parent, name, filesystem):
    # A bind mount can have the same st_dev as its parent. Pin each inode before
    # inspecting its mount ID. All recursive operations stay relative to its fd.
    try:
        pinned = os.open(name, os.O_PATH | os.O_NOFOLLOW | os.O_CLOEXEC, dir_fd=parent)
    except FileNotFoundError:
        return
    try:
        if mount_id(pinned) != filesystem:
            raise OSError(errno.EBUSY, "mounted entry retained")
        st = os.fstat(pinned)
        if stat.S_ISDIR(st.st_mode):
            if st.st_uid == os.geteuid() and st.st_mode & 0o700 != 0o700:
                os.chmod(f"/proc/self/fd/{pinned}", stat.S_IMODE(st.st_mode) | 0o700)
            with opened(".", DIRECTORY, pinned) as child:
                for item in os.listdir(child):
                    remove_entry(child, item, filesystem)
            os.rmdir(name, dir_fd=parent)
        else:
            os.unlink(name, dir_fd=parent)
    except FileNotFoundError:
        pass  # another collector finished this generation
    finally:
        os.close(pinned)


def read_legacy(state, name):
    with opened(name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, state) as fd:
        st = os.fstat(fd)
        if not stat.S_ISREG(st.st_mode) or st.st_uid != os.geteuid() or st.st_nlink != 1:
            raise ValueError("unexpected release6 metadata")
        with os.fdopen(fd, "r", encoding="ascii", closefd=False) as f:
            return json.load(f)


def retire_legacy(base):
    if info(base, "tmp-reclaim") is None:
        return
    with opened("tmp-reclaim", DIRECTORY, base) as state:
        directory_owner(state)
        if mount_id(state) != mount_id(base):
            raise ValueError("mounted release6 state")
        fcntl.flock(state, fcntl.LOCK_EX)
        names = set(os.listdir(state))
        if names:
            if "policy.json" not in names or names - {"policy.json", "pending.json", "retired"}:
                raise ValueError("unrecognized files in release6 state")
            policy = read_legacy(state, "policy.json")
            if not (isinstance(policy, dict) and policy.get("version") == 1
                    and isinstance(policy.get("keep"), list) and isinstance(policy.get("tmp"), list)
                    and isinstance(policy.get("boot"), str)):
                raise ValueError("unrecognized release6 policy")
            if "pending.json" in names:
                pending = read_legacy(state, "pending.json")
                if not isinstance(pending, dict) or set(pending) != {"boot", "guard", "entries"}:
                    raise ValueError("unrecognized release6 plan")
            if "retired" in names:
                with opened("retired", DIRECTORY, state) as old:
                    directory_owner(old)
                    if mount_id(old) != mount_id(state):
                        raise ValueError("mounted release6 trash")
                    trash = os.listdir(old)
                    if not all(re.fullmatch(r"[0-9a-f]{32}", item) for item in trash):
                        raise ValueError("unrecognized release6 trash")
                    for item in trash:
                        remove_entry(old, item, mount_id(old))
                os.rmdir("retired", dir_fd=state)
            if "pending.json" in names:
                os.unlink("pending.json", dir_fd=state)
            os.unlink("policy.json", dir_fd=state)
    os.rmdir("tmp-reclaim", dir_fd=base)


def update(runtime, boot):
    with contextlib.ExitStack() as fds:
        base = fds.enter_context(opened(runtime, DIRECTORY))
        root = fds.enter_context(opened("rootfs", DIRECTORY, base))
        var = fds.enter_context(opened("var", DIRECTORY, root))
        var_tmp = fds.enter_context(opened("tmp", DIRECTORY, var))
        for fd in (base, root, var, var_tmp):
            directory_owner(fd)
        label = app_label(base)
        with generation_lock(base, label):
            ensure_directory(var_tmp, "dsh-go-boots", 0o700, label)
            gens = fds.enter_context(opened("dsh-go-boots", DIRECTORY, var_tmp))
            directory_owner(gens)
            if mount_id(gens) != mount_id(root):
                raise ValueError("boot generations must stay on the guest root filesystem")
            apply_label(gens, label)
            select(root, gens, boot, label)
        print(f"guest /tmp selected boot-{boot}", flush=True)
        failures = 0
        filesystem = mount_id(gens)
        for name in os.listdir(gens):
            m = GENERATION.fullmatch(name)
            if m and int(m[1]) < boot:
                entry = info(gens, name)
                if entry is None:
                    continue
                if not stat.S_ISDIR(entry.st_mode) or entry.st_uid != os.geteuid():
                    print(f"unexpected old generation {name} retained", file=sys.stderr)
                    failures += 1
                    continue
                try:
                    remove_entry(gens, name, filesystem)
                    print(f"recycled {name}")
                except OSError as exc:
                    print(f"could not finish {name}: errno {exc.errno}", file=sys.stderr)
                    failures += 1
        try:
            retire_legacy(base)
        except FileNotFoundError:
            pass
        except (OSError, ValueError) as exc:
            print(f"release6 state retained: {exc}", file=sys.stderr)
            failures += 1
        if failures:
            raise RuntimeError("temporary storage cleanup incomplete")


if __name__ == "__main__":
    runtime, number = sys.argv[1:]
    if not 10000 <= os.geteuid() < 100000 or not re.fullmatch(r"0|[1-9][0-9]*", number):
        raise ValueError("expected app UID and Android BOOT_COUNT")
    update(runtime, int(number))
