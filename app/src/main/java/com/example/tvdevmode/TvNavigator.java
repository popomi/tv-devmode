package com.example.tvdevmode;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/**
 * 统一管理 Android TV / 老旧定制电视盒子的多路设置页面跳转。
 * 优先直达原生 com.android.settings（避免被长虹 EasySetting 等精简设置拦截），再回退 Android TV Settings 与通用 Action。
 */
final class TvNavigator {

    private TvNavigator() {
    }

    static String openScreenDetail(Context context, String target) {
        if ("accessibility".equals(target)) {
            return openAccessibilityDetail(context);
        } else if ("about".equals(target)) {
            return openAboutDetail(context);
        } else if ("dev".equals(target)) {
            return openDeveloperOptionsDetail(context);
        } else {
            return openSettingsDetail(context);
        }
    }

    static boolean openScreen(Context context, String target) {
        return openScreenDetail(context, target) != null;
    }

    static boolean openAccessibility(Context context) {
        return openAccessibilityDetail(context) != null;
    }

    static String openAccessibilityDetail(Context context) {
        return launchFirstAvailable(context,
                componentIntent("com.android.settings", "com.android.settings.Settings$AccessibilitySettingsActivity"),
                componentIntent("com.android.settings", "com.android.settings.AccessibilitySettings"),
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.system.AccessibilityActivity"),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.accessibility.AccessibilityActivity")
        );
    }

    static boolean openAbout(Context context) {
        return openAboutDetail(context) != null;
    }

    static String openAboutDetail(Context context) {
        BuildNumberClickService.markAboutRequested();
        return launchFirstAvailable(context,
                componentIntent("com.android.settings", "com.android.settings.Settings$DeviceInfoSettingsActivity"),
                componentIntent("com.android.settings", "com.android.settings.Settings$MyDeviceInfoActivity"),
                componentIntent("com.android.settings", "com.android.settings.DeviceInfoSettings"),
                new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.device.about.AboutActivity"),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.about.AboutActivity")
        );
    }

    static boolean openDeveloperOptions(Context context) {
        return openDeveloperOptionsDetail(context) != null;
    }

    static String openDeveloperOptionsDetail(Context context) {
        return launchFirstAvailable(context,
                componentIntent("com.android.settings", "com.android.settings.Settings$DevelopmentSettingsActivity"),
                componentIntent("com.android.settings", "com.android.settings.DevelopmentSettings"),
                new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.system.development.DevelopmentActivity")
        );
    }

    static boolean openSettings(Context context) {
        return openSettingsDetail(context) != null;
    }

    static String openSettingsDetail(Context context) {
        return launchFirstAvailable(context,
                componentIntent("com.android.settings", "com.android.settings.Settings"),
                componentIntent("com.android.tv.settings", "com.android.tv.settings.MainSettings"),
                new Intent(Settings.ACTION_SETTINGS)
        );
    }

    private static String launchFirstAvailable(Context context, Intent... intents) {
        for (Intent intent : intents) {
            if (launch(context, intent)) {
                ComponentName cn = intent.getComponent();
                return cn != null ? cn.flattenToShortString() : String.valueOf(intent.getAction());
            }
        }
        return null;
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
