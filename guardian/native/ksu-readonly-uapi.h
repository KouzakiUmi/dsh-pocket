#ifndef DSH_KSU_READONLY_UAPI_H
#define DSH_KSU_READONLY_UAPI_H

#include <stdbool.h>
#include <stdint.h>
#include <sys/ioctl.h>

/* These four read-only commands are unchanged in KernelSU v3.3.1 (UAPI 5),
 * de71f67f (6) and v3.3.2 (7). Recheck their layouts before extending the range.
 * https://github.com/tiann/KernelSU/blob/v3.3.2/uapi/supercall.h
 * https://github.com/tiann/KernelSU/blob/v3.3.2/uapi/feature.h
 * No grant-root, profile-write or feature-write command is defined here.
 */
struct probe_ksu_info { uint32_t version, flags, features, uapi_version; };
struct probe_ksu_uid { uint32_t uid; uint8_t granted; };
struct probe_ksu_feature { uint32_t feature_id; uint64_t value; uint8_t supported; };
struct probe_ksu_safe { uint8_t in_safe_mode; };

#define PROBE_GET_INFO _IOR('K', 2, struct probe_ksu_info)
#define PROBE_SAFE_MODE _IOC(_IOC_READ, 'K', 5, 0)
#define PROBE_UID_GRANTED _IOC(_IOC_READ | _IOC_WRITE, 'K', 8, 0)
#define PROBE_GET_FEATURE _IOC(_IOC_READ | _IOC_WRITE, 'K', 13, 0)
#define PROBE_INSTALL_MAGIC1 0xDEADBEEFUL
#define PROBE_INSTALL_MAGIC2 0xCAFEBABEUL
#define PROBE_SU_COMPAT 0U
#define PROBE_FEATURE_SUPPORTED 1U

static inline bool probe_ksu_compatible(const struct probe_ksu_info *info) {
    return info->version >= 32680U && info->uapi_version >= 5U && info->uapi_version <= 7U;
}

_Static_assert(sizeof(struct probe_ksu_info) == 16, "unexpected info ABI");
_Static_assert(sizeof(struct probe_ksu_uid) == 8, "unexpected UID ABI");
_Static_assert(sizeof(struct probe_ksu_feature) == 24, "unexpected feature ABI");
_Static_assert(sizeof(struct probe_ksu_safe) == 1, "unexpected safe mode ABI");
_Static_assert(PROBE_UID_GRANTED == 0xc0004b08U, "unexpected ioctl encoding");
#endif
