/* Reads the ZIP appended to the executable. Plain C without Windows calls, so it can also be tested on the Mac. */
#ifndef DEADLINER_PAYLOAD_H
#define DEADLINER_PAYLOAD_H
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

typedef struct { const uint8_t *base; size_t start, cd, cd_size; unsigned count; uint32_t id; uint64_t total; } Payload;
typedef struct { char name[512]; const uint8_t *data; uint32_t packed, size, crc; uint16_t method; } Entry;

static uint32_t rd16(const uint8_t *p) { return p[0] | (uint32_t)p[1] << 8; }
static uint32_t rd32(const uint8_t *p) { return rd16(p) | rd16(p + 2) << 16; }

static uint32_t crc_of(const uint8_t *p, size_t n) {
    static uint32_t table[256];
    if (!table[1]) for (uint32_t i = 256; i-- > 0;) {
        uint32_t c = i;
        for (int k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320u ^ (c >> 1) : c >> 1;
        table[i] = c;
    }
    uint32_t c = 0xFFFFFFFFu;
    while (n--) c = table[(c ^ *p++) & 255] ^ (c >> 8);
    return c ^ 0xFFFFFFFFu;
}

/* ---- DEFLATE (RFC 1951) ---- */
typedef struct { const uint8_t *p, *end; uint64_t bits; int n, bad; } Bits;
typedef struct { uint16_t slot[1 << 15]; } Huff;   /* symbol << 4 | code length; 0 = no such code */

static void refill(Bits *b) { while (b->n <= 56 && b->p < b->end) { b->bits |= (uint64_t)*b->p++ << b->n; b->n += 8; } }
static uint32_t take(Bits *b, int n) {
    if (b->n < n) { refill(b); if (b->n < n) { b->bad = 1; return 0; } }
    uint32_t v = (uint32_t)(b->bits & (((uint64_t)1 << n) - 1));
    b->bits >>= n; b->n -= n;
    return v;
}
static int build(Huff *h, const uint8_t *len, int n) {
    int count[16] = {0}, next[16], left = 1;
    for (int i = 0; i < n; i++) count[len[i]]++;
    count[0] = 0;
    for (int l = 1, code = 0; l < 16; l++) {
        left = left * 2 - count[l];
        if (left < 0) return 0;
        next[l] = code = (code + count[l - 1]) << 1;
    }
    memset(h->slot, 0, sizeof h->slot);
    for (int s = 0; s < n; s++) if (len[s]) {
        int code = next[len[s]]++, rev = 0;
        for (int i = 0; i < len[s]; i++) rev |= ((code >> i) & 1) << (len[s] - 1 - i);
        for (int i = rev; i < 1 << 15; i += 1 << len[s]) h->slot[i] = (uint16_t)(s << 4 | len[s]);
    }
    return 1;
}
static int symbol(Bits *b, const Huff *h) {
    if (b->n < 15) refill(b);
    int v = h->slot[b->bits & 0x7FFF], l = v & 15;
    if (!l || l > b->n) { b->bad = 1; return -1; }
    b->bits >>= l; b->n -= l;
    return v >> 4;
}
/* Returns 1 only when the stream ends exactly at out_size. */
static int inflate_all(const uint8_t *in, size_t in_size, uint8_t *out, size_t out_size) {
    static const uint16_t lbase[] = {3,4,5,6,7,8,9,10,11,13,15,17,19,23,27,31,35,43,51,59,67,83,99,115,131,163,195,227,258};
    static const uint8_t lextra[] = {0,0,0,0,0,0,0,0,1,1,1,1,2,2,2,2,3,3,3,3,4,4,4,4,5,5,5,5,0};
    static const uint16_t dbase[] = {1,2,3,4,5,7,9,13,17,25,33,49,65,97,129,193,257,385,513,769,1025,1537,2049,3073,4097,6145,
        8193,12289,16385,24577};
    static const uint8_t dextra[] = {0,0,0,0,1,1,2,2,3,3,4,4,5,5,6,6,7,7,8,8,9,9,10,10,11,11,12,12,13,13};
    static const uint8_t order[] = {16,17,18,0,8,7,9,6,10,5,11,4,12,3,13,2,14,1,15};
    Bits b = {in, in + in_size, 0, 0, 0};
    size_t at = 0;
    int last = 0, ok = 0;
    Huff *lit = malloc(sizeof *lit), *dist = malloc(sizeof *dist);
    if (!lit || !dist) goto done;
    while (!last) {
        last = (int)take(&b, 1);
        int type = (int)take(&b, 2);
        if (b.bad) goto done;
        if (type == 0) {
            take(&b, b.n & 7);
            uint32_t n = take(&b, 16), inv = take(&b, 16);
            if (b.bad || (n ^ inv) != 0xFFFF || n > out_size - at) goto done;
            for (; n && b.n >= 8; n--) out[at++] = (uint8_t)take(&b, 8);
            if (n > (size_t)(b.end - b.p)) goto done;
            if (n) { memcpy(out + at, b.p, n); at += n; b.p += n; }
            continue;
        }
        uint8_t len[320] = {0};
        if (type == 1) {
            for (int i = 0; i < 288; i++) len[i] = i < 144 ? 8 : i < 256 ? 9 : i < 280 ? 7 : 8;
            memset(len + 288, 5, 30);
            if (!build(lit, len, 288) || !build(dist, len + 288, 30)) goto done;
        } else if (type == 2) {
            int nl = (int)take(&b, 5) + 257, nd = (int)take(&b, 5) + 1, nc = (int)take(&b, 4) + 4, i = 0;
            if (nl > 286 || nd > 30) goto done;
            for (int k = 0; k < nc; k++) len[order[k]] = (uint8_t)take(&b, 3);
            if (b.bad || !build(lit, len, 19)) goto done;
            memset(len, 0, sizeof len);
            while (i < nl + nd) {
                int s = symbol(&b, lit), run, value = 0;
                if (s < 0) goto done;
                if (s < 16) { len[i++] = (uint8_t)s; continue; }
                if (s == 16) { if (!i) goto done; value = len[i - 1]; run = 3 + (int)take(&b, 2); }
                else run = s == 17 ? 3 + (int)take(&b, 3) : 11 + (int)take(&b, 7);
                if (b.bad || i + run > nl + nd) goto done;
                while (run--) len[i++] = (uint8_t)value;
            }
            if (!len[256] || !build(lit, len, nl) || !build(dist, len + nl, nd)) goto done;
        } else goto done;
        for (;;) {
            int s = symbol(&b, lit);
            if (s < 0) goto done;
            if (s < 256) { if (at == out_size) goto done; out[at++] = (uint8_t)s; continue; }
            if (s == 256) break;
            if ((s -= 257) > 28) goto done;
            size_t n = lbase[s] + take(&b, lextra[s]);
            int d = symbol(&b, dist);
            if (d < 0 || d > 29) goto done;
            size_t back = dbase[d] + take(&b, dextra[d]);
            if (b.bad || back > at || n > out_size - at) goto done;
            for (; n; n--, at++) out[at] = out[at - back];
        }
    }
    ok = at == out_size;
done:
    free(lit); free(dist);
    return ok;
}

/* ---- ZIP: one top folder, no comment, no ZIP64, as written by scripts/package_windows.py ---- */
static int payload_entry(const Payload *z, size_t *pos, Entry *e) {
    size_t end = z->cd + z->cd_size;
    if (*pos > end || end - *pos < 46) return 0;
    const uint8_t *c = z->base + *pos;
    uint32_t name = rd16(c + 28), skip = 46 + name + rd16(c + 30) + rd16(c + 32), at = rd32(c + 42);
    if (rd32(c) != 0x02014b50 || skip > end - *pos || !name || name >= sizeof e->name || (rd16(c + 8) & 1)) return 0;
    e->method = (uint16_t)rd16(c + 10); e->crc = rd32(c + 16); e->packed = rd32(c + 20); e->size = rd32(c + 24);
    size_t room = z->cd - z->start;
    if (at > room || room - at < 30) return 0;
    const uint8_t *l = z->base + z->start + at;
    size_t head = 30 + rd16(l + 26) + rd16(l + 28);
    if (rd32(l) != 0x04034b50 || head > room - at || e->packed > room - at - head) return 0;
    e->data = l + head;
    /* The name without the top folder. Nothing may lead out of the target folder. */
    const char *full = (const char *)c + 46, *slash = memchr(full, '/', name);
    if (!slash) return 0;
    size_t n = name - (size_t)(slash + 1 - full);
    if (!n) return 0;
    memcpy(e->name, slash + 1, n); e->name[n] = 0;
    for (size_t i = 0; i < n; i++) {
        unsigned char ch = (unsigned char)e->name[i];
        if (ch < 32 || ch > 126 || strchr("\\:*?\"<>|", ch)) return 0;
        if ((!i || e->name[i - 1] == '/') && (ch == '/' || ch == '.')) return 0;
    }
    if (e->name[n - 1] == '/' || e->name[n - 1] == '.') return 0;
    *pos += skip;
    return 1;
}
static int payload_open(Payload *z, const uint8_t *file, size_t size) {
    if (size < 22 || rd32(file + size - 22) != 0x06054b50 || rd16(file + size - 2)) return 0;
    const uint8_t *e = file + size - 22;
    size_t cd_size = rd32(e + 12), cd_at = rd32(e + 16);
    if (cd_size > size - 22 || cd_at > size - 22 - cd_size) return 0;
    z->base = file; z->count = rd16(e + 10); z->cd = size - 22 - cd_size; z->cd_size = cd_size; z->start = z->cd - cd_at;
    z->id = crc_of(file + z->cd, cd_size);   /* the directory holds every file's CRC, so this identifies the package */
    z->total = 0;
    size_t pos = z->cd;
    for (unsigned i = 0; i < z->count; i++) { Entry x; if (!payload_entry(z, &pos, &x)) return 0; z->total += x.size; }
    return z->count > 0 && pos == z->cd + cd_size;
}
/* The checked content (free it), or NULL when it is damaged or memory ran out. */
static uint8_t *payload_read(const Entry *e) {
    uint8_t *out = malloc(e->size ? e->size : 1);
    if (!out) return NULL;
    int ok = e->method == 8 ? inflate_all(e->data, e->packed, out, e->size)
        : e->method == 0 && e->packed == e->size ? (memcpy(out, e->data, e->size), 1) : 0;
    if (ok && crc_of(out, e->size) == e->crc) return out;
    free(out);
    return NULL;
}
#endif
