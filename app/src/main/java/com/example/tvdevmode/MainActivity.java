package com.example.tvdevmode;

import android.app.Activity;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();

    private TextView status;
    private TextView stateSummary;
    private TextView lanUrlView;
    private TextView lanPinView;
    private Button btnLanServer;
    private Button btnStartAdbb;
    private Button btnRunAudit;
    private Button btnAccessibility;
    private Button btnAbout;
    private Button btnDev;
    private Button btnSettings;
    private boolean initializedFocus = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        status = findViewById(R.id.status);
        stateSummary = findViewById(R.id.state_summary);
        lanUrlView = findViewById(R.id.lan_url);
        lanPinView = findViewById(R.id.lan_pin);
        btnLanServer = findViewById(R.id.btn_lan_server);
        btnStartAdbb = findViewById(R.id.btn_start_adbb);
        btnRunAudit = findViewById(R.id.btn_run_audit);
        btnAccessibility = findViewById(R.id.btn_open_accessibility);
        btnAbout = findViewById(R.id.btn_open_about);
        btnDev = findViewById(R.id.btn_open_dev);
        btnSettings = findViewById(R.id.btn_open_settings);

        // 1. 开关局域网 Web 调试台与系统文件提取服务
        btnLanServer.setOnClickListener(v -> {
            LanToolServer server = LanToolServer.getInstance();
            if (server.isRunning()) {
                server.stop();
                refreshLanUi();
                status.setText("局域网调试台已停止。");
            } else {
                boolean ok = server.start(getApplicationContext());
                refreshLanUi();
                if (ok) {
                    status.setText("局域网调试台已启动！\n请在同一局域网电脑浏览器打开上方地址，输入 4 位 PIN 即可远程执行命令或一键打包导出 services.jar / framework-res.apk。");
                } else {
                    status.setText(R.string.lan_start_failed);
                }
            }
        });

        // 2. 一键拉起长虹隐藏 ADB 服务 (setprop ctl.start adbb) + SystemUI 检测
        btnStartAdbb.setOnClickListener(v -> {
            status.setText(R.string.status_running);
            bgExecutor.execute(() -> {
                TvDiagnostics.AdbbResult res = TvDiagnostics.tryStartChanghongAdbb(getApplicationContext());
                runOnUiThread(() -> status.setText(res.summary + "\n\n" + res.detail));
            });
        });

        // 3. 本机固件与长虹特征体检
        btnRunAudit.setOnClickListener(v -> {
            status.setText(R.string.status_running);
            bgExecutor.execute(() -> {
                String report = TvDiagnostics.buildShortTvAuditText(getApplicationContext());
                runOnUiThread(() -> status.setText(report));
            });
        });

        // 4. 无障碍设置
        btnAccessibility.setOnClickListener(v -> {
            boolean ok = TvNavigator.openAccessibility(this);
            status.setText(ok ? R.string.status_acc_hint : R.string.status_acc_fallback_hint);
        });

        // 5. 关于设备（自动连点版本号）
        btnAbout.setOnClickListener(v -> {
            boolean ok = TvNavigator.openAbout(this);
            status.setText(ok ? R.string.status_about_opened : R.string.status_failed);
        });

        // 6. 开发者选项
        btnDev.setOnClickListener(v -> {
            boolean ok = TvNavigator.openDeveloperOptions(this);
            status.setText(ok ? R.string.status_dev_opened : R.string.status_dev_not_ready);
        });

        // 7. 原生系统设置
        btnSettings.setOnClickListener(v -> {
            boolean ok = TvNavigator.openSettings(this);
            status.setText(ok ? R.string.status_settings_opened : R.string.status_failed);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStateUi();
        refreshLanUi();
        if (!initializedFocus) {
            initializedFocus = true;
            btnLanServer.requestFocus();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bgExecutor.shutdownNow();
    }

    private void refreshStateUi() {
        boolean accOn = DevModeCompat.isAccessibilityServiceEnabled(this, BuildNumberClickService.class);
        boolean devOn = DevModeCompat.isDevelopmentEnabled(this);
        boolean adbOn = DevModeCompat.isAdbEnabled(this);
        String accText = getString(accOn ? R.string.state_on : R.string.state_off);
        String devText = getString(devOn ? R.string.state_on : R.string.state_off);
        String adbText = getString(adbOn ? R.string.state_on : R.string.state_off);
        stateSummary.setText(getString(R.string.state_summary_fmt, accText, devText, adbText));
    }

    private void refreshLanUi() {
        LanToolServer server = LanToolServer.getInstance();
        if (server.isRunning()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            btnLanServer.setText(R.string.btn_lan_stop);
            btnLanServer.setBackgroundResource(R.drawable.btn_tv_active_bg);
            List<String> ips = TvDiagnostics.getLanIpv4Addresses();
            int port = server.getPort();
            String pin = server.getPin();
            if (ips.isEmpty()) {
                lanUrlView.setText("已监听端口 :" + port + "（未检测到局域网 IPv4）");
            } else {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < ips.size(); i++) {
                    if (i > 0) sb.append('\n');
                    sb.append("http://").append(ips.get(i)).append(':').append(port);
                }
                lanUrlView.setText(sb.toString());
            }
            lanPinView.setText(getString(R.string.lan_pin_fmt, pin));
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            btnLanServer.setText(R.string.btn_lan_start);
            btnLanServer.setBackgroundResource(R.drawable.btn_tv_bg);
            lanUrlView.setText(R.string.lan_stopped_hint);
            lanPinView.setText("");
        }
    }
}
