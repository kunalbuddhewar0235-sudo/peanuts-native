// ExeFS-only preparation for direct NSP/XCI play. The large RomFS remains in the original dump;
// only the program files needed by the native loader are materialized in the app's cache.
#define _FILE_OFFSET_BITS 64
#define _GNU_SOURCE
#include "nximport.h"
#include "nx_internal.h"
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define DIRECT_EXEFS_FILE_MAX (512ull << 20)
#define DIRECT_EXEFS_TOTAL_MAX (1ull << 30)

static int direct_tid(const char *s, uint64_t *out) {
    if (!s || strlen(s) != 16) return -1;
    char *end = NULL; errno = 0;
    unsigned long long v = strtoull(s, &end, 16);
    if (errno || !end || *end) return -1;
    *out = (uint64_t)v; return 0;
}
static int direct_write_all(int fd, const void *buf, size_t n) {
    const uint8_t *p = buf;
    while (n) {
        ssize_t w = write(fd, p, n);
        if (w < 0) { if (errno == EINTR) continue; return -1; }
        if (!w) { errno = EIO; return -1; }
        p += (size_t)w; n -= (size_t)w;
    }
    return 0;
}
static int direct_name(const char *s) {
    if (!s || !*s || !strcmp(s, ".") || !strcmp(s, "..")) return 0;
    for (; *s; s++) if (!( (*s >= 'a' && *s <= 'z') || (*s >= 'A' && *s <= 'Z') ||
                            (*s >= '0' && *s <= '9') || *s == '.' || *s == '_' || *s == '-')) return 0;
    return 1;
}
static int direct_write_file(const NxNode *f, const char *dir) {
    char path[1400]; uint8_t *buf = NULL; int fd = -1, rc = -1;
    if (!direct_name(f->name) || f->is_dir) { nx_err("ExeFS contains an unsafe or nested entry: %s", f->name); return -1; }
    if (f->size > DIRECT_EXEFS_FILE_MAX) { nx_err("ExeFS entry %s exceeds the 512 MiB extraction limit", f->name); return -1; }
    if (snprintf(path, sizeof path, "%s/%s", dir, f->name) >= (int)sizeof path) { nx_err("ExeFS path is too long"); return -1; }
    fd = open(path, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0600);
    if (fd < 0) { nx_err("cannot create %s: %s", path, strerror(errno)); return -1; }
    buf = malloc(NX_CHUNK);
    if (!buf) { nx_err("out of memory preparing ExeFS"); goto out; }
    for (uint64_t off = 0; off < f->size; ) {
        size_t n = f->size - off < NX_CHUNK ? (size_t)(f->size - off) : NX_CHUNK;
        if (nx_node_read(f, off, buf, n) || direct_write_all(fd, buf, n)) {
            nx_err("cannot extract ExeFS file %s: %s", f->name, nximport_last_error()); goto out;
        }
        off += n;
    }
    if (fsync(fd)) { nx_err("cannot sync ExeFS file %s: %s", f->name, strerror(errno)); goto out; }
    rc = 0;
out:
    free(buf); if (close(fd) && !rc) rc = -1;
    return rc;
}
static void direct_cleanup(const char *tmp, const NxNode *tree) {
    if (tree) for (int i = 0; i < tree->nkids; i++) {
        char p[1400]; if (!tree->kids[i]->is_dir && snprintf(p, sizeof p, "%s/exefs/%s", tmp, tree->kids[i]->name) < (int)sizeof p) unlink(p);
    }
    char p[1400]; if (snprintf(p, sizeof p, "%s/exefs", tmp) < (int)sizeof p) rmdir(p);
    rmdir(tmp);
}
int nximport_extract_exefs(const char *out_dir, const char **inputs, int n_inputs, const char *base_title_id) {
    NxContainer *cs = NULL; NxTitle **titles = NULL; int *counts = NULL;
    NxNca nca; memset(&nca, 0, sizeof nca); nca.fd = -1;
    NxNode *tree = NULL; const NxTitle *base = NULL, *best = NULL;
    uint64_t want = 0; char tmp[1200], exedir[1240]; int opened = 0, rc = -1, made = 0;
    if (!nx_keys.loaded) { nx_err("keys not loaded (nximport_keys)"); return -1; }
    if (direct_tid(base_title_id, &want)) { nx_err("bad base title ID: expected 16 hexadecimal digits"); return -1; }
    if (!out_dir || !*out_dir || !inputs || n_inputs < 1 || n_inputs > 8) { nx_err("direct ExeFS preparation needs an output folder and 1 to 8 NSP/XCI inputs"); return -1; }
    if (snprintf(tmp, sizeof tmp, "%s.direct-tmp-%ld", out_dir, (long)getpid()) >= (int)sizeof tmp ||
        snprintf(exedir, sizeof exedir, "%s/exefs", tmp) >= (int)sizeof exedir) { nx_err("direct ExeFS output path is too long"); return -1; }
    if (access(out_dir, F_OK) == 0) { nx_err("direct game cache already exists: %s", out_dir); return -1; }
    cs = calloc((size_t)n_inputs, sizeof *cs); titles = calloc((size_t)n_inputs, sizeof *titles); counts = calloc((size_t)n_inputs, sizeof *counts);
    if (!cs || !titles || !counts) { nx_err("out of memory opening direct game inputs"); goto out; }
    for (int i = 0; i < n_inputs; i++) cs[i].fd = -1;
    for (int i = 0; i < n_inputs; i++) {
        if (!inputs[i] || !*inputs[i] || nx_container_open(&cs[i], inputs[i])) goto out;
        opened++;
        if (nx_container_titles(&cs[i], &titles[i], &counts[i])) goto out;
        for (int k = 0; k < counts[i]; k++) {
            const NxTitle *t = &titles[i][k];
            if (t->app_id != want) continue;
            if (t->kind == 0 && t->title_id == want) base = t;
            if (t->kind == 1 && t->program[0] && (!best || t->version > best->version)) best = t;
        }
    }
    if (!best) best = base;
    if (!best || !best->program[0]) { nx_err("no base game or usable update program for title %s in the selected NSP/XCI files", base_title_id); goto out; }
    {
        char name[48]; snprintf(name, sizeof name, "%s.nca", best->program);
        const NxEntry *e = nx_container_find(best->c, name);
        if (!e) { nx_err("%s: program NCA %s is missing (direct play does not accept compressed NCZ entries)", best->c->path, name); goto out; }
        if (nx_nca_open(&nca, best->c, e)) goto out;
        if (!nca.key_ok) { nx_err("%s: %s", name, nca.key_why); goto out; }
    }
    {
        int sec = nx_nca_find_section(&nca, NX_FS_PFS0);
        if (sec < 0 || !(tree = nx_pfs0_tree(&nca, sec))) { if (sec < 0) nx_err("the selected program has no ExeFS"); goto out; }
    }
    {
        NxNode *main = nx_node_find(tree, "main"), *npdm = nx_node_find(tree, "main.npdm");
        if (!main || main->is_dir || !main->size || !npdm || npdm->is_dir || npdm->size < 0x80) {
            nx_err("the selected program ExeFS has no valid main and main.npdm"); goto out;
        }
    }
    if (mkdir(tmp, 0700)) { nx_err("cannot create direct game cache: %s", strerror(errno)); goto out; }
    made = 1;
    if (mkdir(exedir, 0700)) { nx_err("cannot create ExeFS cache folder: %s", strerror(errno)); goto out; }
    {
        uint64_t total = 0;
        for (int i = 0; i < tree->nkids; i++) {
            if (tree->kids[i]->size > DIRECT_EXEFS_TOTAL_MAX - total) { nx_err("ExeFS exceeds the 1 GiB extraction limit"); goto out; }
            total += tree->kids[i]->size;
        }
    }
    for (int i = 0; i < tree->nkids; i++) if (direct_write_file(tree->kids[i], exedir)) goto out;
    if (rename(tmp, out_dir)) { nx_err("cannot publish direct game cache %s: %s", out_dir, strerror(errno)); goto out; }
    made = 0; rc = 0;
    nx_err("direct ExeFS prepared from %s version %u", best->c->path, best->version);
out:
    if (made) direct_cleanup(tmp, tree);
    nx_node_free(tree); if (nca.fd >= 0 || nca.store) nx_nca_close(&nca);
    if (titles) for (int i = 0; i < n_inputs; i++) free(titles[i]);
    if (cs) for (int i = 0; i < opened; i++) nx_container_close(&cs[i]);
    free(counts); free(titles); free(cs);
    return rc;
}
