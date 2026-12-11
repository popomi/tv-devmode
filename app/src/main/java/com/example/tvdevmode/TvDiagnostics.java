package com.example.tvdevmode;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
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

    static String getKernelVersion() {
        String procVer = readSmallTextFile("/proc/version");
        if (!procVer.isEmpty()) {
            return procVer.trim();
        }
        ExecResult r = exec("uname -a 2>/dev/null", 3000L);
        return r.output != null ? r.output.trim() : "";
    }

    private static String readSmallTextFile(String path) {
        File f = new File(path);
        if (!f.isFile() || !f.canRead()) return "";
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(f), UTF8));
            StringBuilder sb = new StringBuilder();
            String line;
            int lines = 0;
            while ((line = br.readLine()) != null && lines < 64) {
                if (lines > 0) sb.append('\n');
                sb.append(line);
                lines++;
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        } finally {
            if (br != null) {
                try {
                    br.close();
                } catch (Exception ignored) {
                }
            }
        }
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
        final boolean setpropAllowed;

        AdbbResult(String summary, String detail, boolean port5555Open, boolean systemUiPresent, boolean setpropAllowed) {
            this.summary = summary;
            this.detail = detail;
            this.port5555Open = port5555Open;
            this.systemUiPresent = systemUiPresent;
            this.setpropAllowed = setpropAllowed;
        }
    }

    /**
     * 尝试按 V2EX #60/#63/#70/#92 经验拉起隐藏服务 adbb，并严格核验 TCP 5555 LISTEN 与 SystemUI 状态。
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
        boolean setpropOk = (r1.exitCode == 0);

        if (!portOpen && !"running".equalsIgnoreCase(svcAdbb) && !"running".equalsIgnoreCase(svcAdbd)) {
            ExecResult r2 = exec("setprop service.adb.tcp.port 5555; setprop ctl.start adbd", 5000L);
            log.append("$ fallback: setprop service.adb.tcp.port 5555; setprop ctl.start adbd -> exit=")
                    .append(r2.exitCode).append('\n');
            if (!r2.output.trim().isEmpty()) log.append(r2.output.trim()).append('\n');
            if (r2.exitCode == 0) setpropOk = true;
            try {
                Thread.sleep(500L);
            } catch (InterruptedException ignored) {
            }
            svcAdbb = getProp("init.svc.adbb");
            svcAdbd = getProp("init.svc.adbd");
            tcpPort = getProp("service.adb.tcp.port");
            portOpen = isPort5555Listening();
        }

        boolean hasSystemUi = isPackageInstalled(context, "com.android.systemui");
        boolean adbEnabled = DevModeCompat.isAdbEnabled(context);
        List<String> ips = getLanIpv4Addresses();
        String ipHint = ips.isEmpty() ? "<电视IP>" : ips.get(0);

        log.append("init.svc.adbb = ").append(svcAdbb.isEmpty() ? "(空)" : svcAdbb).append('\n');
        log.append("init.svc.adbd = ").append(svcAdbd.isEmpty() ? "(空)" : svcAdbd).append('\n');
        log.append("service.adb.tcp.port = ").append(tcpPort.isEmpty() ? "(空)" : tcpPort)
                .append(" | persist.adb.tcp.port = ").append(persistPort.isEmpty() ? "(空)" : persistPort).append('\n');
        log.append("Settings.adb_enabled = ").append(adbEnabled ? "1 (已开启)" : "0 (未开启)").append('\n');
        log.append("TCP 5555 LISTEN = ").append(portOpen ? "已监听" : "未监听").append('\n');
        log.append("com.android.systemui = ").append(hasSystemUi ? "存在" : "缺失（已被厂商删除！）").append('\n');

        boolean svcRunning = "running".equalsIgnoreCase(svcAdbb) || "running".equalsIgnoreCase(svcAdbd);
        String summary;
        if (portOpen || svcRunning) {
            if (!hasSystemUi) {
                summary = "ADB 服务已启动，但检测到缺少 SystemUI！无线连接可能卡在 unauthorized。";
                log.append("\n[提示] 电脑可先尝试: adb connect ").append(ipHint).append(":5555\n");
            } else if (portOpen) {
                summary = "ADB 5555 监听已就绪！电脑执行：adb connect " + ipHint + ":5555";
                log.append("\n[下一步] 电脑执行:\n  adb connect ").append(ipHint).append(":5555\n");
            } else {
                summary = "ADB 服务运行中（当前未监听 TCP 5555，可能仅处于 USB 调试模式）。";
            }
        } else {
            summary = "普通 App 权限无权执行 setprop ctl.start（SELinux 拦截），ADB 未启动。请点「打开原生设置 / 关于设备 / 开发者选项」在系统内手动打开 USB 调试或网络调试。";
        }
        return new AdbbResult(summary, log.toString(), portOpen, hasSystemUi, setpropOk);
    }

    /**
     * 严格检测本机是否有处于 LISTEN 状态的 TCP 5555 (0x15B3) 端口。
     * 避免将 TIME_WAIT/SYN_RECV 或 55550~55559 临时端口误判为 5555 监听。
     */
    static boolean isPort5555Listening() {
        Boolean procResult = checkProcNetTcpListen(5555);
        if (procResult != null) {
            return procResult;
        }
        // Fallback: 仅在 /proc/net/tcp 不可读（如高版本 SELinux）时解析 ss/netstat
        ExecResult r = exec("ss -tln 2>/dev/null || netstat -tln 2>/dev/null || netstat 2>/dev/null", 3000L);
        if (r.output == null || r.output.isEmpty()) return false;
        String[] lines = r.output.split("\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.contains("LISTEN")) continue;
            String[] cols = trimmed.split("\\s+");
            for (String col : cols) {
                // 严格匹配本地地址端口为 :5555（排除 :55550 等前缀匹配）
                if (col.endsWith(":5555") && (col.contains(".") || col.contains("::") || col.startsWith("*:") || col.startsWith("0.0.0.0:"))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 读取 /proc/net/tcp 与 /proc/net/tcp6，检查 local_address 端口是否匹配且状态为 0A (TCP_LISTEN)。
     * 返回 null 表示两个文件均不可读。
     */
    private static Boolean checkProcNetTcpListen(int port) {
        String hexPort = String.format(Locale.US, ":%04X", port);
        String[] paths = new String[]{"/proc/net/tcp", "/proc/net/tcp6"};
        boolean anyRead = false;
        for (String path : paths) {
            File f = new File(path);
            if (!f.isFile() || !f.canRead()) continue;
            BufferedReader br = null;
            try {
                br = new BufferedReader(new InputStreamReader(new FileInputStream(f), UTF8));
                anyRead = true;
                String line;
                boolean first = true;
                while ((line = br.readLine()) != null) {
                    if (first) {
                        first = false;
                        continue;
                    }
                    String trimmed = line.trim();
                    if (trimmed.isEmpty()) continue;
                    String[] cols = trimmed.split("\\s+");
                    // sl local_address rem_address st ...
                    if (cols.length >= 4) {
                        String localAddr = cols[1].toUpperCase(Locale.US);
                        String state = cols[3].toUpperCase(Locale.US);
                        if ("0A".equals(state) && localAddr.endsWith(hexPort)) {
                            return Boolean.TRUE;
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (br != null) {
                    try {
                        br.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return anyRead ? Boolean.FALSE : null;
    }

    static String listListeningTcpSummary() {
        ExecResult r = exec("ss -tln 2>/dev/null || netstat -tln 2>/dev/null || netstat 2>/dev/null", 4000L);
        if (r.output == null || r.output.trim().isEmpty()) return "(unavailable)";
        StringBuilder sb = new StringBuilder();
        String[] lines = r.output.split("\n");
        int count = 0;
        for (String line : lines) {
            if (line.contains("Proto") || line.contains("State") || line.contains("LISTEN")) {
                sb.append(line).append('\n');
                count++;
                if (count >= 120) break;
            }
        }
        return sb.length() == 0 ? "(no LISTEN sockets found)" : sb.toString().trim();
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
            obj.put("kernel", getKernelVersion());
            obj.put("id", exec("id", 3000L).output.trim());
            obj.put("selinux", exec("getenforce 2>/dev/null", 3000L).output.trim());

            obj.put("devModeEnabled", DevModeCompat.isDevelopmentEnabled(context));
            obj.put("adbEnabled", DevModeCompat.isAdbEnabled(context));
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

    static String buildShortTvAuditText(Context context) {
        String platform = getProp("ro.board.platform");
        String patch = getProp("ro.build.version.security_patch");
        boolean hasSysUi = isPackageInstalled(context, "com.android.systemui");
        boolean hasChSvc = hasChSystemService();
        boolean port5555 = isPort5555Listening();
        boolean adbOn = DevModeCompat.isAdbEnabled(context);
        String adbb = getProp("init.svc.adbb");
        String adbd = getProp("init.svc.adbd");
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
        sb.append("ADB状态：USB调试=").append(adbOn ? "已开启" : "未开启")
                .append(" | adbb=").append(adbb.isEmpty() ? "无" : adbb)
                .append(" | adbd=").append(adbd.isEmpty() ? "未知" : adbd)
                .append(" | 5555=").append(port5555 ? "LISTEN" : "未监听").append('\n');
        sb.append("ChSystemService：").append(hasChSvc ? "已发现" : "未检测到").append('\n');
        sb.append("默认桌面属性：default=").append(defLauncher.isEmpty() ? "(空)" : defLauncher)
                .append(" | hotel=").append(hotelLauncher.isEmpty() ? "(空)" : hotelLauncher).append('\n');
        sb.append("已装桌面：").append(launchers.isEmpty() ? "(无)" : join(launchers, ", ")).append('\n');
        sb.append("避坑提醒：切勿卸载或强禁自带桌面（绑定HDMI信源/音画设置）！");
        return sb.toString();
    }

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
        sb.append("ADB Enabled: ").append(DevModeCompat.isAdbEnabled(context)).append('\n');
        sb.append("SystemUI Installed: ").append(isPackageInstalled(context, "com.android.systemui")).append('\n');
        sb.append("ChSystemService Found: ").append(hasChSystemService()).append('\n');
        sb.append("Port 5555 Listening: ").append(isPort5555Listening()).append('\n');
        sb.append("Installed Launchers: ").append(join(listInstalledLaunchers(context), ", ")).append("\n\n");

        sb.append("--- Kernel (/proc/version) ---\n").append(getKernelVersion()).append("\n\n");
        appendCmd(sb, "id & selinux", "id; getenforce 2>/dev/null", 50);
        appendCmd(sb, "Key Changhong / ADB / Launcher Props",
                "getprop | grep -iE 'adb|launcher|hotel|changhong|board|platform|security_patch|ro\\.build\\.display|ro\\.product\\.'", 200);
        appendCmd(sb, "service list", "service list 2>&1", 250);
        sb.append("--- Listening TCP sockets (LISTEN only) ---\n").append(listListeningTcpSummary()).append("\n\n");
        appendCmd(sb, "/system/framework listing", "ls -la /system/framework /system/framework/oat/* /system/framework/arm* 2>/dev/null", 250);
        appendCmd(sb, "Init rc clues (adbb/adbd/updater/ch)",
                "grep -rnE 'service |adbb|adbd|updater|changhong|ChSystem' /init*.rc /etc/init /system/etc/init /vendor/etc/init 2>/dev/null", 200);
        appendCmd(sb, "Updater binaries", "ls -la /system/bin/*update* /vendor/bin/*update* /system/bin/adbb /vendor/bin/adbb 2>/dev/null", 100);
        appendCmd(sb, "pm list packages -f", "pm list packages -f 2>/dev/null", 400);
        appendCmd(sb, "All getprop", "getprop 2>/dev/null", 1500);
        return sb.toString();
    }

    private static void appendCmd(StringBuilder sb, String title, String cmd, int maxLines) {
        sb.append("--- ").append(title).append(" ---\n");
        ExecResult r = exec(cmd, 8000L);
        String out = r.output == null ? "" : r.output.trim();
        if (maxLines > 0 && !out.isEmpty()) {
            String[] lines = out.split("\n");
            if (lines.length > maxLines) {
                StringBuilder clipped = new StringBuilder();
                for (int i = 0; i < maxLines; i++) {
                    if (i > 0) clipped.append('\n');
                    clipped.append(lines[i]);
                }
                clipped.append("\n...[clipped to ").append(maxLines).append(" lines]");
                out = clipped.toString();
            }
        }
        sb.append(out).append("\n\n");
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
