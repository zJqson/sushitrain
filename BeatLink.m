// BeatLink.m - a small add-on library loaded into our own iPhone music app (Metrolist, built from source). While the app plays music it
// works out PhoneBeat's numbers (BeatCore.c) from the audio the app itself processes and sends them to the PC: home network first, then
// Tailscale, with a pairing key. Nothing when the PC does not answer; no work when nothing plays.
// How it hears the music: Metrolist already puts an MTAudioProcessingTap on its player; we (a) switch on its own spectrum meter
// (SharedAudioSpectrumMeter addConsumer) so the tap exists for every song, and (b) wrap MTAudioProcessingTapCreate /
// ...GetSourceAudio (symbol pointers of the main program only) to get the samples and their time in the song. The frame is sent when
// the player reaches that time (AVPlayerItem.timebase), so pause, seek and speed changes need nothing extra.
// Config: BeatLink.json in the app bundle (or env BEATLINK_CONFIG for tests): {"hosts":[..],"port":N,"token":"..","app":".."}.
#import <Foundation/Foundation.h>
#import <AVFoundation/AVFoundation.h>
#import <MediaToolbox/MediaToolbox.h>
#import <CoreMedia/CoreMedia.h>
#import <MediaPlayer/MediaPlayer.h>
#import <QuartzCore/QuartzCore.h>
#import <objc/message.h>
#import <objc/runtime.h>
#include <TargetConditionals.h>
#include <arpa/inet.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <mach-o/dyld.h>
#include <mach-o/loader.h>
#include <mach/mach.h>
#include <math.h>
#include <netdb.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <os/lock.h>
#include <poll.h>
#include <stdatomic.h>
#include <sys/socket.h>
#include <unistd.h>
#include "BeatCore.h"

#define BL_TAPS 64   /* one slot per live tap; a full table only means that tap is not wrapped */
#define BL_RING (1u << 17)
#define BL_BLOCKS 256
#define BL_QUEUE 900
#define BL_HOP_HZ 30.0

typedef struct { double start; uint32_t pos, count; } bl_block;
typedef struct { double t; uint8_t b[BL_PACKET]; } bl_queued;

typedef struct {
    MTAudioProcessingTapCallbacks orig;
    void *orig_client;
    _Atomic(void *) tap;
    uint64_t seq;
    _Atomic int had_item; /* a player item owns this tap: pace by its clock, never burst */
    double rate;
    int channels, is_float, noninterleaved;
    float *ring;
    _Atomic uint32_t written;
    bl_block blocks[BL_BLOCKS];
    _Atomic uint32_t bw;
    /* below: worker queue only */
    uint32_t br;
    bl_analyzer *an;
    float window[BL_N];
    int wpos;
    double hop_left, expect;
    bl_queued *q;
    int qh, qn;
    double last_block_wall, clock_t;
} bl_tap;

static bl_tap *_Atomic g_taps[BL_TAPS];
static _Atomic int g_want_audio;
static _Atomic int g_delay_bt, g_delay_speaker, g_delay_wired;
static _Atomic int g_early_ms = 25; /* sent this much before the window ends (the analysis is about this late); the PC can change it */
static _Atomic unsigned g_created, g_blocks, g_notime, g_sent, g_dropped;
static int g_hook_create, g_hook_source, g_meter_on;

static NSArray<NSString *> *g_hosts;
static int g_port;
static NSString *g_token, *g_app;

static dispatch_queue_t g_worker, g_net, g_logq;
static dispatch_source_t g_data_src, g_timer, g_read_src;
static NSMapTable *g_items;               /* tap -> AVPlayerItem (weak) */
static os_unfair_lock g_items_lock = OS_UNFAIR_LOCK_INIT;
static int g_fd = -1;                     /* net queue only */
static double g_next_try, g_connected_at;
static int g_fail;
static double g_last_sent, g_last_state, g_last_meta_check;
static int g_playing;
static NSString *g_last_title;
static _Atomic int g_route_dirty = 1;
static NSString *g_route = @"speaker";  /* worker queue only */

static __thread void *bl_tls_tap;
static __thread int bl_tls_have;
static __thread double bl_tls_start;

/* ---------- log (no secrets) ---------- */
static void bl_log(NSString *fmt, ...) NS_FORMAT_FUNCTION(1, 2);
static void bl_log(NSString *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    NSString *line = [[NSString alloc] initWithFormat:fmt arguments:ap];
    va_end(ap);
    NSLog(@"BeatLink %@", line);
    if (!g_logq) return;
    dispatch_async(g_logq, ^{
        NSString *dir = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, YES).firstObject;
        if (!dir) return;
        NSString *path = [dir stringByAppendingPathComponent:@"beatlink.log"];
        NSDictionary *attr = [[NSFileManager defaultManager] attributesOfItemAtPath:path error:nil];
        NSString *full = [NSString stringWithFormat:@"%.3f %@\n", [NSDate date].timeIntervalSince1970, line];
        NSData *data = [full dataUsingEncoding:NSUTF8StringEncoding];
        NSFileHandle *h = [NSFileHandle fileHandleForWritingAtPath:path];
        if (!h || [attr fileSize] > 200 * 1024) {
            [data writeToFile:path atomically:YES];
            return;
        }
        [h seekToEndOfFile];
        [h writeData:data];
        [h closeFile];
    });
}

