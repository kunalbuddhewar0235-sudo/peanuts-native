// PEANUTS: stable parser for DM_MEM_FILEBACK_KINDS.
// Numeric masks are kept for existing device configs: 1 = shader, 2 = texture, 3 = both.
// The descriptive form remains supported: "shader", "texture", or "shader,texture".
#ifndef PEANUTS_FILEBACK_CONFIG_H
#define PEANUTS_FILEBACK_CONFIG_H
#include <stdlib.h>
#include <string.h>

static inline int peanuts_fileback_kinds(const char *value) {
    if (!value || !*value) return 0;
    char *end = NULL;
    long mask = strtol(value, &end, 10);
    if (end != value) {
        while (*end == ' ' || *end == '\t' || *end == '\r' || *end == '\n') end++;
        if (!*end) return mask >= 0 && mask <= 3 ? (int)mask : 0;
    }
    return (strstr(value, "shader") ? 1 : 0) | (strstr(value, "texture") ? 2 : 0);
}
#endif
