package com.seekstars.muselauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.norman.webviewup.lib.source.UpgradeFileSource;
import com.norman.webviewup.lib.source.UpgradePackageSource;
import com.norman.webviewup.lib.source.UpgradeSource;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * WebView 内核选择持久化（WebViewUpgrade）。
 *
 * 背景：华为 WebView 停在 114，低于多账号隔离要求的 115，系统开发者选项又不让
 * 切实现。WebViewUpgrade 在本 App 内 hook WebView provider 解析链，换用
 * Google WebView 122 内核；只影响本 App，不动系统 WebView、不影响其他 App。
 *
 * 关键约束（库的铁律）：hook 必须在进程内第一次创建 WebView 之前执行，之后换
 * 内核只能冷重启。所以 MuseLauncherApp.onCreate 每次启动都按这里存的选择调
 * 一次 upgrade()：已下载过的内核走 UpgradeFileSource（本地文件，库内短路），
 * 已装 Chrome 当内核时只是解析一次包信息，两者开销都很小。
 *
 * 注意：库 0.1.0 没有 UpgradeDownloadSource/RestartUtil 这两个类（以 AAR 实测
 * 为准，之前写错的引用导致 CI 编译失败），下载和冷重启都由本 App 自己实现：
 * 下载走 HttpURLConnection（断点续传）+ UpgradeFileSource，重启走启动页
 * Intent + killProcess。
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
    /**
     * 安全模式：上次启动在换核/建 WebView 时崩溃，认为新内核在本机不可用。
     * 置位后 Application 跳过换核钩子，MainActivity 以系统内核 114 单账号
     * （默认 Profile，不做账号隔离）打开；用户在弹窗里点“重试内核”可清掉
     * 本位并冷重启再试一次。正常启动成功（首页面加载完成）时自动清掉。
     */
    private static final String KEY_SAFE_MODE = "kernel_safe_mode";

    public static boolean isSafeMode(Context ctx) {
        return prefs(ctx).getBoolean(KEY_SAFE_MODE, false);
    }

    public static void setSafeMode(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY_SAFE_MODE, on).apply();
    }

    public static void clearSafeMode(Context ctx) {
        prefs(ctx).edit().remove(KEY_SAFE_MODE).apply();
    }

    /**
     * 启动崩溃标记：正常启动时在换核钩子前写下，首页面加载完成时清掉。
     * 下次启动发现标记还在，说明上次启动没跑到首页面加载完成就死了（Java
     * 异常或 native 崩溃），直接进安全模式，不再重复换核撞墙。
     * 原生崩溃抓不到堆栈，但这个标记跨进程能看到，所以能断循环。
     */
    public static File getStartupMarkerFile(Context ctx) {
        return new File(ctx.getFilesDir(), "kernel/startup_marker");
    }

    public static boolean hasStartupMarker(Context ctx) {
        return getStartupMarkerFile(ctx).exists();
    }

    public static void writeStartupMarker(Context ctx) {
        try {
            File f = getStartupMarkerFile(ctx);
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(String.valueOf(System.currentTimeMillis()).getBytes());
            }
        } catch (IOException ignored) {
        }
    }

    public static void clearStartupMarker(Context ctx) {
        try {
            File f = getStartupMarkerFile(ctx);
            if (f.exists()) f.delete();
        } catch (Exception ignored) {
        }
    }

    /** 上次 Java 未捕获异常的堆栈（原生崩溃写不到这里，靠启动标记断循环）。 */
    public static File getLastCrashFile(Context ctx) {
        return new File(ctx.getFilesDir(), "kernel/last_crash.txt");
    }

    public static void writeLastCrash(Context ctx, Throwable t) {
        try {
            File f = getLastCrashFile(ctx);
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            StringBuilder sb = new StringBuilder();
            sb.append("time=").append(System.currentTimeMillis()).append('\n');
            sb.append(Log.getStackTraceString(t));
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(sb.toString().getBytes());
            }
        } catch (Exception ignored) {
        }
    }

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
                // 库 0.1.0 没有下载源：APK 须由本 App 先下载到文件，再走 UpgradeFileSource。
                // 未下载完时返回 null（Application 启动时不做任何事，首跑弹窗继续走下载流程）。
                return isDownloaded(ctx) ? new UpgradeFileSource(ctx, getDownloadedApkFile(ctx)) : null;
            default:
                return null;
        }
    }

    /** 下载进度回调（0..1；是否在主线程由调用方保证）。 */
    public interface DownloadProgressListener {
        void onProgress(float percent);
    }

    /** 已下载好的 Google 内核 APK 位置（App 私有目录，不会被系统清理）。 */
    public static File getDownloadedApkFile(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "kernel");
        return new File(dir, "google-webview-" + GOOGLE_122_VERSION + ".apk");
    }

    /** 是否已下载完整（>1MB 即认为有效；断点续传的临时文件不算）。 */
    public static boolean isDownloaded(Context ctx) {
        File f = getDownloadedApkFile(ctx);
        return f.exists() && f.length() > 1024 * 1024;
    }

    /**
     * 自己下载 Google 内核 APK（库 0.1.0 没有 UpgradeDownloadSource）。
     * 必须在后台线程调用。支持断点续传：临时文件存在时用 Range 续下；服务器
     * 不支持 Range 时从头下。下载完把临时文件重命名为目标文件。
     */
    public static void downloadGoogleKernel(Context ctx, DownloadProgressListener listener) throws IOException {
        File target = getDownloadedApkFile(ctx);
        File dir = target.getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        File tmp = new File(dir, target.getName() + ".tmp");
        long downloaded = tmp.exists() ? tmp.length() : 0;
        HttpURLConnection conn = (HttpURLConnection) new URL(GOOGLE_122_URL).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", "MuseLauncher");
        if (downloaded > 0) conn.setRequestProperty("Range", "bytes=" + downloaded + "-");
        conn.connect();
        int code = conn.getResponseCode();
        long total;
        if (code == HttpURLConnection.HTTP_PARTIAL) {
            total = downloaded + conn.getContentLength();
        } else if (code == HttpURLConnection.HTTP_OK) {
            downloaded = 0;
            total = conn.getContentLength();
            if (tmp.exists()) tmp.delete();
        } else {
            conn.disconnect();
            throw new IOException("download failed: HTTP " + code);
        }
        if (listener != null) listener.onProgress(total > 0 ? (float) downloaded / total : 0f);
        try (InputStream in = conn.getInputStream();
             FileOutputStream out = new FileOutputStream(tmp, downloaded > 0)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                downloaded += n;
                if (listener != null && total > 0) listener.onProgress((float) downloaded / total);
            }
        } finally {
            conn.disconnect();
        }
        if (total > 0 && downloaded < total) {
            throw new IOException("download incomplete: " + downloaded + "/" + total);
        }
        if (target.exists()) target.delete();
        if (!tmp.renameTo(target)) {
            throw new IOException("cannot move downloaded apk into place");
        }
        if (listener != null) listener.onProgress(1f);
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