/* ---------- config ---------- */
static BOOL bl_load_config(void) {
    NSString *path = nil;
    const char *env = getenv("BEATLINK_CONFIG");
    if (env && *env) path = [NSString stringWithUTF8String:env];
    if (!path) path = [[NSBundle mainBundle] pathForResource:@"BeatLink" ofType:@"json"];
    if (!path) return NO;
    NSData *data = [NSData dataWithContentsOfFile:path];
    if (!data) return NO;
    id obj = [NSJSONSerialization JSONObjectWithData:data options:0 error:nil];
    if (![obj isKindOfClass:[NSDictionary class]]) return NO;
    NSDictionary *d = obj;
    NSArray *hosts = d[@"hosts"];
    g_port = [d[@"port"] intValue];
    g_token = [d[@"token"] isKindOfClass:[NSString class]] ? d[@"token"] : nil;
    g_app = [d[@"app"] isKindOfClass:[NSString class]] ? d[@"app"] : @"app";
    NSMutableArray *ok = [NSMutableArray array];
    if ([hosts isKindOfClass:[NSArray class]])
        for (id h in hosts)
            if ([h isKindOfClass:[NSString class]] && [(NSString *)h length]) [ok addObject:h];
    g_hosts = [ok copy];
    return g_hosts.count && g_port > 0 && g_token.length;
}

/* ---------- symbol pointers of the main program ---------- */
static int bl_rebind_image(const struct mach_header_64 *mh, intptr_t slide, void *from, void *to) {
    int count = 0;
    const uint8_t *p = (const uint8_t *)(mh + 1);
    for (uint32_t i = 0; i < mh->ncmds; i++) {
        const struct load_command *lc = (const struct load_command *)p;
        if (lc->cmd == LC_SEGMENT_64) {
            const struct segment_command_64 *seg = (const struct segment_command_64 *)p;
            if (!strncmp(seg->segname, "__DATA", 6) || !strncmp(seg->segname, "__AUTH", 6)) {
                const struct section_64 *sec = (const struct section_64 *)(p + sizeof(*seg));
                for (uint32_t s = 0; s < seg->nsects; s++) {
                    uint32_t type = sec[s].flags & SECTION_TYPE;
                    if (type != S_NON_LAZY_SYMBOL_POINTERS && type != S_LAZY_SYMBOL_POINTERS && strncmp(sec[s].sectname, "__got", 16) &&
                        strncmp(sec[s].sectname, "__la_symbol_ptr", 16) && strncmp(sec[s].sectname, "__auth_got", 16))
                        continue;
                    void **slot = (void **)((uintptr_t)sec[s].addr + slide);
                    size_t n = (size_t)(sec[s].size / sizeof(void *));
                    for (size_t k = 0; k < n; k++) {
                        if (slot[k] != from) continue;
                        vm_address_t page = (vm_address_t)&slot[k] & ~((vm_address_t)vm_page_size - 1);
                        kern_return_t kr = vm_protect(mach_task_self(), page, vm_page_size, 0, VM_PROT_READ | VM_PROT_WRITE | VM_PROT_COPY);
                        if (kr == KERN_SUCCESS) {
                            slot[k] = to;
                            count++;
                        }
                    }
                }
            }
        }
        p += lc->cmdsize;
    }
    return count;
}

static int bl_rebind(void *from, void *to) {
    int count = 0;
    for (uint32_t i = 0; i < _dyld_image_count(); i++) {
        const struct mach_header *h = _dyld_get_image_header(i);
        if (h && h->magic == MH_MAGIC_64 && h->filetype == MH_EXECUTE)
            count += bl_rebind_image((const struct mach_header_64 *)h, _dyld_get_image_vmaddr_slide(i), from, to);
    }
    return count;
}

/* ---------- the wrapped audio tap (real-time thread: no locks, no allocations, no ObjC) ---------- */
typedef OSStatus (*bl_create_fn)(CFAllocatorRef, const MTAudioProcessingTapCallbacks *, MTAudioProcessingTapCreationFlags, MTAudioProcessingTapRef *);
typedef OSStatus (*bl_source_fn)(MTAudioProcessingTapRef, CMItemCount, AudioBufferList *, MTAudioProcessingTapFlags *, CMTimeRange *, CMItemCount *);
static bl_create_fn g_orig_create;
static bl_source_fn g_orig_source;

