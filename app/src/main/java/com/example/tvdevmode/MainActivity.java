package com.example.tvdevmode;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.TextView;

public class MainActivity extends Activity {

    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        status = findViewById(R.id.status);

        // 关于设备页：版本号/Build number 就在这个页面里
        findViewById(R.id.btn_open_about).setOnClickListener(v -> {
            boolean ok = launch(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
            if (!ok) {
                ok = launchComponent("com.android.settings",
                        "com.android.settings.Settings$DeviceInfoSettingsActivity");
            }
            if (!ok) {
                ok = launchComponent("com.android.tv.settings",
                        "com.android.tv.settings.device.about.AboutActivity");
            }
            status.setText(ok ? R.string.status_about_opened : R.string.status_failed);
        });

        // 设置首页：com.android.settings.Settings
        findViewById(R.id.btn_open_settings).setOnClickListener(v -> {
            boolean ok = launch(new Intent(Settings.ACTION_SETTINGS));
            if (!ok) {
                ok = launchComponent("com.android.settings", "com.android.settings.Settings");
            }
            if (!ok) {
                ok = launchComponent("com.android.tv.settings",
                        "com.android.tv.settings.MainSettings");
            }
            status.setText(ok ? R.string.status_settings_opened : R.string.status_failed);
        });

        // 无障碍：进去开启“自动点击版本号”服务
        findViewById(R.id.btn_open_accessibility).setOnClickListener(v -> {
            boolean ok = launch(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            status.setText(ok ? R.string.status_acc_hint : R.string.status_failed);
        });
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

    private boolean launchComponent(String pkg, String cls) {
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(pkg, cls));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
