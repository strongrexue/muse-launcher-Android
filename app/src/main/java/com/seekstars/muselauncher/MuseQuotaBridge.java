package com.seekstars.muselauncher;

import android.webkit.JavascriptInterface;

/**
 * 额度探针的结果桥（注入名 MuseQuota）：页内探针脚本读完设置对话框文本后经此回传。
 * 只挂在探针专用的临时隐藏 WebView 上，绝不挂主 WebView。
 *
 * 本类必须是 public：JavaBridge 通过反射调用 @JavascriptInterface 方法，
 * 非 public 类在个别 Android 版本上会抛 IllegalAccessException 导致回传静默失败
 * （v1.5.9 时它是 MainActivity 的 private 内部类，属隐患，故独立成 public 类）。
 */
public final class MuseQuotaBridge {

    /** 回传监听（在 JavaBridge 线程上回调，实现方负责切回主线程） */
    public interface Listener {
        void onQuotaResult(long accountId, String json);
    }

    private final long accountId;
    private final Listener listener;

    public MuseQuotaBridge(long accountId, Listener listener) {
        this.accountId = accountId;
        this.listener = listener;
    }

    @JavascriptInterface
    public void onQuotaResult(String json) {
        Listener l = listener;
        if (l != null) {
            l.onQuotaResult(accountId, json);
        }
    }
}