static bl_tap *bl_find(MTAudioProcessingTapRef tap) {
    for (int i = 0; i < BL_TAPS; i++) {
        bl_tap *t = atomic_load_explicit(&g_taps[i], memory_order_acquire);
        if (t && atomic_load_explicit(&t->tap, memory_order_relaxed) == (void *)tap) return t;
    }
    return NULL;
}

static void bl_cb_init(MTAudioProcessingTapRef tap, void *clientInfo, void **tapStorageOut) {
    bl_tap *t = clientInfo;
    atomic_store(&t->tap, (void *)tap);
    if (t->orig.init) t->orig.init(tap, t->orig_client, tapStorageOut);
}

static void bl_cb_prepare(MTAudioProcessingTapRef tap, CMItemCount maxFrames, const AudioStreamBasicDescription *fmt) {
    bl_tap *t = bl_find(tap);
    if (!t) return;
    if (t->orig.prepare) t->orig.prepare(tap, maxFrames, fmt);
    if (!fmt) return;
    t->rate = fmt->mSampleRate;
    t->channels = (int)fmt->mChannelsPerFrame;
    t->is_float = fmt->mFormatID == kAudioFormatLinearPCM && (fmt->mFormatFlags & kAudioFormatFlagIsFloat) && fmt->mBitsPerChannel == 32;
    t->noninterleaved = (fmt->mFormatFlags & kAudioFormatFlagIsNonInterleaved) != 0;
    if (!t->ring) t->ring = calloc(BL_RING, sizeof(float));
}

static void bl_cb_unprepare(MTAudioProcessingTapRef tap) {
    bl_tap *t = bl_find(tap);
    if (t && t->orig.unprepare) t->orig.unprepare(tap);
}

static void bl_cb_finalize(MTAudioProcessingTapRef tap) {
    bl_tap *t = bl_find(tap);
    if (!t) return;
    if (t->orig.finalize) t->orig.finalize(tap);
    atomic_store(&t->tap, NULL);
    dispatch_async(g_worker, ^{
        for (int i = 0; i < BL_TAPS; i++) {
            bl_tap *expected = t;
            atomic_compare_exchange_strong(&g_taps[i], &expected, (bl_tap *)NULL);
        }
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, NSEC_PER_SEC), g_worker, ^{
            free(t->ring);
            free(t->an);
            free(t->q);
            free(t);
        });
    });
}

static void bl_capture(bl_tap *t, const AudioBufferList *abl, int frames) {
    float *ring = t->ring;
    if (!ring || !abl || !abl->mNumberBuffers || frames <= 0) return;
    if (frames > (int)(BL_RING / 4)) frames = BL_RING / 4;
    uint32_t w = atomic_load_explicit(&t->written, memory_order_relaxed);
    if (t->noninterleaved) {
        const float *l = abl->mBuffers[0].mData;
        const float *r = abl->mNumberBuffers > 1 ? abl->mBuffers[1].mData : l;
        if (!l || abl->mBuffers[0].mDataByteSize < (UInt32)frames * sizeof(float)) return;
        if (!r) r = l;
        for (int i = 0; i < frames; i++) ring[(w + (uint32_t)i) & (BL_RING - 1)] = 0.5f * (l[i] + r[i]);
    } else {
        const float *d = abl->mBuffers[0].mData;
        int ch = (int)abl->mBuffers[0].mNumberChannels;
        if (!d || ch < 1 || abl->mBuffers[0].mDataByteSize < (UInt32)(frames * ch) * sizeof(float)) return;
        for (int i = 0; i < frames; i++)
            ring[(w + (uint32_t)i) & (BL_RING - 1)] = ch > 1 ? 0.5f * (d[i * ch] + d[i * ch + 1]) : d[i];
    }
    atomic_store_explicit(&t->written, w + (uint32_t)frames, memory_order_release);
    uint32_t bw = atomic_load_explicit(&t->bw, memory_order_relaxed);
    bl_block *b = &t->blocks[bw % BL_BLOCKS];
    b->start = bl_tls_have ? bl_tls_start : NAN;
    b->pos = w;
    b->count = (uint32_t)frames;
    atomic_store_explicit(&t->bw, bw + 1, memory_order_release);
}

static void bl_cb_process(MTAudioProcessingTapRef tap, CMItemCount numberFrames, MTAudioProcessingTapFlags flags, AudioBufferList *abl,
                          CMItemCount *numberFramesOut, MTAudioProcessingTapFlags *flagsOut) {
    bl_tap *t = bl_find(tap);
    if (!t) return;
    bl_tls_tap = (void *)tap;
    bl_tls_have = 0;
    t->orig.process(tap, numberFrames, flags, abl, numberFramesOut, flagsOut);
    bl_tls_tap = NULL;
    if (atomic_load_explicit(&g_want_audio, memory_order_relaxed) && t->is_float && numberFramesOut)
        bl_capture(t, abl, (int)*numberFramesOut);
    dispatch_source_merge_data(g_data_src, 1);
}

