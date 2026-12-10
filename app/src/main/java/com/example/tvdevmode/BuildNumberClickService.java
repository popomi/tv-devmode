package com.example.tvdevmode;

import android.accessibilityservice.AccessibilityService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.List;

/**
 * 在“关于设备”页面里自动连点“版本号 / Build number”7 次。
 * 只有在窗口里出现版本号行时才会动作，其它页面不碰。
 */
public class BuildNumberClickService extends AccessibilityService {

    private static final int TARGET_CLICKS = 7;
    private static final long CLICK_INTERVAL = 500L;
    private static final long SCAN_INTERVAL = 900L;
    private static final long DONE_COOLDOWN = 60_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int clicks = 0;
    private boolean ticking = false;
    private long cooldownUntil = 0L;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        toast(getString(R.string.acc_connected));
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (SystemClock.uptimeMillis() < cooldownUntil) return;
        if (!ticking) {
            ticking = true;
            handler.postDelayed(this::tick, 1000L);
        }
    }

    @Override
    public void onInterrupt() {
    }

    private void tick() {
        ticking = false;
        if (SystemClock.uptimeMillis() < cooldownUntil) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            schedule(SCAN_INTERVAL);
            return;
        }

        AccessibilityNodeInfo row = findBuildRow(root);
        if (row == null) {
            scrollForward(root); // 版本号可能在列表底部，没找到就往下滚
            schedule(SCAN_INTERVAL);
            return;
        }

        row.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        clicks++;
        toast(getString(R.string.click_progress, clicks, TARGET_CLICKS));

        if (clicks >= TARGET_CLICKS) {
            clicks = 0;
            boolean enabled = isDevelopmentEnabled();
            toast(enabled ? getString(R.string.dev_enabled) : getString(R.string.dev_unknown));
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

    /** 在节点树里找“版本号 / Build number”这一行，并返回可点击的节点。 */
    private AccessibilityNodeInfo findBuildRow(AccessibilityNodeInfo root) {
        String[] needles = {"build number", "版本号", "build"};
        for (String needle : needles) {
            List<AccessibilityNodeInfo> found = root.findAccessibilityNodeInfosByText(needle);
            if (found == null) continue;
            for (AccessibilityNodeInfo node : found) {
                CharSequence text = node.getText();
                if (text == null) continue;
                String s = text.toString().toLowerCase();
                if (!(s.contains("build") || s.contains("版本号"))) continue;
                AccessibilityNodeInfo clickable = clickableSelfOrAncestor(node);
                if (clickable != null) return clickable;
            }
        }
        return null;
    }

    private AccessibilityNodeInfo clickableSelfOrAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        while (cur != null) {
            if (cur.isClickable()) return cur;
            cur = cur.getParent();
        }
        return null;
    }

    private boolean scrollForward(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo scrollable = findScrollable(root);
        return scrollable != null
                && scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
    }

    private AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo result = findScrollable(node.getChild(i));
            if (result != null) return result;
        }
        return null;
    }

    private boolean isDevelopmentEnabled() {
        try {
            return Settings.Global.getInt(getContentResolver(),
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
        } catch (Exception e) {
            return false;
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
