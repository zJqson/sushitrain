//
//  Notification.m
//  LiveContainer
//
//  Created by s s on 2025/7/21.
//
//  Jason's build (2026-12-14): a guest app's local notifications go through
//  LiveContainer (on unless switched off per app) and carry the guest app's name,
//  so the index's notifications show which app they came from.
//

#import "UserNotifications/UserNotifications.h"
#import "../LiveContainer/utils.h"
@interface UNUserNotificationCenter(private)
@property (nonatomic, copy) NSString *bundleIdentifier;
@end

static NSString *LCGuestAppName(void) {
    // inside a guest process the main bundle is the guest app
    for (NSString *key in @[@"CFBundleDisplayName", @"CFBundleName"]) {
        NSString *name = [NSBundle.mainBundle objectForInfoDictionaryKey:key];
        if ([name isKindOfClass:NSString.class] && name.length > 0) return name;
    }
    return NSUserDefaults.lcGuestAppId;
}

static UNNotificationRequest *LCLabelledRequest(UNNotificationRequest *request) {
    NSString *name = LCGuestAppName();
    NSString *title = request.content.title;
    if (name.length == 0) return request;
    if (title.length > 0 && [title rangeOfString:name options:NSCaseInsensitiveSearch].location != NSNotFound) return request;
    UNMutableNotificationContent *content = [request.content mutableCopy];
    content.title = title.length > 0 ? [NSString stringWithFormat:@"%@ • %@", name, title] : name;
    return [UNNotificationRequest requestWithIdentifier:request.identifier content:content trigger:request.trigger];
}

@implementation UNUserNotificationCenter (LCAppLabel)
- (void)lc_addNotificationRequest:(UNNotificationRequest *)request withCompletionHandler:(void (^)(NSError *))completionHandler {
    // after the exchange below this calls the system's own method
    [self lc_addNotificationRequest:LCLabelledRequest(request) withCompletionHandler:completionHandler];
}
@end

__attribute__((constructor))
static void UNHooksInit(void) {
    if(!NSUserDefaults.lcGuestAppId) return;
    NSNumber *fix = NSUserDefaults.guestAppInfo[@"fixLocalNotification"];
    if(fix == nil || fix.boolValue || NSUserDefaults.isSideStore) {
        [UNUserNotificationCenter.currentNotificationCenter setBundleIdentifier:[NSUserDefaults.lcMainBundle bundleIdentifier]];
        swizzle(UNUserNotificationCenter.class,
                @selector(addNotificationRequest:withCompletionHandler:),
                @selector(lc_addNotificationRequest:withCompletionHandler:));
    }
}