static OSStatus bl_get_source(MTAudioProcessingTapRef tap, CMItemCount numberFrames, AudioBufferList *abl, MTAudioProcessingTapFlags *flagsOut,
                              CMTimeRange *timeRangeOut, CMItemCount *numberFramesOut) {
    CMTimeRange local = kCMTimeRangeInvalid;
    CMTimeRange *range = timeRangeOut ? timeRangeOut : &local;
    OSStatus status = g_orig_source(tap, numberFrames, abl, flagsOut, range, numberFramesOut);
    if (status == noErr && bl_tls_tap == (void *)tap && !bl_tls_have && CMTIME_IS_NUMERIC(range->start)) {
        bl_tls_start = CMTimeGetSeconds(range->start);
        bl_tls_have = 1;
    }
    return status;
}

static OSStatus bl_create(CFAllocatorRef allocator, const MTAudioProcessingTapCallbacks *callbacks, MTAudioProcessingTapCreationFlags flags,
                          MTAudioProcessingTapRef *tapOut) {
    if (!callbacks || callbacks->version != kMTAudioProcessingTapCallbacksVersion_0 || !callbacks->process)
        return g_orig_create(allocator, callbacks, flags, tapOut);
    bl_tap *t = calloc(1, sizeof(*t));
    int slot = -1;
    if (t) {
        t->orig = *callbacks;
        t->orig_client = callbacks->clientInfo;
        for (int i = 0; i < BL_TAPS && slot < 0; i++) {
            bl_tap *expected = NULL;
            if (atomic_compare_exchange_strong(&g_taps[i], &expected, t)) slot = i;
        }
    }
    if (slot < 0) {
        free(t);
        return g_orig_create(allocator, callbacks, flags, tapOut);
    }
    t->seq = atomic_fetch_add(&g_created, 1) + 1;
    MTAudioProcessingTapCallbacks mine = *callbacks;
    mine.clientInfo = t;
    mine.init = bl_cb_init;
    mine.finalize = bl_cb_finalize;
    mine.prepare = bl_cb_prepare;
    mine.unprepare = bl_cb_unprepare;
    mine.process = bl_cb_process;
    OSStatus status = g_orig_create(allocator, &mine, flags, tapOut);
    if (status != noErr) {
        atomic_store(&g_taps[slot], (bl_tap *)NULL);
        free(t);
    }
    return status;
}

/* ---------- which player item belongs to a tap ---------- */
static void (*g_orig_set_mix)(id, SEL, AVAudioMix *);
static void bl_set_mix(id self, SEL _cmd, AVAudioMix *mix) {
    g_orig_set_mix(self, _cmd, mix);
    for (AVAudioMixInputParameters *p in mix.inputParameters) {
        MTAudioProcessingTapRef tap = p.audioTapProcessor;
        if (!tap) continue;
        os_unfair_lock_lock(&g_items_lock);
        [g_items setObject:self forKey:(__bridge id)tap];
        os_unfair_lock_unlock(&g_items_lock);
        bl_tap *t = bl_find(tap);
        if (t) atomic_store(&t->had_item, 1);
    }
}

static AVPlayerItem *bl_item(bl_tap *t) {
    void *tap = atomic_load(&t->tap);
    if (!tap) return nil;
    os_unfair_lock_lock(&g_items_lock);
    AVPlayerItem *item = [g_items objectForKey:(__bridge id)(CFTypeRef)tap];
    os_unfair_lock_unlock(&g_items_lock);
    return item;
}

/* ---------- network (g_net only) ---------- */
static void bl_net_close(const char *why) {
    if (g_fd < 0) return;
    if (g_read_src) {
        dispatch_source_cancel(g_read_src);
        g_read_src = nil;
    } else {
        close(g_fd);
    }
    g_fd = -1;
    atomic_store(&g_want_audio, 0);
    bl_log(@"closed: %s", why);
}

static int bl_connect_one(NSString *host, int port, int timeout_ms) {
    struct addrinfo hints, *res = NULL;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;
    hints.ai_flags = AI_NUMERICHOST;
    char service[16];
    snprintf(service, sizeof(service), "%d", port);
    if (getaddrinfo(host.UTF8String, service, &hints, &res) != 0 || !res) return -1;
    int fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd >= 0) {
        fcntl(fd, F_SETFL, fcntl(fd, F_GETFL, 0) | O_NONBLOCK);
        int rc = connect(fd, res->ai_addr, res->ai_addrlen);
        if (rc != 0 && errno == EINPROGRESS) {
            struct pollfd pfd = {fd, POLLOUT, 0};
            int err = -1;
            socklen_t len = sizeof(err);
            if (poll(&pfd, 1, timeout_ms) == 1 && getsockopt(fd, SOL_SOCKET, SO_ERROR, &err, &len) == 0 && err == 0) rc = 0;
        }
        if (rc != 0) {
            close(fd);
            fd = -1;
        } else {
            fcntl(fd, F_SETFL, fcntl(fd, F_GETFL, 0) & ~O_NONBLOCK);
            int one = 1;
            struct timeval tv = {1, 0};
            setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &one, sizeof(one));
            setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));
            setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, &one, sizeof(one));
            setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
        }
    }
    freeaddrinfo(res);
    return fd;
}

