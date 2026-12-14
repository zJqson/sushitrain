//
//  KeepTest: a tiny guest app to prove, on a real iPhone, what LiveContainer apps can
//  do in the background (H1-QUERYABLE 2026-12-14). It writes every 5 s a line into
//  Documents/keeptest.log, posts a notification 90 s after you leave it, and, when its
//  Info.plist says KTProbe, tries to start things from the background and logs what
//  iOS answered. KTHost / KTOtherApp name LiveContainer and the second test app.
//
#import <UIKit/UIKit.h>
#import <UserNotifications/UserNotifications.h>
#import <objc/message.h>
#import <dlfcn.h>
#import <signal.h>

static NSString *KTInfo(NSString *key) {
    id v = [NSBundle.mainBundle objectForInfoDictionaryKey:key];
    return [v isKindOfClass:NSString.class] ? v : @"";
}

static void KTNote(NSString *what) {
    static NSDateFormatter *clock;
    if (!clock) { clock = [NSDateFormatter new]; clock.dateFormat = @"HH:mm:ss"; }
    NSString *dir = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, YES).firstObject;
    NSString *path = [dir stringByAppendingPathComponent:@"keeptest.log"];
    UIApplicationState s = UIApplication.sharedApplication.applicationState;
    NSString *state = s == UIApplicationStateActive ? @"open" : (s == UIApplicationStateInactive ? @"inactive" : @"background");
    NSString *line = [NSString stringWithFormat:@"%.0f %@ %@ %@\n", NSDate.date.timeIntervalSince1970, [clock stringFromDate:NSDate.date], state, what];
    NSFileHandle *h = [NSFileHandle fileHandleForWritingAtPath:path];
    if (!h) { [NSFileManager.defaultManager createFileAtPath:path contents:nil attributes:nil]; h = [NSFileHandle fileHandleForWritingAtPath:path]; }
    [h seekToEndOfFile];
    [h writeData:[line dataUsingEncoding:NSUTF8StringEncoding]];
    [h closeFile];
    NSLog(@"KeepTest %@", line);
}

// private interfaces used only by the probes
@interface NSObject (KTPrivate)
+ (id)defaultWorkspace;
- (void)openApplicationWithBundleIdentifier:(NSString *)bundleID configuration:(id)configuration completionHandler:(void (^)(BOOL, NSError *))completion;
+ (id)extensionWithIdentifier:(NSString *)identifier error:(NSError **)error;
- (void)beginExtensionRequestWithInputItems:(NSArray *)items completion:(void (^)(NSUUID *))completion;
- (void)setRequestCancellationBlock:(void (^)(NSUUID *, NSError *))block;
@end

@interface KTApp : UIResponder <UIApplicationDelegate, UNUserNotificationCenterDelegate>
@property(nonatomic) NSTimeInterval leftAt;
@property(nonatomic) NSInteger visit;
@end

@interface KTScene : UIResponder <UIWindowSceneDelegate>
@property(nonatomic, strong) UIWindow *window;
@end

static UILabel *ktLabel;

@implementation KTScene
- (void)scene:(UIScene *)scene willConnectToSession:(UISceneSession *)session options:(UISceneConnectionOptions *)options {
    self.window = [[UIWindow alloc] initWithWindowScene:(UIWindowScene *)scene];
    UIViewController *vc = [UIViewController new];
    vc.view.backgroundColor = UIColor.systemBackgroundColor;
    ktLabel = [[UILabel alloc] initWithFrame:CGRectInset(UIScreen.mainScreen.bounds, 24, 120)];
    ktLabel.numberOfLines = 0;
    ktLabel.textAlignment = NSTextAlignmentCenter;
    ktLabel.font = [UIFont systemFontOfSize:24];
    ktLabel.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;
    ktLabel.text = [NSString stringWithFormat:@"%@\n(test app)", KTInfo(@"CFBundleDisplayName")];
    [vc.view addSubview:ktLabel];
    self.window.rootViewController = vc;
    [self.window makeKeyAndVisible];
}
@end

