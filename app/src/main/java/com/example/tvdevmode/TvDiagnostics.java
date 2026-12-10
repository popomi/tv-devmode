package com.example.tvdevmode;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 本地 Shell 执行器、长虹/安卓 TV 固件特征探测与关键系统文件发现。
 * 全程仅使用 API 16 兼容接口（不使用 StandardCharsets / java.nio.file / Process.waitFor(timeout)）。
 */
final class TvDiagnostics {

    static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int MAX_EXEC_OUTPUT_BYTES = 512 * 1024;

    private TvDiagnostics() {
    }

    static final class ExecResult {
        final int exitCode;
        final String output;
        final boolean timedOut;
        final long durationMs;

        ExecResult(int exitCode, String output, boolean timedOut, long durationMs) {
            this.exitCode = exitCode;
            this.output = output;
            this.timedOut = timedOut;
            this.durationMs = durationMs;
        }
    }

    static ExecResult exec(String command, long timeoutMs) {
        long start = System.currentTimeMillis();
        if (timeoutMs < 1000L) timeoutMs = 1000L;
        if (timeoutMs > 60_000L) timeoutMs = 60_000L;

        Process process = null;
        try {
            String sh = new File("/system/bin/sh").exists() ? "/system/bin/sh" : "sh";
            ProcessBuilder pb = new ProcessBuilder(sh, "-c", command);
            pb.redirectErrorStream(true);
            process = pb.start();

            final InputStream in = process.getInputStream();
            final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            final boolean[] truncated = new boolean[]{false};

            Thread reader = new Thread(() -> {
                byte[] chunk = new byte[4096];
                try {
                    int n;
                    while ((n = in.read(chunk)) != -1) {
                        if (buffer.size() < MAX_EXEC_OUTPUT_BYTES) {
                            int remain = MAX_EXEC_OUTPUT_BYTES - buffer.size();
                            buffer.write(chunk, 0, Math.min(n, remain));
                            if (n > remain) {
                                truncated[0] = true;
                            }
                        } else {
                            truncated[0] = true;
                        }
                    }
                } catch (Exception ignored) {
                }
            }, "tv-shell-reader");
            reader.setDaemon(true);
            reader.start();

            final Process pRef = process;
            final int[] exitHolder = new int[]{-1};
            Thread waiter = new Thread(() -> {
                try {
                    exitHolder[0] = pRef.waitFor();
                } catch (InterruptedException ignored) {
                }
            }, "tv-shell-waiter");
            waiter.setDaemon(true);
            waiter.start();

            waiter.join(timeoutMs);
            boolean timedOut = waiter.isAlive();
            if (timedOut) {
                try {
                    process.destroy();
                } catch (Exception ignored) {
                }
                waiter.join(500L);
            }
            reader.join(1000L);

            String out = new String(buffer.toByteArray(), UTF8);
            if (truncated[0]) {
                out = out + "\n...[output truncated at 512KB]";
            }
            long cost = System.currentTimeMillis() - start;
            return new ExecResult(timedOut ? 124 : exitHolder[0], out, timedOut, cost);
        } catch (Exception e) {
            long cost = System.currentTimeMillis() - start;
            return new ExecResult(-1, "Exec error: " + e.getClass().getSimpleName() + ": " + e.getMessage(), false, cost);
        } finally {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Exception ignored) {
                }
            }
        }
    }

    static String getProp(String key) {
        ExecResult r = exec("getprop " + shellQuote(key), 3000L);
        return r.output != null ? r.output.trim() : "";
    }

    static String shellQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    static List<String> getLanIpv4Addresses() {
        List<String> preferred = new ArrayList<>();
        List<String> others = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return preferred;
            while (ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                try {
                    if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) continue;
                } catch (Exception ignored) {
                }
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        String ip = addr.getHostAddress();
                        if (ip == null) continue;
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            preferred.add(ip);
                        } else {
                            others.add(ip);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        preferred.addAll(others);
        return preferred;
    }

    static boolean isPackageInstalled(Context context, String pkg) {
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception ignored) {
        }
        ExecResult r = exec("pm path " + shellQuote(pkg), 4000L);
        return r.output != null && r.output.contains("package:");
    }

    static List<String> listInstalledLaunchers(Context context) {
        Set<String> pkgs = new LinkedHashSet<>();
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            PackageManager pm = context.getPackageManager();
            List<ResolveInfo> list = pm.queryIntentActivities(home, 0);
            if (list != null) {
                for (ResolveInfo ri : list) {
                    if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                        pkgs.add(ri.activityInfo.packageName);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        String[] knownThirdParty = new String[]{
                "com.oversea.aslauncher",
                "com.dangbei.tvlauncher",
                "com.spocky.projengmenu",
                "ca.dstudio.atvlauncher.free",
                "ca.dstudio.atvlauncher.pro",
                "com.wolf.google.lm"
        };
        for (String p : knownThirdParty) {
            if (isPackageInstalled(context, p)) {
                pkgs.add(p);
            }
        }
        return new ArrayList<>(pkgs);
    }

    static final class AdbbResult {
        final String summary;
        final String detail;
        final boolean port5555Open;
        final boolean systemUiPresent;

        AdbbResult(String summary, String detail, boolean port5555Open, boolean systemUiPresent) {
            this.summary = summary;
            this.detail = detail;
            this.port5555Open = port5555Open;
            this.systemUiPresent = systemUiPresent;
        }
    }

    /**
     * 尝试按 V2EX #60/#63/#70/#92 经验拉起长虹隐藏服务 adbb，并自动检测 5555 端口与 SystemUI 状态。
     */
    static AdbbResult tryStartChanghongAdbb(Context context) {
        StringBuilder log = new StringBuilder();
        ExecResult r1 = exec("setprop ctl.start adbb", 5000L);
        log.append("$ setprop ctl.start adbb -> exit=").append(r1.exitCode).append('\n');
        if (!r1.output.trim().isEmpty()) log.append(r1.output.trim()).append('\n');

        try {
            Thread.sleep(600L);
        } catch (InterruptedException ignored) {
        }

        String svcAdbb = getProp("init.svc.adbb");
        String svcAdbd = getProp("init.svc.adbd");
        String tcpPort = getProp("service.adb.tcp.port");
        String persistPort = getProp("persist.adb.tcp.port");
        boolean portOpen = isPort5555Listening();

        if (!portOpen && !"running".equalsIgnoreCase(svcAdbb) && !"running".equalsIgnoreCase(svcAdbd)) {
            ExecResult r2 = exec("setprop service.adb.tcp.port 5555; setprop ctl.start adbd", 5000L);
            log.append("$ fallback: setprop service.adb.tcp.port 5555; setprop ctl.start adbd -> exit=")
                    .append(r2.exitCode).append('\n');
            if (!r2.output.trim().isEmpty()) log.append(r2.output.trim()).append('\n');
            try {
                Thread.sleep(500L);
            } catch (InterruptedException ignored) {
            }
            svcAdbb = getProp("init.svc.adbb");
            svcAdbd = getProp("init.svc.adbd");
            portOpen = isPort5555Listening();
        }

        boolean hasSystemUi = isPackageInstalled(context, "com.android.systemui");
        List<String> ips = getLanIpv4Addresses();
        String ipHint = ips.isEmpty() ? "<电视IP>" : ips.get(0);

        log.append("init.svc.adbb = ").append(svcAdbb.isEmpty() ? "(空)" : svcAdbb).append('\n');
        log.append("init.svc.adbd = ").append(svcAdbd.isEmpty() ? "(空)" : svcAdbd).append('\n');
        log.append("service.adb.tcp.port = ").append(tcpPort.isEmpty() ? "(空)" : tcpPort)
                .append(" | persist.adb.tcp.port = ").append(persistPort.isEmpty() ? "(空)" : persistPort).append('\n');
        log.append("TCP 5555 监听 = ").append(portOpen ? "已开放" : "未检测到").append('\n');
        log.append("com.android.systemui = ").append(hasSystemUi ? "存在" : "缺失（已被厂商删除！）").append('\n');

        String summary;
        if (portOpen || "running".equalsIgnoreCase(svcAdbb) || "running".equalsIgnoreCase(svcAdbd)) {
            if (!hasSystemUi) {
                summary = "ADB 服务已启动，但检测到缺少 SystemUI！无线连接可能卡在 unauthorized，建议改走局域网拉取 services.jar / ChSystemService 免 Root 换桌面。";
                log.append("\n[提示] 电脑可先尝试: adb connect ").append(ipHint).append(":5555\n");
                log.append("[警告] 若一直显示 unauthorized，属 2025 款等删 SystemUI 固件特征（无授权弹窗），请优先使用 Web 端打包 services.jar 或检测 ChSystemService。\n");
            } else {
                summary = "ADB 服务已拉起！电脑执行：adb connect " + ipHint + ":5555";
                log.append("\n[下一步] 电脑执行:\n  adb connect ").append(ipHint).append(":5555\n  adb root\n  adb shell\n");
            }
        } else {
            summary = "未能通过普通权限拉起 adbb/adbd（可能被 SELinux/固件拦截）。建议用局域网 Web 端拖出 services.jar / init.rc / updater 审计。";
        }
        return new AdbbResult(summary, log.toString(), portOpen, hasSystemUi);
    }

    static boolean isPort5555Listening() {
        ExecResult r = exec("cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | grep -i ':15B3 '", 3000L);
        if (r.output != null && r.output.toUpperCase(Locale.ROOT).contains(":15B3 ")) {
            return true;
        }
        ExecResult r2 = exec("(ss -tln 2>/dev/null || netstat -tln 2>/dev/null) | grep ':5555'", 3000L);
        return r2.output != null && r2.output.contains("5555");
    }

    static boolean hasChSystemService() {
        ExecResult r = exec("service check ChSystemService 2>&1; service list 2>/dev/null | grep -i chsystem", 4000L);
        String out = r.output == null ? "" : r.output;
        if (out.contains("Service ChSystemService: found")) return true;
        return out.toLowerCase(Locale.ROOT).contains("chsystemservice") && !out.contains("not found");
    }

    static List<String> discoverKeySystemFiles() {
        Set<String> found = new LinkedHashSet<>();
        String[] directPaths = new String[]{
                "/system/framework/services.jar",
                "/system/framework/arm/services.odex",
                "/system/framework/arm/services.vdex",
                "/system/framework/arm64/services.odex",
                "/system/framework/arm64/services.vdex",
                "/system/framework/oat/arm/services.odex",
                "/system/framework/oat/arm/services.vdex",
                "/system/framework/oat/arm64/services.odex",
                "/system/framework/oat/arm64/services.vdex",
                "/system/framework/framework-res.apk",
                "/system/framework/framework.jar",
                "/system/bin/updater",
                "/vendor/bin/updater",
                "/system/bin/adbb",
                "/vendor/bin/adbb",
                "/init.rc",
                "/system/etc/init/adbd.rc",
                "/system/etc/init/adbb.rc"
        };
        for (String p : directPaths) {
            File f = new File(p);
            if (f.isFile() && f.canRead()) {
                found.add(p);
            }
        }

        String[] initDirs = new String[]{"/etc/init", "/system/etc/init", "/vendor/etc/init", "/product/etc/init", "/system_ext/etc/init"};
        for (String d : initDirs) {
            File dir = new File(d);
            if (!dir.isDirectory() || !dir.canRead()) continue;
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (!f.isFile() || !f.canRead()) continue;
                String name = f.getName().toLowerCase(Locale.ROOT);
                if (name.contains("adb") || name.contains("update") || name.contains("changhong")
                        || name.startsWith("ch") || name.contains("debug") || name.contains("shell")) {
                    found.add(f.getAbsolutePath());
                }
            }
        }

        // 从 pm list packages -f 提取长虹、桌面、设置、升级、SystemUI 相关 APK
        ExecResult pm = exec("pm list packages -f 2>/dev/null", 6000L);
        if (pm.output != null) {
            String[] lines = pm.output.split("\n");
            for (String line : lines) {
                line = line.trim();
                if (!line.startsWith("package:")) continue;
                int eq = line.lastIndexOf('=');
                if (eq <= 8) continue;
                String apkPath = line.substring(8, eq);
                String pkg = line.substring(eq + 1).toLowerCase(Locale.ROOT);
                if (pkg.contains("changhong") || pkg.contains("chlauncher") || pkg.contains("launcher")
                        || pkg.contains("systemui") || pkg.contains("settings")
                        || pkg.contains("update") || pkg.contains("upgrade") || pkg.contains("ota")
                        || pkg.contains("factory") || pkg.contains("debug")) {
                    File f = new File(apkPath);
                    if (f.isFile() && f.canRead()) {
                        found.add(apkPath);
                    }
                }
            }
        }
        return new ArrayList<>(found);
    }

    static JSONObject buildAuditJson(Context context) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("manufacturer", Build.MANUFACTURER);
            obj.put("brand", Build.BRAND);
            obj.put("model", Build.MODEL);
            obj.put("device", Build.DEVICE);
            obj.put("hardware", Build.HARDWARE);
            obj.put("androidRelease", Build.VERSION.RELEASE);
            obj.put("sdkInt", Build.VERSION.SDK_INT);
            obj.put("fingerprint", Build.FINGERPRINT);
            obj.put("boardPlatform", getProp("ro.board.platform"));
            obj.put("securityPatch", getProp("ro.build.version.security_patch"));
            obj.put("cpuAbi", getProp("ro.product.cpu.abi"));
            obj.put("kernel", exec("uname -a", 3000L).output.trim());
            obj.put("id", exec("id", 3000L).output.trim());
            obj.put("selinux", exec("getenforce 2>/dev/null", 3000L).output.trim());

            obj.put("devModeEnabled", DevModeCompat.isDevelopmentEnabled(context));
            obj.put("accessibilityEnabled", DevModeCompat.isAccessibilityServiceEnabled(context, BuildNumberClickService.class));
            obj.put("systemUiInstalled", isPackageInstalled(context, "com.android.systemui"));
            obj.put("adbbService", getProp("init.svc.adbb"));
            obj.put("adbdService", getProp("init.svc.adbd"));
            obj.put("adbTcpPort", getProp("service.adb.tcp.port"));
            obj.put("port5555Open", isPort5555Listening());

            obj.put("chSystemServiceFound", hasChSystemService());
            obj.put("defaultLauncherProp", getProp("persist.sys.default_launcher"));
            obj.put("hotelLauncherProp", getProp("persist.sys.hotel.HomePackageName"));

            JSONArray launchers = new JSONArray();
            for (String p : listInstalledLaunchers(context)) {
                launchers.put(p);
            }
            obj.put("installedLaunchers", launchers);

            JSONArray ips = new JSONArray();
            for (String ip : getLanIpv4Addresses()) {
                ips.put(ip);
            }
            obj.put("lanIps", ips);

            JSONArray keyFiles = new JSONArray();
            for (String path : discoverKeySystemFiles()) {
                File f = new File(path);
                JSONObject fi = new JSONObject();
                fi.put("path", path);
                fi.put("size", f.length());
                keyFiles.put(fi);
            }
            obj.put("keyFiles", keyFiles);
        } catch (Exception ignored) {
        }
        return obj;
    }

    /**
     * 供 TV 界面显示的精简体检摘要。
     */
    static String buildShortTvAuditText(Context context) {
        String platform = getProp("ro.board.platform");
        String patch = getProp("ro.build.version.security_patch");
        boolean hasSysUi = isPackageInstalled(context, "com.android.systemui");
        boolean hasChSvc = hasChSystemService();
        boolean port5555 = isPort5555Listening();
        String adbb = getProp("init.svc.adbb");
        String defLauncher = getProp("persist.sys.default_launcher");
        String hotelLauncher = getProp("persist.sys.hotel.HomePackageName");
        List<String> launchers = listInstalledLaunchers(context);

        StringBuilder sb = new StringBuilder();
        sb.append("设备：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" | Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("方案/补丁：").append(platform.isEmpty() ? Build.HARDWARE : platform)
                .append(" | 补丁 ").append(patch.isEmpty() ? "未知" : patch).append('\n');
        sb.append("SystemUI：").append(hasSysUi ? "正常存在" : "已删除（无线ADB可能卡unauthorized）").append('\n');
        sb.append("隐藏ADB：adbb=").append(adbb.isEmpty() ? "未运行" : adbb)
                .append(" | 5555端口=").append(port5555 ? "已开放" : "关闭").append('\n');
        sb.append("ChSystemService：").append(hasChSvc ? "已发现（可用免Root换桌面思路）" : "未检测到").append('\n');
        sb.append("默认桌面属性：default=").append(defLauncher.isEmpty() ? "(空)" : defLauncher)
                .append(" | hotel=").append(hotelLauncher.isEmpty() ? "(空)" : hotelLauncher).append('\n');
        sb.append("已装桌面：").append(launchers.isEmpty() ? "(无)" : join(launchers, ", ")).append('\n');
        sb.append("避坑提醒：切勿卸载或强禁 CHLauncher（绑定HDMI信源/音画设置）！");
        return sb.toString();
    }

    /**
     * 生成完整文本体检报告，可直接下载交给 AI 深度审计。
     */
    static String buildFullAuditReport(Context context) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== TV DevMode Full System Audit Report ===\n");
        sb.append("Manufacturer: ").append(Build.MANUFACTURER).append('\n');
        sb.append("Brand: ").append(Build.BRAND).append('\n');
        sb.append("Model: ").append(Build.MODEL).append('\n');
        sb.append("Device/Hardware: ").append(Build.DEVICE).append(" / ").append(Build.HARDWARE).append('\n');
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Fingerprint: ").append(Build.FINGERPRINT).append('\n');
        sb.append("DevMode Enabled: ").append(DevModeCompat.isDevelopmentEnabled(context)).append('\n');
        sb.append("SystemUI Installed: ").append(isPackageInstalled(context, "com.android.systemui")).append('\n');
        sb.append("ChSystemService Found: ").append(hasChSystemService()).append('\n');
        sb.append("Port 5555 Listening: ").append(isPort5555Listening()).append('\n');
        sb.append("Installed Launchers: ").append(join(listInstalledLaunchers(context), ", ")).append("\n\n");

        appendCmd(sb, "uname -a", "uname -a");
        appendCmd(sb, "id & selinux", "id; getenforce 2>/dev/null");
        appendCmd(sb, "Key Changhong / ADB / Launcher Props",
                "getprop | grep -iE 'adb|launcher|hotel|changhong|board|platform|security_patch|ro\\.build\\.display|ro\\.product\\.'");
        appendCmd(sb, "service list", "service list 2>&1");
        appendCmd(sb, "Listening TCP sockets", "ss -tlnp 2>/dev/null || netstat -tln 2>/dev/null || cat /proc/net/tcp /proc/net/tcp6 2>/dev/null");
        appendCmd(sb, "/system/framework listing", "ls -la /system/framework /system/framework/oat/* /system/framework/arm* 2>/dev/null");
        appendCmd(sb, "Init rc clues (adbb/updater/root/ch)",
                "grep -rnE 'service |adbb|adbd|updater|changhong|ChSystem' /init*.rc /etc/init /system/etc/init /vendor/etc/init 2>/dev/null | head -n 200");
        appendCmd(sb, "Updater binaries", "ls -la /system/bin/*update* /vendor/bin/*update* /system/bin/adbb /vendor/bin/adbb 2>/dev/null");
        appendCmd(sb, "pm list packages -f", "pm list packages -f 2>/dev/null");
        appendCmd(sb, "All getprop", "getprop 2>/dev/null");
        return sb.toString();
    }

    private static void appendCmd(StringBuilder sb, String title, String cmd) {
        sb.append("--- ").append(title).append(" ---\n");
        ExecResult r = exec(cmd, 8000L);
        sb.append(r.output == null ? "" : r.output.trim()).append("\n\n");
    }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
