// test_host.m - runs inside the iOS simulator on the build machine: does what Metrolist does with its tap (an audio tap that calls
// MTAudioProcessingTapGetSourceAudio with no time range), with BeatLink.dylib loaded, against the pretend PC (ci/fake_pc.py).
// Part A: AVAssetReader (offline, no player clock). Part B: a real AVPlayer (frames must arrive when the player reaches the kick).
#import <AVFoundation/AVFoundation.h>
#import <Foundation/Foundation.h>
#import <MediaToolbox/MediaToolbox.h>

static int g_meter_calls;
@interface SharedAudioSpectrumMeter : NSObject
@end
@implementation SharedAudioSpectrumMeter
+ (instancetype)shared {
    static SharedAudioSpectrumMeter *one;
    if (!one) one = [SharedAudioSpectrumMeter new];
    return one;
}
- (void)addConsumer {
    g_meter_calls++;
}
@end

static void tap_init(MTAudioProcessingTapRef tap, void *info, void **storage) { *storage = info; }
static void tap_finalize(MTAudioProcessingTapRef tap) {}
static void tap_prepare(MTAudioProcessingTapRef tap, CMItemCount max, const AudioStreamBasicDescription *f) {}
static void tap_unprepare(MTAudioProcessingTapRef tap) {}
static long g_frames_seen;
static void tap_process(MTAudioProcessingTapRef tap, CMItemCount n, MTAudioProcessingTapFlags flags, AudioBufferList *abl, CMItemCount *out,
                        MTAudioProcessingTapFlags *fout) {
    MTAudioProcessingTapGetSourceAudio(tap, n, abl, fout, NULL, out);
    g_frames_seen += *out;
}

static AVMutableAudioMix *make_mix(AVAssetTrack *track) {
    MTAudioProcessingTapCallbacks cb = {0};
    cb.version = kMTAudioProcessingTapCallbacksVersion_0;
    cb.clientInfo = (void *)0x1234;
    cb.init = tap_init;
    cb.finalize = tap_finalize;
    cb.prepare = tap_prepare;
    cb.unprepare = tap_unprepare;
    cb.process = tap_process;
    MTAudioProcessingTapRef tap = NULL;
    OSStatus s = MTAudioProcessingTapCreate(kCFAllocatorDefault, &cb, kMTAudioProcessingTapCreationFlag_PreEffects, &tap);
    if (s != noErr || !tap) {
        printf("tap create failed %d\n", (int)s);
        return nil;
    }
    AVMutableAudioMixInputParameters *p = [AVMutableAudioMixInputParameters audioMixInputParametersWithTrack:track];
    p.audioTapProcessor = tap;
    AVMutableAudioMix *mix = [AVMutableAudioMix audioMix];
    mix.inputParameters = @[ p ];
    CFRelease(tap);
    return mix;
}

static void spin(double seconds) {
    [[NSRunLoop mainRunLoop] runUntilDate:[NSDate dateWithTimeIntervalSinceNow:seconds]];
}

/* 8 s: a kick (60 Hz burst) every 0.5 s starting at 0.25 s + a soft 1 kHz tone */
static NSURL *write_wav(NSString *dir) {
    int rate = 44100, seconds = 8, ch = 2;
    NSMutableData *pcm = [NSMutableData dataWithLength:(NSUInteger)(rate * seconds * ch * 2)];
    int16_t *d = pcm.mutableBytes;
    for (int i = 0; i < rate * seconds; i++) {
        double t = (double)i / rate, since = fmod(t - 0.25 + 0.5, 0.5);
        double kick = t >= 0.25 ? 0.8 * exp(-since * 18.0) * sin(2 * M_PI * 60.0 * since) : 0;
        double v = kick + 0.04 * sin(2 * M_PI * 1000.0 * t);
        int16_t s = (int16_t)(fmax(-1, fmin(1, v)) * 30000);
        d[i * 2] = s;
        d[i * 2 + 1] = s;
    }
    uint32_t data = (uint32_t)pcm.length, riff = 36 + data, sr = rate, br = rate * ch * 2, fmtlen = 16;
    uint16_t one = 1, channels = ch, align = ch * 2, bits = 16;
    NSMutableData *w = [NSMutableData data];
    [w appendBytes:"RIFF" length:4]; [w appendBytes:&riff length:4]; [w appendBytes:"WAVEfmt " length:8]; [w appendBytes:&fmtlen length:4];
    [w appendBytes:&one length:2]; [w appendBytes:&channels length:2]; [w appendBytes:&sr length:4]; [w appendBytes:&br length:4];
    [w appendBytes:&align length:2]; [w appendBytes:&bits length:2]; [w appendBytes:"data" length:4]; [w appendBytes:&data length:4];
    [w appendData:pcm];
    NSString *path = [dir stringByAppendingPathComponent:@"kick.wav"];
    [w writeToFile:path atomically:YES];
    return [NSURL fileURLWithPath:path];
}