@implementation KTApp

- (BOOL)application:(UIApplication *)application didFinishLaunchingWithOptions:(NSDictionary *)options {
    KTNote(@"launched");
    UNUserNotificationCenter *center = UNUserNotificationCenter.currentNotificationCenter;
    center.delegate = self;
    [center requestAuthorizationWithOptions:UNAuthorizationOptionAlert | UNAuthorizationOptionSound completionHandler:^(BOOL granted, NSError *error) {
        dispatch_async(dispatch_get_main_queue(), ^{ KTNote([NSString stringWithFormat:@"notifications allowed=%d %@", granted, error.localizedDescription ?: @""]); });
        if (granted) [self post:@"Test message" body:@"sent while the app is open" after:3];
    }];
    [NSTimer scheduledTimerWithTimeInterval:5 repeats:YES block:^(NSTimer *t) { KTNote(@"tick"); }];
    NSNotificationCenter *nc = NSNotificationCenter.defaultCenter;
    [nc addObserverForName:UIApplicationDidEnterBackgroundNotification object:nil queue:NSOperationQueue.mainQueue usingBlock:^(NSNotification *n) { [self leftTheScreen]; }];
    [nc addObserverForName:UIApplicationWillEnterForegroundNotification object:nil queue:NSOperationQueue.mainQueue usingBlock:^(NSNotification *n) { self.visit += 1; KTNote(@"back on screen"); }];
    return YES;
}

- (UISceneConfiguration *)application:(UIApplication *)application configurationForConnectingSceneSession:(UISceneSession *)session options:(UISceneConnectionOptions *)options {
    UISceneConfiguration *c = [[UISceneConfiguration alloc] initWithName:@"Default" sessionRole:session.role];
    c.delegateClass = KTScene.class;
    return c;
}

- (void)userNotificationCenter:(UNUserNotificationCenter *)center willPresentNotification:(UNNotification *)notification withCompletionHandler:(void (^)(UNNotificationPresentationOptions))completionHandler {
    completionHandler(UNNotificationPresentationOptionBanner | UNNotificationPresentationOptionList | UNNotificationPresentationOptionSound);
}

- (void)post:(NSString *)title body:(NSString *)body after:(NSTimeInterval)seconds {
    UNMutableNotificationContent *content = [UNMutableNotificationContent new];
    content.title = title;
    content.body = body;
    content.sound = UNNotificationSound.defaultSound;
    UNNotificationTrigger *trigger = seconds > 0 ? [UNTimeIntervalNotificationTrigger triggerWithTimeInterval:seconds repeats:NO] : nil;
    UNNotificationRequest *request = [UNNotificationRequest requestWithIdentifier:NSUUID.UUID.UUIDString content:content trigger:trigger];
    [UNUserNotificationCenter.currentNotificationCenter addNotificationRequest:request withCompletionHandler:^(NSError *error) {
        dispatch_async(dispatch_get_main_queue(), ^{ KTNote([NSString stringWithFormat:@"asked for notification '%@' %@", title, error.localizedDescription ?: @""]); });
    }];
}

- (void)logDelivered {
    [UNUserNotificationCenter.currentNotificationCenter getDeliveredNotificationsWithCompletionHandler:^(NSArray<UNNotification *> *list) {
        dispatch_async(dispatch_get_main_queue(), ^{
            KTNote([NSString stringWithFormat:@"delivered now: %lu", (unsigned long)list.count]);
            for (UNNotification *n in list) {
                KTNote([NSString stringWithFormat:@"delivered title='%@' body='%@'", n.request.content.title, n.request.content.body]);
            }
        });
    }];
}

- (void)after:(double)seconds visit:(NSInteger)visit run:(void (^)(void))block {
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(seconds * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        if (self.visit != visit) return; // came back to the screen in between
        KTNote([NSString stringWithFormat:@"step at +%.0f s (ran %.0f s after leaving)", seconds, NSDate.date.timeIntervalSince1970 - self.leftAt]);
        block();
    });
}