static BOOL bl_send_all(const void *data, size_t n) {
    const uint8_t *p = data;
    while (n) {
        ssize_t k = send(g_fd, p, n, 0);
        if (k <= 0) return NO;
        p += k;
        n -= (size_t)k;
    }
    return YES;
}

static void bl_read_settings(int fd) {
    char buf[1024];
    ssize_t n = recv(fd, buf, sizeof(buf) - 1, MSG_DONTWAIT);
    if (n == 0 || (n < 0 && errno != EAGAIN && errno != EWOULDBLOCK)) {
        if (CACurrentMediaTime() - g_connected_at < 2.0) g_next_try = CACurrentMediaTime() + 60.0;
        bl_net_close("the PC closed the connection");
        return;
    }
    if (n <= 0) return;
    buf[n] = 0;
    for (NSString *line in [[NSString stringWithUTF8String:buf] componentsSeparatedByString:@"\n"]) {
        if (line.length < 2) continue;
        id obj = [NSJSONSerialization JSONObjectWithData:[line dataUsingEncoding:NSUTF8StringEncoding] options:0 error:nil];
        if (![obj isKindOfClass:[NSDictionary class]]) continue;
        NSDictionary *d = obj;
        if (d[@"delay_bt_ms"]) atomic_store(&g_delay_bt, [d[@"delay_bt_ms"] intValue]);
        if (d[@"delay_speaker_ms"]) atomic_store(&g_delay_speaker, [d[@"delay_speaker_ms"] intValue]);
        if (d[@"delay_wired_ms"]) atomic_store(&g_delay_wired, [d[@"delay_wired_ms"] intValue]);
        if (d[@"early_ms"]) atomic_store(&g_early_ms, MAX(0, MIN(1000, [d[@"early_ms"] intValue])));
    }
}

static NSDictionary *bl_diag(void) {
    return @{@"hook_create" : @(g_hook_create), @"hook_source" : @(g_hook_source), @"meter" : @(g_meter_on), @"taps" : @(atomic_load(&g_created)),
             @"blocks" : @(atomic_load(&g_blocks)), @"no_time" : @(atomic_load(&g_notime)), @"sent" : @(atomic_load(&g_sent)),
             @"dropped" : @(atomic_load(&g_dropped))};
}

static void bl_net_ensure(void) {
    if (g_fd >= 0 || CACurrentMediaTime() < g_next_try) return;
    int fd = -1;
    NSString *used = nil;
    for (NSString *host in g_hosts) {
        fd = bl_connect_one(host, g_port, 1500);
        if (fd >= 0) {
            used = host;
            break;
        }
    }
    if (fd < 0) {
        static const double back[6] = {2, 4, 8, 15, 30, 60};
        g_next_try = CACurrentMediaTime() + back[g_fail < 5 ? g_fail : 5];
        if (g_fail++ == 0) bl_log(@"no PC answers (%lu addresses tried): trying again later while music plays", (unsigned long)g_hosts.count);
        return;
    }
    g_fail = 0;
    g_fd = fd;
    g_connected_at = CACurrentMediaTime();
    NSDictionary *hello = @{@"hello" : @1, @"token" : g_token, @"app" : g_app, @"client" : @"BeatLink 1", @"diag" : bl_diag()};
    NSMutableData *line = [[NSJSONSerialization dataWithJSONObject:hello options:0 error:nil] mutableCopy];
    [line appendBytes:"\n" length:1];
    if (!bl_send_all(line.bytes, line.length)) {
        bl_net_close("hello failed");
        return;
    }
    g_read_src = dispatch_source_create(DISPATCH_SOURCE_TYPE_READ, (uintptr_t)fd, 0, g_net);
    dispatch_source_set_event_handler(g_read_src, ^{
        if (g_fd == fd) bl_read_settings(fd);
    });
    dispatch_source_set_cancel_handler(g_read_src, ^{
        close(fd);
    });
    dispatch_resume(g_read_src);
    atomic_store(&g_want_audio, 1);
    g_last_state = 0; /* send a state right away */
    bl_log(@"connected to %@:%d", used, g_port);
}

