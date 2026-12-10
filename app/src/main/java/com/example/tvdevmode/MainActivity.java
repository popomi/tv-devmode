package com.example.tvdevmode;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.TextView;

public class MainActivity extends Activity {

    private TextView status;
    private TextView stateSummary;
    private Button btnAccessibility;
    private Button btnAbout;
    private Button btnDev;
    private Button btnSettings;
    private boolean hasUserAction = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        status = findViewById(R.id.status);
        stateSummary = findViewById(R.id.state_summary);
        btnAccessibility = findViewById(R.id.btn_open_accessibility);
        btnAbout = findViewById(R.id.btn_open_about);
        btnDev = findViewById(R.id.btn_open_dev);
        btnSettings = findViewById(R.id.btn_open_settings);

        // 1. 无障碍设置：开启“自动点击版本号”服务
        btnAccessibility.setOnClickListener(v -> {
            hasUserAction = true;
            boolean ok = launchFirstAvailable(
                    new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                    componentIntent("com.android.tv.settings", "com.android.tv.settings.system.AccessibilityActivity"),
                    componentIntent("com.android.tv.settings", "com.android.tv.settings.accessibility.AccessibilityActivity"),
                    componentIntent("com.android.settings", "com.android.settings.Settings$AccessibilitySettingsActivity"),
                    componentIntent("com.android.settings", "com.android.settings.AccessibilitySettings")
            );
            status.setText(ok ? R.string.status_acc_hint : R.string.status_acc_fallback_hint);
        });

        // 2. 关于设备页：版本号/Build number 在此页面中
        btnAbout.setOnClickListener(v -> {
            hasUserAction = true;
            BuildNumberClickService.markAboutRequested();
            boolean ok = launchFirstAvailable(
                    new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
                    componentIntent("com.android.tv.settings", "com.android.tv.settings.device.about.AboutActivity"),
                    componentIntent("com.android.tv.settings", "com.android.tv.settings.about.AboutActivity"),
                    componentIntent("com.android.settings", "com.android.settings.Settings$DeviceInfoSettingsActivity"),
                    componentIntent("com.android.settings", "com.android.settings.Settings$MyDeviceInfoActivity"),
                    componentIntent("com.android.settings", "com.android.settings.DeviceInfoSettings")
            );
            status.setText(ok ? R.string.status_about_opened : R.string.status_failed);
        });

        // 3. 开发者选项：开启后可直接由此进入（防止部分电视系统隐藏入口）
        btnDev.setOnClickListener(v -> {
            hasUserAction = true;
            boolean ok = launchFirstAvailable(
                    new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
                    componentIntent("com.android.tv.settings", "com.android.tv.settings.system.development.DevelopmentActivity"),
                    componentIntent("com.android.settings", "com.android.settings.Settings$DevelopmentSettingsActivity"),
                    componentIntent("com.android.settings", "com.android.settings.DevelopmentSettings")
            );
            status.setText(ok ? R.string.status_dev_opened : R.string.status_dev_not_ready);
        });

        // 4. 系统设置首页
        btnSettings.setOnClickListener(v -> {
            hasUserAction = true;
            boolean ok = launchFirstAvailable(
                    new Intent(Settings.ACTION_SETTINGS),
                    componentIntent("com.android.tv.settings", "com.android.tv.settings.MainSettings"),
                    componentIntent("com.android.settings", "com.android.settings.Settings")
            );
            status.setText(ok ? R.string.status_settings_opened : R.string.status_failed);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStateUi();
    }

    private void refreshStateUi() {
        boolean accOn = DevModeCompat.isAccessibilityServiceEnabled(this, BuildNumberClickService.class);
        boolean devOn = DevModeCompat.isDevelopmentEnabled(this);
        String accText = getString(accOn ? R.string.state_on : R.string.state_off);
        String devText = getString(devOn ? R.string.state_on : R.string.state_off);
        stateSummary.setText(getString(R.string.state_summary_fmt, accText, devText));

        if (!hasUserAction) {
            if (devOn) {
                btnDev.requestFocus();
                status.setText(R.string.dev_already_enabled);
            } else if (accOn) {
                btnAbout.requestFocus();
                status.setText(R.string.status_idle);
            } else {
                btnAccessibility.requestFocus();
                status.setText(R.string.status_idle);
            }
        }
    }

    private boolean launchFirstAvailable(Intent... intents) {
        for (Intent intent : intents) {
            if (launch(intent)) {
                return true;
            }
        }
        return false;
    }

    private Intent componentIntent(String pkg, String cls) {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(pkg, cls));
        return intent;
    }

    private boolean launch(Intent intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
