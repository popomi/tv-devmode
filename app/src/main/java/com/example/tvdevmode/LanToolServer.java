package com.example.tvdevmode;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 轻量纯 Java 局域网 HTTP 工具服务（支持 Web Shell、系统指纹体检、单文件下载与一键样本 ZIP 打包）。
 * 零第三方依赖，100% 兼容 Android 4.1 (API 16) 至 Android 14+ (API 34)。
 */
final class LanToolServer {

    static final int DEFAULT_PORT = 8899;
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final long MAX_BUNDLE_SINGLE_FILE = 40L * 1024L * 1024L;
    private static final long MAX_BUNDLE_TOTAL_BYTES = 120L * 1024L * 1024L;

    private static final LanToolServer INSTANCE = new LanToolServer();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean running = false;
    private volatile int boundPort = DEFAULT_PORT;
    private volatile String pin = "";
    private volatile Context appContext;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private ExecutorService workerPool;

    private LanToolServer() {
    }

    static LanToolServer getInstance() {
        return INSTANCE;
    }

    synchronized boolean start(Context context) {
        if (running) return true;
        this.appContext = context.getApplicationContext();
        this.pin = generatePin();

        ServerSocket ss = null;
        int chosenPort = DEFAULT_PORT;
        for (int p = DEFAULT_PORT; p < DEFAULT_PORT + 20; p++) {
            try {
                ServerSocket candidate = new ServerSocket();
                candidate.setReuseAddress(true);
                candidate.bind(new InetSocketAddress("0.0.0.0", p));
                ss = candidate;
                chosenPort = p;
                break;
            } catch (IOException ignored) {
            }
        }
        if (ss == null) {
            return false;
        }

        this.serverSocket = ss;
        this.boundPort = chosenPort;
        this.workerPool = Executors.newFixedThreadPool(4);
        this.running = true;

        final ServerSocket listenRef = ss;
        this.acceptThread = new Thread(() -> {
            while (running && !listenRef.isClosed()) {
                try {
                    Socket client = listenRef.accept();
                    client.setSoTimeout(30_000);
                    ExecutorService pool = workerPool;
                    if (pool != null && !pool.isShutdown()) {
                        pool.execute(() -> handleClient(client));
                    } else {
                        closeQuietly(client);
                    }
                } catch (IOException e) {
                    if (!running) break;
                }
            }
        }, "tv-lan-server-accept");
        this.acceptThread.setDaemon(true);
        this.acceptThread.start();
        return true;
    }

    synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        if (workerPool != null) {
            workerPool.shutdownNow();
            workerPool = null;
        }
        acceptThread = null;
    }

    boolean isRunning() {
        return running;
    }

    int getPort() {
        return boundPort;
    }

    String getPin() {
        return pin;
    }

    private String generatePin() {
        int val = new SecureRandom().nextInt(9000) + 1000;
        return String.valueOf(val);
    }

    private void handleClient(Socket socket) {
        try {
            InputStream rawIn = new BufferedInputStream(socket.getInputStream(), 8192);
            OutputStream out = socket.getOutputStream();

            String requestLine = readAsciiLine(rawIn);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                sendText(out, 400, "Bad Request", "text/plain; charset=utf-8", "Bad Request");
                return;
            }
            String method = parts[0].toUpperCase(Locale.ROOT);
            String rawTarget = parts[1];

            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readAsciiLine(rawIn)) != null && !line.isEmpty()) {
                int idx = line.indexOf(':');
                if (idx > 0) {
                    String k = line.substring(0, idx).trim().toLowerCase(Locale.ROOT);
                    String v = line.substring(idx + 1).trim();
                    headers.put(k, v);
                }
            }

            String path = rawTarget;
            String queryStr = "";
            int qIdx = rawTarget.indexOf('?');
            if (qIdx >= 0) {
                path = rawTarget.substring(0, qIdx);
                queryStr = rawTarget.substring(qIdx + 1);
            }
            Map<String, String> query = parseQuery(queryStr);

            byte[] bodyBytes = new byte[0];
            if ("POST".equals(method) || "PUT".equals(method)) {
                int contentLength = 0;
                String cl = headers.get("content-length");
                if (cl != null) {
                    try {
                        contentLength = Integer.parseInt(cl.trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
                if (contentLength > MAX_BODY_BYTES) {
                    sendJson(out, 413, "{\"error\":\"body_too_large\"}");
                    return;
                }
                if (contentLength > 0) {
                    bodyBytes = readExact(rawIn, contentLength);
                }
            }

            if ("OPTIONS".equals(method)) {
                sendEmptyCors(out);
                return;
            }

            if ("GET".equals(method) && ("/".equals(path) || "/index.html".equals(path))) {
                serveAssetHtml(out);
                return;
            }

            // 除首页 HTML 外，所有 /api/* 均校验 4 位 PIN
            String reqPin = headers.get("x-tv-pin");
            if (reqPin == null || reqPin.isEmpty()) {
                reqPin = query.get("pin");
            }
            if (reqPin == null || !reqPin.trim().equals(pin)) {
                sendJson(out, 401, "{\"error\":\"invalid_pin\",\"message\":\"PIN 错误或未填写，请查看电视屏幕上的 4 位 PIN\"}");
                return;
            }

            if ("GET".equals(method) && "/api/audit".equals(path)) {
                JSONObject audit = TvDiagnostics.buildAuditJson(appContext);
                sendJson(out, 200, audit.toString());
            } else if ("GET".equals(method) && "/api/report".equals(path)) {
                String report = TvDiagnostics.buildFullAuditReport(appContext);
                byte[] bytes = report.getBytes(TvDiagnostics.UTF8);
                sendAttachmentBytes(out, "tv_audit_report.txt", "text/plain; charset=utf-8", bytes);
            } else if ("POST".equals(method) && "/api/exec".equals(path)) {
                handleExec(out, bodyBytes);
            } else if ("POST".equals(method) && "/api/adbb".equals(path)) {
                handleAdbb(out);
            } else if ("POST".equals(method) && "/api/open-settings".equals(path)) {
                handleOpenSettings(out, bodyBytes);
            } else if ("GET".equals(method) && "/api/files".equals(path)) {
                handleListFiles(out, query.get("path"));
            } else if ("GET".equals(method) && "/api/download".equals(path)) {
                handleDownload(out, query.get("path"));
            } else if ("GET".equals(method) && "/api/dump-bundle".equals(path)) {
                handleDumpBundle(out);
            } else {
                sendJson(out, 404, "{\"error\":\"not_found\"}");
            }
        } catch (Exception ignored) {
        } finally {
            closeQuietly(socket);
        }
    }

    private void handleExec(OutputStream out, byte[] bodyBytes) throws IOException {
        try {
            String body = new String(bodyBytes, TvDiagnostics.UTF8);
            JSONObject req = new JSONObject(body);
            String cmd = req.optString("cmd", "").trim();
            long timeoutMs = req.optLong("timeoutMs", 15_000L);
            if (cmd.isEmpty()) {
                sendJson(out, 400, "{\"error\":\"empty_command\"}");
                return;
            }
            TvDiagnostics.ExecResult r = TvDiagnostics.exec(cmd, timeoutMs);
            JSONObject resp = new JSONObject();
            resp.put("exitCode", r.exitCode);
            resp.put("timedOut", r.timedOut);
            resp.put("durationMs", r.durationMs);
            resp.put("output", r.output);
            sendJson(out, 200, resp.toString());
        } catch (Exception e) {
            sendJson(out, 400, "{\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}");
        }
    }

    private void handleAdbb(OutputStream out) throws IOException {
        try {
            TvDiagnostics.AdbbResult r = TvDiagnostics.tryStartChanghongAdbb(appContext);
            JSONObject resp = new JSONObject();
            resp.put("summary", r.summary);
            resp.put("detail", r.detail);
            resp.put("port5555Open", r.port5555Open);
            resp.put("systemUiPresent", r.systemUiPresent);
            resp.put("setpropAllowed", r.setpropAllowed);
            sendJson(out, 200, resp.toString());
        } catch (Exception e) {
            sendJson(out, 500, "{\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}");
        }
    }

    private void handleOpenSettings(OutputStream out, byte[] bodyBytes) throws IOException {
        try {
            JSONObject req = new JSONObject(new String(bodyBytes, TvDiagnostics.UTF8));
            final String target = req.optString("target", "settings");
            final String[] openedHolder = new String[]{null};
            final Object lock = new Object();
            mainHandler.post(() -> {
                synchronized (lock) {
                    openedHolder[0] = TvNavigator.openScreenDetail(appContext, target);
                    lock.notifyAll();
                }
            });
            synchronized (lock) {
                try {
                    lock.wait(3000L);
                } catch (InterruptedException ignored) {
                }
            }
            JSONObject resp = new JSONObject();
            resp.put("ok", openedHolder[0] != null);
            resp.put("target", target);
            resp.put("component", openedHolder[0] == null ? "" : openedHolder[0]);
            sendJson(out, 200, resp.toString());
        } catch (Exception e) {
            sendJson(out, 400, "{\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}");
        }
    }

    private void handleListFiles(OutputStream out, String rawPath) throws IOException {
        try {
            String dirPath = (rawPath == null || rawPath.trim().isEmpty()) ? "/system/framework" : rawPath.trim();
            File dir = new File(dirPath);
            JSONObject resp = new JSONObject();
            resp.put("path", dir.getAbsolutePath());
            resp.put("exists", dir.exists());
            resp.put("isDir", dir.isDirectory());
            resp.put("canRead", dir.canRead());
            File parent = dir.getParentFile();
            resp.put("parent", parent != null ? parent.getAbsolutePath() : "/");

            JSONArray arr = new JSONArray();
            if (dir.isDirectory()) {
                File[] children = dir.listFiles();
                if (children != null) {
                    Arrays.sort(children, new Comparator<File>() {
                        @Override
                        public int compare(File a, File b) {
                            if (a.isDirectory() != b.isDirectory()) {
                                return a.isDirectory() ? -1 : 1;
                            }
                            return a.getName().compareToIgnoreCase(b.getName());
                        }
                    });
                    for (File f : children) {
                        JSONObject item = new JSONObject();
                        item.put("name", f.getName());
                        item.put("path", f.getAbsolutePath());
                        item.put("isDir", f.isDirectory());
                        item.put("size", f.isDirectory() ? 0L : f.length());
                        item.put("canRead", f.canRead());
                        arr.put(item);
                    }
                }
            }
            resp.put("entries", arr);
            sendJson(out, 200, resp.toString());
        } catch (Exception e) {
            sendJson(out, 500, "{\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}");
        }
    }

    private void handleDownload(OutputStream out, String rawPath) throws IOException {
        if (rawPath == null || rawPath.trim().isEmpty()) {
            sendJson(out, 400, "{\"error\":\"missing_path\"}");
            return;
        }
        File file = new File(rawPath.trim());
        if (!file.exists() || !file.isFile()) {
            sendJson(out, 404, "{\"error\":\"file_not_found\"}");
            return;
        }
        if (!file.canRead()) {
            sendJson(out, 403, "{\"error\":\"permission_denied\"}");
            return;
        }
        String safeName = sanitizeFilename(file.getName());
        long len = file.length();
        StringBuilder hdr = new StringBuilder();
        hdr.append("HTTP/1.1 200 OK\r\n");
        hdr.append("Content-Type: application/octet-stream\r\n");
        hdr.append("Content-Disposition: attachment; filename=\"").append(safeName).append("\"\r\n");
        if (len > 0) {
            hdr.append("Content-Length: ").append(len).append("\r\n");
        }
        hdr.append("Access-Control-Allow-Origin: *\r\n");
        hdr.append("Connection: close\r\n\r\n");
        out.write(hdr.toString().getBytes(TvDiagnostics.UTF8));

        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
        } finally {
            closeQuietly(fis);
        }
    }

    /**
     * 流式打包 tv_audit_report.txt + 本机可读的核心 framework/init/updater/关键系统 APK，
     * 零临时磁盘占用，直接下载到电脑喂给 AI 反编译审计。
     */
    private void handleDumpBundle(OutputStream out) throws IOException {
        StringBuilder hdr = new StringBuilder();
        hdr.append("HTTP/1.1 200 OK\r\n");
        hdr.append("Content-Type: application/zip\r\n");
        hdr.append("Content-Disposition: attachment; filename=\"tv_system_dump.zip\"\r\n");
        hdr.append("Access-Control-Allow-Origin: *\r\n");
        hdr.append("Connection: close\r\n\r\n");
        out.write(hdr.toString().getBytes(TvDiagnostics.UTF8));
        out.flush();

        ZipOutputStream zos = new ZipOutputStream(out);
        zos.setLevel(1);
        StringBuilder manifest = new StringBuilder();
        manifest.append("=== tv_system_dump.zip manifest ===\n");
        long totalBytes = 0L;

        try {
            byte[] reportBytes = TvDiagnostics.buildFullAuditReport(appContext).getBytes(TvDiagnostics.UTF8);
            zos.putNextEntry(new ZipEntry("tv_audit_report.txt"));
            zos.write(reportBytes);
            zos.closeEntry();
            manifest.append("[INCLUDED] tv_audit_report.txt (").append(reportBytes.length).append(" bytes)\n");

            List<String> files = TvDiagnostics.discoverKeySystemFiles();
            byte[] buf = new byte[16384];
            for (String path : files) {
                File f = new File(path);
                if (!f.isFile() || !f.canRead()) {
                    manifest.append("[UNREADABLE] ").append(path).append('\n');
                    continue;
                }
                long sz = f.length();
                if (sz > MAX_BUNDLE_SINGLE_FILE) {
                    manifest.append("[SKIPPED >40MB, download individually] ").append(path)
                            .append(" (").append(sz).append(" bytes)\n");
                    continue;
                }
                if (totalBytes + sz > MAX_BUNDLE_TOTAL_BYTES) {
                    manifest.append("[SKIPPED bundle limit 120MB, download individually] ").append(path)
                            .append(" (").append(sz).append(" bytes)\n");
                    continue;
                }
                String entryName = "fs" + (path.startsWith("/") ? path : "/" + path);
                FileInputStream fis = null;
                try {
                    fis = new FileInputStream(f);
                    zos.putNextEntry(new ZipEntry(entryName));
                    int n;
                    while ((n = fis.read(buf)) != -1) {
                        zos.write(buf, 0, n);
                    }
                    zos.closeEntry();
                    totalBytes += sz;
                    manifest.append("[INCLUDED] ").append(path).append(" (").append(sz).append(" bytes)\n");
                } catch (Exception e) {
                    manifest.append("[ERROR] ").append(path).append(" -> ").append(e.getMessage()).append('\n');
                } finally {
                    closeQuietly(fis);
                }
            }

            byte[] mBytes = manifest.toString().getBytes(TvDiagnostics.UTF8);
            zos.putNextEntry(new ZipEntry("bundle_manifest.txt"));
            zos.write(mBytes);
            zos.closeEntry();

            zos.finish();
            zos.flush();
        } catch (Exception ignored) {
        }
    }

    private void serveAssetHtml(OutputStream out) throws IOException {
        InputStream in = null;
        try {
            in = appContext.getAssets().open("web_console.html");
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            byte[] data = baos.toByteArray();
            sendBytes(out, 200, "OK", "text/html; charset=utf-8", data);
        } finally {
            closeQuietly(in);
        }
    }

    private void sendEmptyCors(OutputStream out) throws IOException {
        String resp = "HTTP/1.1 204 No Content\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Content-Type, X-TV-Pin\r\n"
                + "Connection: close\r\n\r\n";
        out.write(resp.getBytes(TvDiagnostics.UTF8));
        out.flush();
    }

    private void sendJson(OutputStream out, int code, String json) throws IOException {
        sendBytes(out, code, reasonPhrase(code), "application/json; charset=utf-8", json.getBytes(TvDiagnostics.UTF8));
    }

    private void sendText(OutputStream out, int code, String reason, String contentType, String text) throws IOException {
        sendBytes(out, code, reason, contentType, text.getBytes(TvDiagnostics.UTF8));
    }

    private void sendBytes(OutputStream out, int code, String reason, String contentType, byte[] data) throws IOException {
        String hdr = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + data.length + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(TvDiagnostics.UTF8));
        out.write(data);
        out.flush();
    }

    private void sendAttachmentBytes(OutputStream out, String filename, String contentType, byte[] data) throws IOException {
        String hdr = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Disposition: attachment; filename=\"" + sanitizeFilename(filename) + "\"\r\n"
                + "Content-Length: " + data.length + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(TvDiagnostics.UTF8));
        out.write(data);
        out.flush();
    }

    private static String reasonPhrase(int code) {
        switch (code) {
            case 200: return "OK";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 413: return "Payload Too Large";
            default: return "Internal Server Error";
        }
    }

    private static String sanitizeFilename(String name) {
        if (name == null || name.isEmpty()) return "download.bin";
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String readAsciiLine(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') baos.write(b);
            if (baos.size() > 8192) break;
        }
        if (b == -1 && baos.size() == 0) return null;
        return new String(baos.toByteArray(), TvDiagnostics.UTF8);
    }

    private static byte[] readExact(InputStream in, int length) throws IOException {
        byte[] buf = new byte[length];
        int offset = 0;
        while (offset < length) {
            int n = in.read(buf, offset, length - offset);
            if (n == -1) break;
            offset += n;
        }
        if (offset == length) return buf;
        byte[] trimmed = new byte[offset];
        System.arraycopy(buf, 0, trimmed, 0, offset);
        return trimmed;
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> map = new HashMap<>();
        if (query == null || query.isEmpty()) return map;
        String[] pairs = query.split("&");
        for (String pair : pairs) {
            int idx = pair.indexOf('=');
            try {
                if (idx >= 0) {
                    String k = URLDecoder.decode(pair.substring(0, idx), "UTF-8");
                    String v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8");
                    map.put(k, v);
                } else if (!pair.isEmpty()) {
                    map.put(URLDecoder.decode(pair, "UTF-8"), "");
                }
            } catch (Exception ignored) {
            }
        }
        return map;
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }
}
