// BeatCore.c - see BeatCore.h. Same recipe and constants as PhoneBeat's Analyzer.java (S10) and lightsync pcsource.py (PC).
#include "BeatCore.h"
#include <math.h>
#include <string.h>

static const double EDGES[BL_BANDS + 1] = {43, 86, 129, 216, 301, 430, 560, 818, 1120, 1421, 1895, 2412, 3015, 3704, 4479, 7106, 9259};
#define FLOOR_RMS 0.002
#define REL_FLOOR 0.02
#define HALF_LIFE_S 8.0
static const int GROUP_FROM[3] = {0, 4, 11};
static const int GROUP_TO[3] = {4, 11, 16};
static const double GROUP_FALL[3] = {10.0, 18.0, 30.0};

static double dmax(double a, double b) { return a > b ? a : b; }
static double dmin(double a, double b) { return a < b ? a : b; }

void bl_analyzer_set_rate(bl_analyzer *a, double rate) {
    a->rate = rate > 0 ? rate : 48000;
    double bin_hz = a->rate / BL_N;
    for (int i = 0; i < BL_BANDS; i++) {
        int lo = (int)ceil(EDGES[i] / bin_hz);
        int hi = (int)ceil(dmin(EDGES[i + 1], a->rate * 0.45) / bin_hz);
        if (hi <= lo) {
            lo = (int)lround(sqrt(EDGES[i] * EDGES[i + 1]) / bin_hz);
            hi = lo + 1;
        }
        if (lo > BL_N / 2) lo = BL_N / 2;
        if (lo < 1) lo = 1;
        if (hi > BL_N / 2 + 1) hi = BL_N / 2 + 1;
        if (hi < lo + 1) hi = lo + 1;
        a->lo[i] = lo;
        a->hi[i] = hi;
    }
}

void bl_analyzer_init(bl_analyzer *a, double rate) {
    memset(a, 0, sizeof(*a));
    double sum = 0;
    for (int i = 0; i < BL_N; i++) {
        a->hann[i] = 0.5 - 0.5 * cos(2.0 * M_PI * i / (BL_N - 1));
        sum += a->hann[i];
    }
    a->norm = 2.0 / sum;
    for (int i = 0; i < BL_N / 2; i++) {
        a->cs[i] = cos(-2.0 * M_PI * i / BL_N);
        a->sn[i] = sin(-2.0 * M_PI * i / BL_N);
    }
    int bits = 10; /* BL_N = 1024 */
    for (int i = 0; i < BL_N; i++) {
        int r = 0;
        for (int b = 0; b < bits; b++) r |= ((i >> b) & 1) << (bits - 1 - b);
        a->bitrev[i] = r;
    }
    for (int i = 0; i < BL_BANDS; i++) a->peaks[i] = FLOOR_RMS;
    for (int g = 0; g < 3; g++) a->group_peaks[g] = FLOOR_RMS;
    a->peak_total = FLOOR_RMS;
    bl_analyzer_set_rate(a, rate);
}

static void fft(bl_analyzer *a) {
    for (int len = 2; len <= BL_N; len <<= 1) {
        int half = len / 2;
        int step = BL_N / len;
        for (int i = 0; i < BL_N; i += len) {
            for (int k = 0; k < half; k++) {
                int x = i + k, y = x + half;
                double wr = a->cs[k * step], wi = a->sn[k * step];
                double tr = a->re[y] * wr - a->im[y] * wi;
                double ti = a->re[y] * wi + a->im[y] * wr;
                a->re[y] = a->re[x] - tr;
                a->im[y] = a->im[x] - ti;
                a->re[x] += tr;
                a->im[x] += ti;
            }
        }
    }
}

