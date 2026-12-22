// BeatCore.h - the music-light numbers, pure C (no iOS). A port of PhoneBeat's Analyzer.java + Wled.java (S10 app, lightsync\phone\app):
// 16 WLED frequency bands, loudness, beat, bass/middle/treble, each band divided by its own slowly falling peak, and the 49-byte packet
// (44 bytes WLED audio sync V2 + beat, flags, bass, mid, high) that lightsync\phonesource.py already reads.
#ifndef BEATCORE_H
#define BEATCORE_H
#include <stdint.h>
#include <stddef.h>

#define BL_BANDS 16
#define BL_N 1024
#define BL_PACKET 49

typedef struct {
    float bands[BL_BANDS];
    float loud, raw, beat, bass, mid, high, magnitude, major_hz;
    int onset, silent;
} bl_frame;

typedef struct {
    double hann[BL_N], re[BL_N], im[BL_N], cs[BL_N / 2], sn[BL_N / 2], mag[BL_N / 2 + 1];
    int bitrev[BL_N];
    double norm, rate;
    int lo[BL_BANDS], hi[BL_BANDS];
    double peaks[BL_BANDS], group_peaks[3], group_out[3], out[BL_BANDS];
    double peak_total, loud, beat, prev_hit;
    double bass_hist[4];
    int bass_count;
} bl_analyzer;

void bl_analyzer_init(bl_analyzer *a, double rate);
void bl_analyzer_set_rate(bl_analyzer *a, double rate);
/* window: exactly BL_N mono samples -1..1, dt: seconds since the previous frame */
void bl_analyzer_process(bl_analyzer *a, const float *window, double dt, bl_frame *f);
void bl_encode(const bl_frame *f, uint8_t out[BL_PACKET]);

#endif
