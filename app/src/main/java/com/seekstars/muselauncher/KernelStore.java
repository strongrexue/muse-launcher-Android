package com.seekstars.muselauncher;

import android.content.Context;
import android.content.SharedPreferences;

import com.norman.webviewup.lib.source.UpgradeDownloadSource;
import com.norman.webviewup.lib.source.UpgradePackageSource;
import com.norman.webviewup.lib.source.UpgradeSource;

/**
 * WebView 内核选择持久化（WebViewUpgrade）。
 *
 * 背景：华为 WebView 停在 114，低于多账号隔离要求的 115，系统开发者选项又不让
 * 切实现。WebViewUpgrade 在本 App 内 hook WebView provider 解析链，换用
 * Google WebView 122 内核；只影响本 App，不动系统 WebView、不影响其他 App。
 *
 * 关键约束（库的铁律）：hook 必须在进程内第一次创建 WebView 之前执行，之后换
 * 内核只能冷重启。所以 MuseLauncherApp.onCreate 每次启动都按这里存的选择调
 * 一次 upgrade()：已下载过的内核走库内缓存短路（不再重新下载），已装 Chrome
 * 当内核时只是解析一次包信息，两者开销都很小。
 *
 * 内核目标锁定 122.0.6261.64，不要追新：127 的 Trichrome 分包结构会在华为/
 * 三星上抛 MissingWebViewPackageException。下载源是第三方归档仓库
 * JonaNorman/WebViewPackage（GitHub Releases 直链），不是 Google 官方。
 */
public class KernelStore {

    public static final int KIND_NONE = 0;
    /** 用手机上已安装的 Chrome 当内核（零下载，首选；必须是单体完整 APK） */
    public static final int KIND_CHROME_PACKAGE = 1;
    /** 下载 Google WebView 内核 APK（Chrome 不可用/分包安装时回落） */
    public static final int KIND_DOWNLOAD_GOOGLE = 2;

    public static final String CHROME_PACKAGE = "com.android.chrome";

    public static final String GOOGLE_122_VERSION = "122.0.6261.64";
    public static final String GOOGLE_122_URL =
            "https://github.com/JonaNorman/WebViewPackage/releases/download/google/122.0.6261.64_min26_arm32+64.apk";

    private static final String PREFS = "kernel_store";
    private static final String KEY_KIND = "kernel_kind";
    private static final String KEY_VERSION = "kernel_version";

    private KernelStore() {
    }

    public static int getKind(Context ctx) {
        return prefs(ctx).getInt(KEY_KIND, KIND_NONE);
    }

    public static String getVersion(Context ctx) {
        return prefs(ctx).getString(KEY_VERSION, "");
    }

    public static void selectChromePackage(Context ctx) {
        prefs(ctx).edit()
                .putInt(KEY_KIND, KIND_CHROME_PACKAGE)
                .putString(KEY_VERSION, GOOGLE_122_VERSION)
                .apply();
    }

    public static void selectDownloadGoogle(Context ctx) {
        prefs(ctx).edit()
                .putInt(KEY_KIND, KIND_DOWNLOAD_GOOGLE)
                .putString(KEY_VERSION, GOOGLE_122_VERSION)
                .apply();
    }

    public static void clear(Context ctx) {
        prefs(ctx).edit().clear().apply();
    }

    /**
     * 按当前选择构造一个全新的 UpgradeSource（每次调用都新建实例）。
     * 必须新建：UpgradeSource 会缓存上一次的失败，复用旧实例重试会直接回调失败。
     * 无选择时返回 null，调用方不做任何事。
     */
    public static UpgradeSource toUpgradeSource(Context ctx) {
        switch (getKind(ctx)) {
            case KIND_CHROME_PACKAGE:
                return new UpgradePackageSource(ctx, CHROME_PACKAGE);
            case KIND_DOWNLOAD_GOOGLE:
                return new UpgradeDownloadSource(ctx, GOOGLE_122_URL);
            default:
                return null;
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