- (void)leftTheScreen {
    self.leftAt = NSDate.date.timeIntervalSince1970;
    NSInteger visit = self.visit;
    KTNote(@"left the screen");
    [self after:90 visit:visit run:^{ [self post:@"Still running" body:@"90 s after you left the app" after:0]; }];
    [self after:95 visit:visit run:^{ [self logDelivered]; }];
    // Documents/probe.txt = "visible 20" or "silent 20": start the other test app from the background
    NSString *dir = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, YES).firstObject;
    NSString *plan = [NSString stringWithContentsOfFile:[dir stringByAppendingPathComponent:@"probe.txt"] encoding:NSUTF8StringEncoding error:nil];
    NSArray<NSString *> *words = [[plan stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceAndNewlineCharacterSet] componentsSeparatedByString:@" "];
    if (words.count == 2 && ([words[0] isEqualToString:@"visible"] || [words[0] isEqualToString:@"silent"])) {
        BOOL silent = [words[0] isEqualToString:@"silent"];
        [self after:words[1].doubleValue visit:visit run:^{ [self switchToOtherApp:silent]; }];
        return;
    }
    if (![KTInfo(@"KTProbe") isEqualToString:@"yes"]) return;
    [self after:100 visit:visit run:^{ [self startOtherAppFromBackground]; }];
    [self after:160 visit:visit run:^{ [self openHostFromBackground]; }];
}

// the way LiveContainer starts an app in its helper process (multitask)
- (void)startOtherAppFromBackground {
    NSString *host = KTInfo(@"KTHost"), *other = KTInfo(@"KTOtherApp");
    NSString *home = NSHomeDirectory(); // <LiveContainer>/Documents/Data/Application/<id>
    for (int i = 0; i < 4; i++) home = home.stringByDeletingLastPathComponent;
    NSString *docs = [home stringByAppendingPathComponent:@"Documents"];
    NSString *appPath = [docs stringByAppendingPathComponent:[@"Applications" stringByAppendingPathComponent:[other stringByAppendingString:@".app"]]];
    NSString *container = [NSDictionary dictionaryWithContentsOfFile:[appPath stringByAppendingPathComponent:@"LCAppInfo.plist"]][@"LCDataUUID"];
    if (!container) { KTNote(@"probe start-other: the other test app has no data folder yet"); return; }
    NSString *dataPath = [docs stringByAppendingPathComponent:[@"Data/Application" stringByAppendingPathComponent:container]];
    NSMutableArray *bookmarks = [NSMutableArray array];
    for (NSString *p in @[appPath, dataPath, [docs stringByAppendingPathComponent:@"Tweaks"]]) {
        NSData *b = [[NSURL fileURLWithPath:p] bookmarkDataWithOptions:(NSURLBookmarkCreationOptions)(1 << 11) includingResourceValuesForKeys:nil relativeToURL:nil error:nil];
        if (b) [bookmarks addObject:b];
    }
    NSError *error = nil;
    id ext = [NSClassFromString(@"NSExtension") extensionWithIdentifier:[host stringByAppendingString:@".LiveProcess"] error:&error];
    if (!ext) { KTNote([NSString stringWithFormat:@"probe start-other: no helper process: %@", error.localizedDescription]); return; }
    NSMutableDictionary *request = [@{@"hostUrlScheme": @"livecontainer", @"selected": [other stringByAppendingString:@".app"],
                                      @"selectedContainer": container, @"bookmarks": bookmarks, @"lcHomePath": home} mutableCopy];
    Class shared = NSClassFromString(@"LCSharedUtils");
    id password = shared ? ((id (*)(id, SEL))objc_msgSend)(shared, NSSelectorFromString(@"certificatePassword")) : nil;
    if (password) request[@"certificatePassword"] = password; // what LiveContainer's own multitask sends
    NSExtensionItem *item = [NSExtensionItem new];
    item.userInfo = request;
    [ext setRequestCancellationBlock:^(NSUUID *u, NSError *e) {
        dispatch_async(dispatch_get_main_queue(), ^{ KTNote([NSString stringWithFormat:@"probe start-other: cancelled: %@", e.localizedDescription]); });
    }];
    [ext beginExtensionRequestWithInputItems:@[item] completion:^(NSUUID *identifier) {
        dispatch_async(dispatch_get_main_queue(), ^{ KTNote([NSString stringWithFormat:@"probe start-other: helper process %@", identifier ? @"started" : @"refused"]); });
    }];
    static id keep;
    keep = ext;
}

