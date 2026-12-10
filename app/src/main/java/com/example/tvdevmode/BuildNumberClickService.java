package com.example.tvdevmode;

import android.accessibilityservice.AccessibilityService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/**
 * 在“关于设备”页面里自动连点“版本号 / Build number”7 次。
 * 仅在设置/关于页面内触发，不在本应用、无障碍设置或桌面里误滚、误点。
 */
public class BuildNumberClickService extends AccessibilityService {

    private static final int TARGET_CLICKS = 7;
    private static final long CLICK_INTERVAL = 500L;
    private static final long SCAN_INTERVAL = 900L;
    private static final long DONE_COOLDOWN = 60_000L;
    private static final long ABOUT_REQUEST_WINDOW_MS = 45_000L;
    private static final int MAX_SCROLL_ATTEMPTS = 10;

    private static volatile long aboutRequestedUntil = 0L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int clicks = 0;
    private int scrollAttempts = 0;
    private boolean ticking = false;
    private long cooldownUntil = 0L;
    private String lastPkg = "";

    static void markAboutRequested() {
        aboutRequestedUntil = SystemClock.uptimeMillis() + ABOUT_REQUEST_WINDOW_MS;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        toast(getString(R.string.acc_connected));
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (SystemClock.uptimeMillis() < cooldownUntil) return;
        if (event != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence pkg = event.getPackageName();
            String pkgStr = pkg != null ? pkg.toString() : "";
            if (!pkgStr.equals(lastPkg)) {
                lastPkg = pkgStr;
                scrollAttempts = 0;
            }
        }
        if (!ticking) {
            ticking = true;
            handler.postDelayed(this::tick, 900L);
        }
    }

    @Override
    public void onInterrupt() {
        ticking = false;
        handler.removeCallbacksAndMessages(null);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
    }

    private void tick() {
        ticking = false;
        long now = SystemClock.uptimeMillis();
        if (now < cooldownUntil) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            if (now < aboutRequestedUntil) {
                schedule(SCAN_INTERVAL);
            }
            return;
        }

        CharSequence rootPkg = root.getPackageName();
        if (rootPkg != null && getPackageName().equals(rootPkg.toString())) {
            return;
        }

        if (!isEligibleWindow(root, now)) {
            return;
        }

        NodeTarget target = findBuildRow(root);
        if (target == null) {
            if (!isOwnServiceSettingsScreen(root)
                    && shouldAutoScroll(root, now)
                    && scrollAttempts < MAX_SCROLL_ATTEMPTS) {
                if (scrollForward(root)) {
                    scrollAttempts++;
                    schedule(SCAN_INTERVAL);
                }
            } else if (now < aboutRequestedUntil && !isOwnServiceSettingsScreen(root)) {
                schedule(SCAN_INTERVAL);
            }
            return;
        }

        scrollAttempts = 0;
        if (clicks == 0 && DevModeCompat.isDevelopmentEnabled(this)) {
            toast(getString(R.string.dev_already_enabled));
            cooldownUntil = now + DONE_COOLDOWN;
            return;
        }

        boolean clicked = target.clickNode.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        if (!clicked && target.textNode != target.clickNode) {
            clicked = target.textNode.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        if (!clicked) {
            schedule(SCAN_INTERVAL);
            return;
        }

        clicks++;
        toast(getString(R.string.click_progress, clicks, TARGET_CLICKS));

        if (clicks >= TARGET_CLICKS || (clicks >= 2 && DevModeCompat.isDevelopmentEnabled(this))) {
            clicks = 0;
            handler.postDelayed(() -> {
                boolean enabled = DevModeCompat.isDevelopmentEnabled(this);
                toast(enabled ? getString(R.string.dev_enabled) : getString(R.string.dev_unknown));
            }, 250L);
            cooldownUntil = SystemClock.uptimeMillis() + DONE_COOLDOWN;
        } else {
            schedule(CLICK_INTERVAL);
        }
    }

    private void schedule(long delay) {
        if (SystemClock.uptimeMillis() < cooldownUntil) return;
        ticking = true;
        handler.postDelayed(this::tick, delay);
    }