void bl_analyzer_process(bl_analyzer *a, const float *window, double dt, bl_frame *f) {
    dt = dmax(1e-3, dmin(0.5, dt));
    double decay = exp(-dt * log(2.0) / HALF_LIFE_S);
    double levels[BL_BANDS];
    memset(levels, 0, sizeof(levels));
    double total = 0, top_mag = 0, sum_sq = 0, max_abs = 0;
    int top_bin = 1;
    for (int i = 0; i < BL_N; i++) {
        double v = window[i];
        if (!isfinite(v)) v = 0;
        if (v > 1) v = 1;
        if (v < -1) v = -1;
        max_abs = dmax(max_abs, fabs(v));
        sum_sq += v * v;
        int j = a->bitrev[i];
        a->re[j] = v * a->hann[i];
        a->im[j] = 0;
    }
    int silent = max_abs < 1e-4;
    if (!silent) {
        total = sqrt(sum_sq / BL_N);
        fft(a);
        for (int k = 1; k <= BL_N / 2; k++) {
            a->mag[k] = hypot(a->re[k], a->im[k]) * a->norm;
            if (a->mag[k] > top_mag && k < BL_N / 2) {
                top_mag = a->mag[k];
                top_bin = k;
            }
        }
        for (int i = 0; i < BL_BANDS; i++) {
            double s = 0;
            for (int k = a->lo[i]; k < a->hi[i]; k++) s += a->mag[k] * a->mag[k];
            levels[i] = sqrt(s / 2.0);
        }
    }
    a->peak_total = dmax(dmax(a->peak_total * decay, total), FLOOR_RMS);
    double floor_v = dmax(FLOOR_RMS, REL_FLOOR * a->peak_total);
    int gate = total > FLOOR_RMS * 0.5;
    for (int i = 0; i < BL_BANDS; i++) {
        a->peaks[i] = dmax(a->peaks[i] * decay, dmax(levels[i], floor_v));
        double target = (gate && levels[i] > FLOOR_RMS * 0.5) ? dmin(1.0, levels[i] / a->peaks[i]) : 0.0;
        double fall = exp(-dt * (i < 4 ? 10.0 : i < 11 ? 18.0 : 30.0));
        a->out[i] = target > a->out[i] ? target : target + (a->out[i] - target) * fall;
        f->bands[i] = (float)a->out[i];
    }
    for (int g = 0; g < 3; g++) {
        double s = 0;
        for (int i = GROUP_FROM[g]; i < GROUP_TO[g]; i++) s += levels[i] * levels[i];
        double level = sqrt(s);
        a->group_peaks[g] = dmax(a->group_peaks[g] * decay, dmax(level, floor_v));
        double target = level > FLOOR_RMS * 0.5 ? dmin(1.0, level / a->group_peaks[g]) : 0.0;
        a->group_out[g] = target > a->group_out[g] ? target : target + (a->group_out[g] - target) * exp(-dt * GROUP_FALL[g]);
    }
    f->bass = (float)a->group_out[0];
    f->mid = (float)a->group_out[1];
    f->high = (float)a->group_out[2];
    double raw = gate ? pow(dmin(1.0, total / a->peak_total), 0.7) : 0.0;
    a->loud = raw > a->loud ? raw : raw + (a->loud - raw) * exp(-dt * 7.0);
    double bass = silent ? 0 : sqrt((levels[0] * levels[0] + levels[1] * levels[1] + levels[2] * levels[2]) / 3.0);
    memmove(a->bass_hist, a->bass_hist + 1, sizeof(double) * 3);
    a->bass_hist[3] = bass;
    if (a->bass_count < 4) a->bass_count++;
    double base = bass;
    if (a->bass_count > 1) {
        double m = 1e300;
        for (int i = 4 - a->bass_count; i < 3; i++) m = dmin(m, a->bass_hist[i]);
        base = dmax(m, FLOOR_RMS * 0.5);
    }
    double rise = bass > FLOOR_RMS ? bass / base - 1.0 : 0.0;
    double hit = dmin(1.0, dmax(0.0, rise - 0.35) / 0.9);
    f->onset = (hit > 0.3 && a->prev_hit <= 0.3) ? 1 : 0;
    a->prev_hit = hit;
    a->beat = dmax(a->beat * exp(-dt * 6.5), hit);
    f->beat = (float)a->beat;
    f->raw = (float)raw;
    f->loud = (float)a->loud;
    f->silent = (silent || !gate) ? 1 : 0;
    f->magnitude = (float)dmin(65535.0, top_mag * 32768.0);
    f->major_hz = (float)dmax(1.0, dmin(11025.0, top_bin * a->rate / BL_N));
}

static uint8_t byte_of(double v01, int max) {
    long v = lround(v01 * max);
    if (v < 0) v = 0;
    if (v > max) v = max;
    return (uint8_t)v;
}

static void put_float(uint8_t *p, float v) {
    uint32_t u;
    memcpy(&u, &v, 4);
    p[0] = u & 0xff; p[1] = (u >> 8) & 0xff; p[2] = (u >> 16) & 0xff; p[3] = (u >> 24) & 0xff;
}

void bl_encode(const bl_frame *f, uint8_t out[BL_PACKET]) {
    memset(out, 0, BL_PACKET);
    memcpy(out, "00002", 5);
    put_float(out + 8, (float)byte_of(f->raw, 255));
    put_float(out + 12, (float)byte_of(f->loud, 255));
    out[16] = f->onset ? 1 : 0;
    for (int i = 0; i < BL_BANDS; i++) out[18 + i] = byte_of(f->bands[i], 254);
    put_float(out + 36, f->magnitude);
    put_float(out + 40, f->major_hz);
    out[44] = byte_of(f->beat, 255);
    out[45] = f->silent ? 1 : 0;
    out[46] = byte_of(f->bass, 255);
    out[47] = byte_of(f->mid, 255);
    out[48] = byte_of(f->high, 255);
}