// start the other test app from the background: LiveContainer's own way (visible), or the same request
// with iOS's "activate suspended" option, which would start it without taking the screen (silent)
- (void)switchToOtherApp:(BOOL)silent {
    NSString *other = [KTInfo(@"KTOtherApp") stringByAppendingString:@".app"];
    if (!silent) {
        KTNote(@"probe switch: asking LiveContainer to start the other app");
        NSURL *url = [NSURL URLWithString:[@"livecontainer://livecontainer-launch?bundle-name=" stringByAppendingString:other]];
        BOOL asked = ((BOOL (*)(id, SEL, NSURL *))objc_msgSend)(NSClassFromString(@"LCSharedUtils"), NSSelectorFromString(@"launchToGuestAppWithURL:"), url);
        KTNote([NSString stringWithFormat:@"probe switch: asked=%d", asked]);
        return;
    }
    KTNote(@"probe switch: asking iOS to start LiveContainer with the other app, staying in the background");
    NSUserDefaults *lc = ((id (*)(id, SEL))objc_msgSend)(NSUserDefaults.class, NSSelectorFromString(@"lcUserDefaults"));
    [lc setObject:other forKey:@"selected"];
    [lc synchronize];
    NSString *__unsafe_unretained *symbol = (NSString *__unsafe_unretained *)dlsym(RTLD_DEFAULT, "FBSOpenApplicationOptionKeyActivateSuspended");
    id config = [NSClassFromString(@"_LSOpenConfiguration") new];
    [config setValue:@{(symbol ? *symbol : @"__ActivateSuspended"): @YES} forKey:@"frontBoardOptions"];
    id workspace = [NSClassFromString(@"LSApplicationWorkspace") defaultWorkspace];
    [workspace openApplicationWithBundleIdentifier:KTInfo(@"KTHost") configuration:config completionHandler:^(BOOL ok, NSError *error) {
        dispatch_async(dispatch_get_main_queue(), ^{
            KTNote([NSString stringWithFormat:@"probe switch: silent start %@ %@", ok ? @"allowed, ending this process" : @"refused", error.localizedDescription ?: @""]);
            if (ok) raise(SIGKILL); // as LiveContainer does, so iOS starts it fresh with the chosen app
            [lc removeObjectForKey:@"selected"];
        });
    }];
}

// the way LiveContainer switches apps: ask iOS to open itself (it then restarts into the new app)
- (void)openHostFromBackground {
    id workspace = [NSClassFromString(@"LSApplicationWorkspace") defaultWorkspace];
    id config = [NSClassFromString(@"_LSOpenConfiguration") new];
    [workspace openApplicationWithBundleIdentifier:KTInfo(@"KTHost") configuration:config completionHandler:^(BOOL ok, NSError *error) {
        dispatch_async(dispatch_get_main_queue(), ^{ KTNote([NSString stringWithFormat:@"probe open-host from background: %@ %@", ok ? @"allowed" : @"refused", error.localizedDescription ?: @""]); });
    }];
}
@end

int main(int argc, char *argv[]) {
    @autoreleasepool {
        return UIApplicationMain(argc, argv, nil, NSStringFromClass(KTApp.class));
    }
}