    private boolean isEligibleWindow(AccessibilityNodeInfo root, long now) {
        if (now < aboutRequestedUntil) return true;
        CharSequence pkg = root.getPackageName();
        if (pkg != null) {
            String p = pkg.toString().toLowerCase(Locale.ROOT);
            if (p.contains("setting") || p.contains("about") || p.contains("systeminfo")) {
                return true;
            }
        }
        return looksLikeAboutPage(root);
    }

    private boolean shouldAutoScroll(AccessibilityNodeInfo root, long now) {
        return looksLikeAboutPage(root) || now < aboutRequestedUntil;
    }

    private boolean isOwnServiceSettingsScreen(AccessibilityNodeInfo root) {
        return containsAnyText(root, new String[]{
                "自动点击版本号", "TV 开发者模式"
        });
    }

    private boolean looksLikeAboutPage(AccessibilityNodeInfo root) {
        return containsAnyText(root, new String[]{
                "关于", "about", "设备型号", "型号", "model",
                "android 版本", "android version", "android tv",
                "序列号", "serial", "内核", "kernel", "法律信息", "legal"
        });
    }

    private boolean containsAnyText(AccessibilityNodeInfo root, String[] terms) {
        for (String term : terms) {
            List<AccessibilityNodeInfo> found = root.findAccessibilityNodeInfosByText(term);
            if (found != null && !found.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static final class NodeTarget {
        final AccessibilityNodeInfo clickNode;
        final AccessibilityNodeInfo textNode;

        NodeTarget(AccessibilityNodeInfo clickNode, AccessibilityNodeInfo textNode) {
            this.clickNode = clickNode;
            this.textNode = textNode;
        }
    }

    /** 在节点树里找“版本号 / Build number”这一行，并返回可点击的节点。 */
    private NodeTarget findBuildRow(AccessibilityNodeInfo root) {
        String[] needles = {
                "build number", "版本号", "内部版本号", "版本號碼", "建置編號",
                "os build", "操作系统版本", "build"
        };
        for (String needle : needles) {
            List<AccessibilityNodeInfo> found = root.findAccessibilityNodeInfosByText(needle);
            if (found == null) continue;
            for (AccessibilityNodeInfo node : found) {
                String s = extractLabel(node);
                if (s == null || !isBuildLabel(s)) continue;
                AccessibilityNodeInfo clickable = clickableSelfOrAncestor(node);
                if (clickable != null) {
                    return new NodeTarget(clickable, node);
                }
                AccessibilityNodeInfo focusable = focusableSelfOrAncestor(node);
                if (focusable != null) {
                    return new NodeTarget(focusable, node);
                }
            }
        }
        return null;
    }

    private String extractLabel(AccessibilityNodeInfo node) {
        CharSequence text = node.getText();
        if (text == null) {
            text = node.getContentDescription();
        }
        if (text == null) return null;
        return text.toString().trim().toLowerCase(Locale.ROOT);
    }

    private boolean isBuildLabel(String s) {
        if (s.isEmpty() || s.length() > 32) return false;
        if (s.contains("自动") || s.contains("点击") || s.contains("开启") || s.contains("打开")
                || s.contains("android version") || s.contains("android 版本")
                || s.contains("kernel") || s.contains("内核")
                || s.contains("baseband") || s.contains("基带")
                || s.contains("security patch") || s.contains("安全补丁")
                || s.contains("fingerprint")) {
            return false;
        }
        return s.contains("build number")
                || s.equals("build")
                || s.contains("os build")
                || s.contains("版本号")
                || s.contains("版本號碼")
                || s.contains("建置編號")
                || s.contains("操作系统版本")
                || s.contains("build");
    }

    private AccessibilityNodeInfo clickableSelfOrAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        while (cur != null) {
            if (cur.isClickable()) return cur;
            cur = cur.getParent();
        }
        return null;
    }

    private AccessibilityNodeInfo focusableSelfOrAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        while (cur != null) {
            if (cur.isFocusable()) return cur;
            cur = cur.getParent();
        }
        return null;
    }

    private boolean scrollForward(AccessibilityNodeInfo node) {
        if (node == null) return false;
        if (node.isScrollable()) {
            if (node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                return true;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (scrollForward(node.getChild(i))) {
                return true;
            }
        }
        return false;
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