static void bl_net_frame(char type, NSData *payload) {
    if (g_fd < 0) return;
    uint8_t head[3] = {(uint8_t)type, (uint8_t)(payload.length >> 8), (uint8_t)payload.length};
    NSMutableData *m = [NSMutableData dataWithBytes:head length:3];
    [m appendData:payload];
    if (!bl_send_all(m.bytes, m.length)) bl_net_close("send failed");
}

/* ---------- the state message ---------- */
static NSString *bl_route_now(void) {
#if TARGET_OS_IOS
    NSString *port = [AVAudioSession sharedInstance].currentRoute.outputs.firstObject.portType;
    if ([port isEqualToString:AVAudioSessionPortBluetoothA2DP] || [port isEqualToString:AVAudioSessionPortBluetoothLE] ||
        [port isEqualToString:AVAudioSessionPortBluetoothHFP])
        return @"bt";
    if ([port isEqualToString:AVAudioSessionPortAirPlay]) return @"airplay";
    if ([port isEqualToString:AVAudioSessionPortBuiltInSpeaker] || [port isEqualToString:AVAudioSessionPortBuiltInReceiver]) return @"speaker";
    if (port) return @"wired";
#endif
    return @"speaker";
}

static NSString *bl_route(void) {
    if (atomic_exchange(&g_route_dirty, 0)) g_route = bl_route_now();
    return g_route;
}

static int bl_delay_ms(NSString *route) {
    if ([route isEqualToString:@"bt"]) return atomic_load(&g_delay_bt);
    if ([route isEqualToString:@"wired"]) return atomic_load(&g_delay_wired);
    if ([route isEqualToString:@"speaker"]) return atomic_load(&g_delay_speaker);
    return 0;
}

static void bl_send_state(double position, double rate) {
    NSString *route = bl_route();
    NSDictionary *np = [MPNowPlayingInfoCenter defaultCenter].nowPlayingInfo;
    id title = np[MPMediaItemPropertyTitle] ?: @"", artist = np[MPMediaItemPropertyArtist] ?: @"";
    id album = np[MPMediaItemPropertyAlbumTitle] ?: @"";
    id duration = np[MPMediaItemPropertyPlaybackDuration] ?: [NSNull null];
    g_last_title = [title isKindOfClass:[NSString class]] ? title : @"";
    NSDictionary *d = @{
        @"playing" : g_playing ? @YES : @NO, @"call" : @NO, @"enabled" : @YES, @"route" : route, @"delay_ms" : @(bl_delay_ms(route)),
        @"visualizer" : @"app-tap", @"app" : g_app, @"np_app" : g_app, @"np_playing" : g_playing ? @YES : @NO,
        @"np_title" : [title description], @"np_artist" : [artist description], @"np_album" : [album description],
        @"np_duration_s" : duration, @"np_position_s" : isfinite(position) ? @(position) : (id)[NSNull null], @"np_age_ms" : @0,
        @"np_rate" : @(isfinite(rate) ? rate : 0), @"np_video_id" : @"", @"diag" : bl_diag()
    };
    NSData *json = [NSJSONSerialization dataWithJSONObject:d options:0 error:nil];
    if (!json || json.length > 4000) return;
    g_last_state = CACurrentMediaTime();
    dispatch_async(g_net, ^{
        bl_net_frame('S', json);
    });
}

/* ---------- worker: samples -> frames -> send when the player gets there ---------- */
static void bl_queue_push(bl_tap *t, double time, const bl_frame *f) {
    if (t->qn >= BL_QUEUE) {
        t->qh = (t->qh + 1) % BL_QUEUE;
        t->qn--;
        atomic_fetch_add(&g_dropped, 1);
    }
    bl_queued *e = &t->q[(t->qh + t->qn) % BL_QUEUE];
    e->t = time;
    bl_encode(f, e->b);
    t->qn++;
}

