package com.example.tvdevmode;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.annotation.TargetApi;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityManager;

import java.util.List;

/**
 * 兼容 Android 4.1 (API 16) 至 Android 14+ (API 34) 的系统状态检测工具。
 */
final class DevModeCompat {

    private DevModeCompat() {
    }

    static boolean isDevelopmentEnabled(Context context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
                return Api17Helper.getGlobalInt(context, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
            }
            return Settings.Secure.getInt(context.getContentResolver(),
                    "development_settings_enabled", 0) == 1;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isAdbEnabled(Context context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
                return Api17Helper.getGlobalInt(context, Settings.Global.ADB_ENABLED, 0) == 1;
            }
            return Settings.Secure.getInt(context.getContentResolver(), "adb_enabled", 0) == 1;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isAccessibilityServiceEnabled(Context context, Class<?> serviceClass) {
        String pkg = context.getPackageName();
        String cls = serviceClass.getName();
        try {
            AccessibilityManager am = (AccessibilityManager)
                    context.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am != null) {
                List<AccessibilityServiceInfo> list =
                        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
                if (list != null) {
                    for (AccessibilityServiceInfo info : list) {
                        if (info.getResolveInfo() != null && info.getResolveInfo().serviceInfo != null) {
                            String spkg = info.getResolveInfo().serviceInfo.packageName;
                            String scls = info.getResolveInfo().serviceInfo.name;
                            if (pkg.equals(spkg) && cls.equals(scls)) {
                                return true;
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }

        try {
            String enabled = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (!TextUtils.isEmpty(enabled)) {
                String full = new ComponentName(pkg, cls).flattenToString();
                String shortName = new ComponentName(pkg, cls).flattenToShortString();
                TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
                splitter.setString(enabled);
                while (splitter.hasNext()) {
                    String item = splitter.next();
                    if (full.equalsIgnoreCase(item) || shortName.equalsIgnoreCase(item)) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    @TargetApi(Build.VERSION_CODES.JELLY_BEAN_MR1)
    private static final class Api17Helper {
        static int getGlobalInt(Context context, String key, int defVal) {
            return Settings.Global.getInt(context.getContentResolver(), key, defVal);
        }
    }
}