static void part_reader(NSURL *url) {
    AVURLAsset *asset = [AVURLAsset URLAssetWithURL:url options:nil];
    AVAssetTrack *track = [asset tracksWithMediaType:AVMediaTypeAudio].firstObject;
    NSError *e = nil;
    AVAssetReader *reader = [AVAssetReader assetReaderWithAsset:asset error:&e];
    AVAssetReaderAudioMixOutput *out = [AVAssetReaderAudioMixOutput
        assetReaderAudioMixOutputWithAudioTracks:@[ track ]
                                   audioSettings:@{AVFormatIDKey : @(kAudioFormatLinearPCM), AVLinearPCMBitDepthKey : @32,
                                                   AVLinearPCMIsFloatKey : @YES, AVLinearPCMIsNonInterleaved : @NO}];
    out.audioMix = make_mix(track);
    [reader addOutput:out];
    [reader startReading];
    CMSampleBufferRef b;
    int buffers = 0;
    while ((b = [out copyNextSampleBuffer])) {
        buffers++;
        CFRelease(b);
        spin(0.03);
    }
    printf("reader: %d buffers, status %ld, tap frames %ld\n", buffers, (long)reader.status, g_frames_seen);
}

static void part_player(NSURL *url, NSString *dir) {
    AVPlayerItem *item = [AVPlayerItem playerItemWithURL:url];
    AVURLAsset *asset = (AVURLAsset *)item.asset;
    AVAssetTrack *track = [asset tracksWithMediaType:AVMediaTypeAudio].firstObject;
    item.audioMix = make_mix(track);
    AVPlayer *player = [AVPlayer playerWithPlayerItem:item];
    player.automaticallyWaitsToMinimizeStalling = NO;
    NSError *e = nil;
    [[AVAudioSession sharedInstance] setCategory:AVAudioSessionCategoryPlayback error:&e];
    [[AVAudioSession sharedInstance] setActive:YES error:&e];
    long before = g_frames_seen;
    [player play];
    NSMutableString *timeline = [NSMutableString string];
    for (int i = 0; i < 90; i++) {
        spin(0.1);
        [timeline appendFormat:@"%.4f %.4f %.2f\n", [NSDate date].timeIntervalSince1970, CMTimeGetSeconds(player.currentTime), player.rate];
    }
    printf("player: rate %.1f time %.2f tap frames %ld status %ld err %s\n", player.rate, CMTimeGetSeconds(player.currentTime),
           g_frames_seen - before, (long)item.status, item.error ? item.error.localizedDescription.UTF8String : "-");
    [timeline writeToFile:[dir stringByAppendingPathComponent:@"timeline.txt"] atomically:YES encoding:NSUTF8StringEncoding error:nil];
    [player pause];
}

int main(int argc, const char **argv) {
    @autoreleasepool {
        NSString *dir = argc > 1 ? [NSString stringWithUTF8String:argv[1]] : NSTemporaryDirectory();
        NSURL *url = write_wav(dir);
        spin(3.0); /* the add-on's start block: meter on + first connection */
        printf("meter calls %d\n", g_meter_calls);
        [[NSString stringWithFormat:@"reader %.4f\n", [NSDate date].timeIntervalSince1970]
            writeToFile:[dir stringByAppendingPathComponent:@"marks.txt"] atomically:YES encoding:NSUTF8StringEncoding error:nil];
        part_reader(url);
        spin(2.0);
        NSFileHandle *h = [NSFileHandle fileHandleForWritingAtPath:[dir stringByAppendingPathComponent:@"marks.txt"]];
        [h seekToEndOfFile];
        [h writeData:[[NSString stringWithFormat:@"player %.4f\n", [NSDate date].timeIntervalSince1970] dataUsingEncoding:NSUTF8StringEncoding]];
        [h closeFile];
        part_player(url, dir);
        spin(3.0);
        printf("done\n");
    }
    return 0;
}