static void bl_consume(bl_tap *t) {
    uint32_t bw = atomic_load_explicit(&t->bw, memory_order_acquire);
    if (bw == t->br || !t->ring || t->rate <= 0) return;
    if (bw - t->br > BL_BLOCKS - 8) t->br = bw - (BL_BLOCKS - 8);
    if (!t->an) {
        t->an = calloc(1, sizeof(bl_analyzer));
        t->q = calloc(BL_QUEUE, sizeof(bl_queued));
        if (!t->an || !t->q) return;
        bl_analyzer_init(t->an, t->rate);
        t->hop_left = t->rate / BL_HOP_HZ;
    }
    if (t->an->rate != t->rate) bl_analyzer_set_rate(t->an, t->rate);
    double hop = t->rate / BL_HOP_HZ;
    while (t->br != bw) {
        bl_block b = t->blocks[t->br % BL_BLOCKS];
        t->br++;
        uint32_t written = atomic_load_explicit(&t->written, memory_order_acquire);
        if (written - b.pos > BL_RING - 4096) continue; /* overwritten */
        double start = b.start;
        if (!isfinite(start)) {
            start = t->clock_t;
            atomic_fetch_add(&g_notime, 1);
        } else if (fabs(start - t->expect) > 0.25) { /* a seek or a new start: what was queued is for another place */
            t->qh = t->qn = 0;
            memset(t->window, 0, sizeof(t->window));
        }
        for (uint32_t i = 0; i < b.count; i++) {
            t->window[t->wpos] = t->ring[(b.pos + i) & (BL_RING - 1)];
            t->wpos = (t->wpos + 1) % BL_N;
            t->hop_left -= 1.0;
            if (t->hop_left <= 0) {
                t->hop_left += hop;
                float lin[BL_N];
                memcpy(lin, t->window + t->wpos, (size_t)(BL_N - t->wpos) * sizeof(float));
                memcpy(lin + (BL_N - t->wpos), t->window, (size_t)t->wpos * sizeof(float));
                bl_frame f;
                bl_analyzer_process(t->an, lin, hop / t->rate, &f);
                bl_queue_push(t, start + (i + 1) / t->rate, &f);
            }
        }
        t->expect = start + b.count / t->rate;
        t->clock_t = t->expect;
        t->last_block_wall = CACurrentMediaTime();
        atomic_fetch_add(&g_blocks, 1);
    }
}

static void bl_timer_stop(void) {
    if (!g_timer) return;
    dispatch_source_cancel(g_timer);
    g_timer = nil;
}

static void bl_tick(void) {
    double now = CACurrentMediaTime();
    bl_tap *best = NULL;
    bl_queued out;
    BOOL have = NO, any_recent = NO;
    double best_pos = NAN, best_rate = 0;
    double extra = (bl_delay_ms(bl_route()) - atomic_load(&g_early_ms)) / 1000.0; /* positive = later than the player, negative = earlier */
    for (int i = 0; i < BL_TAPS; i++) {
        bl_tap *t = atomic_load(&g_taps[i]);
        if (!t || !t->q) continue;
        if (now - t->last_block_wall < 3.0) any_recent = YES;
        if (!t->qn) continue;
        AVPlayerItem *item = bl_item(t);
        if (!item && atomic_load(&t->had_item)) { /* that song's player item is gone: its frames are stale */
            t->qh = t->qn = 0;
            continue;
        }
        CMTimebaseRef tb = item ? item.timebase : NULL;
        double pos = tb ? CMTimeGetSeconds(CMTimebaseGetTime(tb)) : NAN;
        double rate = tb ? CMTimebaseGetRate(tb) : 0;
        if (item && !isfinite(pos)) continue; /* the player clock is not ready yet: keep the frames */
        bl_queued cand;
        BOOL got = NO;
        if (item) {
            while (t->qn && t->q[t->qh].t + extra <= pos) {
                cand = t->q[t->qh];
                t->qh = (t->qh + 1) % BL_QUEUE;
                t->qn--;
                got = YES;
            }
            if (got && cand.t + extra < pos - 0.3) got = NO; /* too old */
            if (t->qn && t->q[t->qh].t + extra > pos + 10.0) t->qh = t->qn = 0; /* left over from before a seek back */
        } else { /* no player clock (offline test): send what is there */
            for (int k = 0; k < 16 && t->qn; k++) {
                cand = t->q[t->qh];
                t->qh = (t->qh + 1) % BL_QUEUE;
                t->qn--;
                NSData *a = [NSData dataWithBytes:cand.b length:BL_PACKET];
                atomic_fetch_add(&g_sent, 1);
                g_last_sent = now;
                dispatch_async(g_net, ^{
                    bl_net_frame('A', a);
                });
            }
        }
        if (got && (!best || t->seq > best->seq)) {
            best = t;
            out = cand;
            have = YES;
            best_pos = pos;
            best_rate = rate;
        }
    }
    if (have) {
        NSData *a = [NSData dataWithBytes:out.b length:BL_PACKET];
        atomic_fetch_add(&g_sent, 1);
        g_last_sent = now;
        dispatch_async(g_net, ^{
            bl_net_frame('A', a);
        });
    }
    int playing = now - g_last_sent < 0.6;
    BOOL changed = playing != g_playing;
    g_playing = playing;
    if (playing && now - g_last_meta_check > 1.0) {
        g_last_meta_check = now;
        NSString *title = [[MPNowPlayingInfoCenter defaultCenter].nowPlayingInfo[MPMediaItemPropertyTitle] description] ?: @"";
        if (![title isEqualToString:g_last_title ?: @""]) changed = YES;
    }
    if (changed || (playing && now - g_last_state > 5.0)) bl_send_state(best_pos, best_rate);
    if (!any_recent && !playing && now - g_last_sent > 1.0) { /* paused or stopped: queued frames wait for the next callback */
        bl_timer_stop();
        double idle_since = g_last_sent;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 30 * NSEC_PER_SEC), g_worker, ^{
            if (!g_timer && g_last_sent == idle_since)
                dispatch_async(g_net, ^{
                    bl_net_close("nothing plays");
                });
        });
    }
}

