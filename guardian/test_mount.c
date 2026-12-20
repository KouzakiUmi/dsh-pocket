/* Offline fixtures only. No Android mounts, process enumeration or signals. */
#define main guardian_main
#include "native/root-session.c"
#undef main
#include <assert.h>

static bool parse(char *input, struct dev_mount *result) {
    FILE *file = fmemopen(input, strlen(input), "r");
    assert(file);
    bool ok = read_dev_mount(file, result);
    fclose(file);
    return ok;
}

int main(void) {
    struct dev_mount result;
    char unrelated[] =
        "2 1 0:11 / /proc rw - proc proc rw\n"
        "3 1 0:21 / /dev/shm rw - tmpfs tmpfs rw\n"
        "4 1 0:22 / /device rw - tmpfs tmpfs rw\n"
        "5 1 0:23 / /dev rw - ext4 sys rw\n"
        "6 1 0:24 /subdir /dev rw - tmpfs tmpfs rw\n";
    assert(!parse(unrelated, &result));
    char session[] =
        "2 1 0:11 / /proc rw - proc proc rw\n"
        "58 1 0:123 / /dev rw,nosuid - tmpfs tmpfs rw,mode=755\n"
        "59 58 0:124 / /dev/pts rw - devpts devpts rw\n";
    assert(parse(session, &result));
    assert(result.id == 58 && result.major == 0 && result.minor == 123);
    return 0;
}
