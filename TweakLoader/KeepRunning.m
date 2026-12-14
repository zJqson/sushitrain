//
//  KeepRunning.m
//  LiveContainer
//
//  Jason's build (2026-12-14): the per-app switch "Keep running in background".
//  While the guest app is in the background it plays silent sound, mixed with any
//  other audio, so iOS keeps the app running (LiveContainer already declares the
//  "audio" background mode). Nothing happens when the switch is off.
//  It ends when LiveContainer is swiped away, when another app is opened in it, when
//  the phone restarts, and possibly when a phone call or alarm takes the sound.
//  Meant for apps that do not play sound of their own (those stay alive anyway).
//

#import <AVFoundation/AVFoundation.h>
#import <UIKit/UIKit.h>
#import "../LiveContainer/utils.h"

static AVAudioPlayer *lcSilentPlayer;
static BOOL lcBackgrounded;
static AVAudioSessionCategory lcAppCategory;
static AVAudioSessionMode lcAppMode;
static AVAudioSessionCategoryOptions lcAppOptions;

// One second of 8 kHz, 16-bit mono silence as a WAV file kept in memory.
static NSData *LCSilentWav(void) {
    const uint32_t rate = 8000, bytes = rate * 2;
    NSMutableData *wav = [NSMutableData dataWithLength:44 + bytes];
    uint8_t *p = wav.mutableBytes;
    uint32_t riffSize = 36 + bytes, fmtSize = 16, byteRate = rate * 2;
    uint16_t pcm = 1, channels = 1, blockAlign = 2, bits = 16;
    memcpy(p, "RIFF", 4);
    memcpy(p + 4, &riffSize, 4);
    memcpy(p + 8, "WAVEfmt ", 8);
    memcpy(p + 16, &fmtSize, 4);
    memcpy(p + 20, &pcm, 2);
    memcpy(p + 22, &channels, 2);
    memcpy(p + 24, &rate, 4);
    memcpy(p + 28, &byteRate, 4);
    memcpy(p + 32, &blockAlign, 2);
    memcpy(p + 34, &bits, 2);
    memcpy(p + 36, "data", 4);
    memcpy(p + 40, &bytes, 4);
    return wav;
}

static void LCPlaySilence(void) {
    AVAudioSession *session = AVAudioSession.sharedInstance;
    if (!lcAppCategory) {
        lcAppCategory = session.category;
        lcAppMode = session.mode;
        lcAppOptions = session.categoryOptions;
    }
    NSError *error = nil;
    if ([session setCategory:AVAudioSessionCategoryPlayback mode:AVAudioSessionModeDefault options:AVAudioSessionCategoryOptionMixWithOthers error:&error]) {
        [session setActive:YES error:&error];
    }
    if (!lcSilentPlayer && !error) {
        lcSilentPlayer = [[AVAudioPlayer alloc] initWithData:LCSilentWav() error:&error];
        lcSilentPlayer.numberOfLoops = -1;
    }
    BOOL playing = !error && [lcSilentPlayer play];
    NSLog(@"[LC] keep running: %@ %@", playing ? @"silent sound playing" : @"could not start the silent sound", error.localizedDescription ?: @"");
}

static void LCStopSilence(void) {
    if (!lcAppCategory) return;
    [lcSilentPlayer stop];
    AVAudioSession *session = AVAudioSession.sharedInstance;
    // an app that does not play media gets its audio settings back without stopping other apps' music
    if (![lcAppCategory isEqualToString:AVAudioSessionCategoryPlayback] && ![lcAppCategory isEqualToString:AVAudioSessionCategoryPlayAndRecord]) {
        [session setActive:NO withOptions:AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation error:nil];
    }
    [session setCategory:lcAppCategory mode:lcAppMode options:lcAppOptions error:nil];
    lcAppCategory = nil;
}

__attribute__((constructor))
static void LCKeepRunningInit(void) {
    if (!NSUserDefaults.lcGuestAppId || ![NSUserDefaults.guestAppInfo[@"keepRunningInBackground"] boolValue]) return;
    NSNotificationCenter *center = NSNotificationCenter.defaultCenter;
    NSOperationQueue *main = NSOperationQueue.mainQueue;
    [center addObserverForName:UIApplicationDidEnterBackgroundNotification object:nil queue:main usingBlock:^(NSNotification *note) {
        lcBackgrounded = YES;
        UIApplication *app = note.object;
        UIBackgroundTaskIdentifier task = [app beginBackgroundTaskWithExpirationHandler:nil];
        // after the app's own background code, which may change the audio settings
        dispatch_async(dispatch_get_main_queue(), ^{
            if (lcBackgrounded) LCPlaySilence();
            [app endBackgroundTask:task];
        });
    }];
    // started in the background (nobody opened it): there is no "left the screen" event then
    [center addObserverForName:UIApplicationDidFinishLaunchingNotification object:nil queue:main usingBlock:^(NSNotification *note) {
        UIApplication *app = note.object;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 2 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
            if (app.applicationState != UIApplicationStateBackground) return;
            lcBackgrounded = YES;
            LCPlaySilence();
        });
    }];
    [center addObserverForName:UIApplicationWillEnterForegroundNotification object:nil queue:main usingBlock:^(NSNotification *note) {
        lcBackgrounded = NO;
        LCStopSilence();
    }];
    [center addObserverForName:AVAudioSessionInterruptionNotification object:nil queue:main usingBlock:^(NSNotification *note) {
        NSUInteger type = [note.userInfo[AVAudioSessionInterruptionTypeKey] unsignedIntegerValue];
        NSLog(@"[LC] keep running: sound interruption %@", type == AVAudioSessionInterruptionTypeBegan ? @"began" : @"ended");
        if (type == AVAudioSessionInterruptionTypeEnded && lcBackgrounded) LCPlaySilence();
    }];
    [center addObserverForName:AVAudioSessionMediaServicesWereResetNotification object:nil queue:main usingBlock:^(NSNotification *note) {
        lcSilentPlayer = nil;
        if (lcBackgrounded) LCPlaySilence();
    }];
}