static void bl_activity(void) {
    dispatch_async(g_net, ^{
        bl_net_ensure();
    });
    for (int i = 0; i < BL_TAPS; i++) {
        bl_tap *t = atomic_load(&g_taps[i]);
        if (t) bl_consume(t);
    }
    if (!g_timer && atomic_load(&g_want_audio)) {
        g_timer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, g_worker);
        dispatch_source_set_timer(g_timer, dispatch_time(DISPATCH_TIME_NOW, 0), 16 * NSEC_PER_MSEC, 4 * NSEC_PER_MSEC);
        dispatch_source_set_event_handler(g_timer, ^{
            bl_tick();
        });
        dispatch_resume(g_timer);
    }
}

/* ---------- start ---------- */
static void bl_meter_on(void) {
    Class c = NSClassFromString(@"SharedAudioSpectrumMeter");
    if (!c) return;
    SEL shared = NSSelectorFromString(@"shared");
    if (![c respondsToSelector:shared]) shared = NSSelectorFromString(@"audioSpectrumMeter");
    if (![c respondsToSelector:shared]) return;
    id meter = ((id (*)(id, SEL))objc_msgSend)((id)c, shared);
    SEL add = NSSelectorFromString(@"addConsumer");
    if (meter && [meter respondsToSelector:add]) {
        ((void (*)(id, SEL))objc_msgSend)(meter, add);
        g_meter_on = 1;
    }
}

__attribute__((constructor)) static void bl_start(void) {
    @autoreleasepool {
        if (!bl_load_config()) return; /* no config = the add-on does nothing at all */
        g_logq = dispatch_queue_create("beatlink.log", DISPATCH_QUEUE_SERIAL);
        g_worker = dispatch_queue_create("beatlink.worker", dispatch_queue_attr_make_with_qos_class(DISPATCH_QUEUE_SERIAL, QOS_CLASS_USER_INTERACTIVE, 0));
        g_net = dispatch_queue_create("beatlink.net", dispatch_queue_attr_make_with_qos_class(DISPATCH_QUEUE_SERIAL, QOS_CLASS_USER_INITIATED, 0));
        g_items = [[NSMapTable alloc] initWithKeyOptions:NSPointerFunctionsOpaqueMemory | NSPointerFunctionsOpaquePersonality
                                            valueOptions:NSPointerFunctionsWeakMemory | NSPointerFunctionsObjectPersonality
                                                capacity:8];
#if TARGET_OS_IOS
        [[NSNotificationCenter defaultCenter] addObserverForName:AVAudioSessionRouteChangeNotification
                                                          object:nil
                                                           queue:nil
                                                      usingBlock:^(NSNotification *note) {
            atomic_store(&g_route_dirty, 1);
        }];
#endif
        g_data_src = dispatch_source_create(DISPATCH_SOURCE_TYPE_DATA_ADD, 0, 0, g_worker);
        dispatch_source_set_event_handler(g_data_src, ^{
            bl_activity();
        });
        dispatch_resume(g_data_src);
        g_orig_create = (bl_create_fn)dlsym(RTLD_DEFAULT, "MTAudioProcessingTapCreate");
        g_orig_source = (bl_source_fn)dlsym(RTLD_DEFAULT, "MTAudioProcessingTapGetSourceAudio");
        if (g_orig_create && g_orig_source) {
            g_hook_source = bl_rebind((void *)g_orig_source, (void *)bl_get_source);
            g_hook_create = bl_rebind((void *)g_orig_create, (void *)bl_create);
            Method m = class_getInstanceMethod([AVPlayerItem class], @selector(setAudioMix:));
            if (m) g_orig_set_mix = (void (*)(id, SEL, AVAudioMix *))method_setImplementation(m, (IMP)bl_set_mix);
        }
        bl_log(@"started: %lu addresses, hooks create=%d source=%d", (unsigned long)g_hosts.count, g_hook_create, g_hook_source);
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, NSEC_PER_SEC / 2), dispatch_get_main_queue(), ^{
            bl_meter_on();
            bl_log(@"spectrum meter %@", g_meter_on ? @"on (the app taps every song)" : @"not found");
            dispatch_async(g_net, ^{
                bl_net_ensure(); /* one look at start: tells the PC the add-on is in (and asks for Local Network) */
            });
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 20 * NSEC_PER_SEC), g_worker, ^{
                if (!g_timer && g_last_sent == 0)
                    dispatch_async(g_net, ^{
                        bl_net_close("nothing plays yet");
                    });
            });
        });
    }
}
