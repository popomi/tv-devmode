package com.example.tvdevmode;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/**
 * 统一管理 Android TV / 老旧定制电视盒子的多路设置页面跳转。
 */
final class TvNavigator {

    private TvNavigator() {
    }

    static boolean openScreen(Context context, String target) {
        if ("accessibility".equals(target)) {
            return openAccessibility(context);
        } else if ("about".equals(target)) {
            return openAbout(context);
        } else if ("dev".equals(target)) {
            return openDeveloperOptions(context);
        } else {
            return openSettings(context);
        }
    }

    static boolean openAccessibility(Context context) {
        return launchFirstAvailable(context,
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.system.AccessibilityActivity"),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.accessibility.AccessibilityActivity"),
                componentIntent("com.android.settings", "com.android.settings.Settings$AccessibilitySettingsActivity"),
                componentIntent("com.android.settings", "com.android.settings.AccessibilitySettings")
        );
    }

    static boolean openAbout(Context context) {
        BuildNumberClickService.markAboutRequested();
        return launchFirstAvailable(context,
                new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.device.about.AboutActivity"),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.about.AboutActivity"),
                componentIntent("com.android.settings", "com.android.settings.Settings$DeviceInfoSettingsActivity"),
                componentIntent("com.android.settings", "com.android.settings.Settings$MyDeviceInfoActivity"),
                componentIntent("com.android.settings", "com.android.settings.DeviceInfoSettings")
        );
    }

    static boolean openDeveloperOptions(Context context) {
        return launchFirstAvailable(context,
                new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.system.development.DevelopmentActivity"),
                componentIntent("com.android.settings", "com.android.settings.Settings$DevelopmentSettingsActivity"),
                componentIntent("com.android.settings", "com.android.settings.DevelopmentSettings")
        );
    }

    static boolean openSettings(Context context) {
        return launchFirstAvailable(context,
                new Intent(Settings.ACTION_SETTINGS),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.MainSettings"),
                componentIntent("com.android.settings", "com.android.settings.Settings")
        );
    }

    private static boolean launchFirstAvailable(Context context, Intent... intents) {
        for (Intent intent : intents) {
            if (launch(context, intent)) {
                return true;
            }
        }
        return false;
    }

    private static Intent componentIntent(String pkg, String cls) {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(pkg, cls));
        return intent;
    }

    private static boolean launch(Context context, Intent intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
