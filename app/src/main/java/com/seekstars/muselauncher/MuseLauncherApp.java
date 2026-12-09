package com.seekstars.muselauncher;

import android.app.Application;
import android.util.Log;

import com.norman.webviewup.lib.WebViewUpgrade;
import com.norman.webviewup.lib.source.UpgradeSource;

/**
 * 自定义 Application：唯一职责是在任何 WebView 创建之前换 WebView 内核。
 *
 * WebView 在进程内第一次创建时就绑定 provider，之后换内核只能冷重启，所以
 * hook 必须放在这里（MainActivity.onCreate 之前，且全仓库没有任何更早创建
 * WebView 的地方）。已选内核时每次启动都调一次 upgrade()：下载过的内核走
 * 库内缓存短路，已装 Chrome 当内核时只是解析包信息，开销很小。
 * 单进程应用（manifest 无 android:process），不需要区分进程。
 *
 * hook 失败绝不能导致启动崩溃：全部 try/catch，失败时 MainActivity 的
 * MULTI_PROFILE 关卡会拦住并给出首跑流程。
 *
 * 启动崩溃断循环（2026-12-09 白屏闪退修复）：换核后的新内核在鸿蒙上建
 * WebView 可能原生崩溃，且崩溃发生在 MainActivity 画内容之前（白屏）。
 * 所以这里在换核前写启动标记，MainActivity 首页面加载完成时清掉；下次
 * 启动发现标记还在，说明上次没跑到首页面就死了，直接进安全模式（跳过换
 * 核钩子、系统内核 114 单账号打开），不再重复撞墙。Java 未捕获异常另外
 * 写一份堆栈到 kernel/last_crash.txt 供排查；原生崩溃抓不到堆栈，靠标
 * 记断循环。
 */
public class MuseLauncherApp extends Application {

    private static final String TAG = "MuseLauncherApp";

    @Override
    public void onCreate() {
        super.onCreate();
        installCrashCapture();
        boolean crashedLastTime = KernelStore.hasStartupMarker(this);
        boolean safeMode = crashedLastTime || KernelStore.isSafeMode(this);
        if (safeMode) {
            // 上次启动崩溃过，或已在安全模式：跳过换核钩子，不写新标记。
            // 安全模式本身崩了也不会循环，因为 safeMode 位一直置位，
            // 直到用户在弹窗里点“重试内核”或一次正常启动成功把它清掉。
            KernelStore.setSafeMode(this, true);
            Log.w(TAG, "safe mode: skip kernel upgrade (crashedLastTime=" + crashedLastTime + ")");
            return;
        }
        KernelStore.writeStartupMarker(this);
        try {
            UpgradeSource source = KernelStore.toUpgradeSource(this);
            if (source != null) {
                WebViewUpgrade.upgrade(source);
            }
        } catch (Throwable t) {
            // 钩子在鸿蒙 4.2 上是否生效未经实测；失败只记日志，不阻断启动。
            Log.w(TAG, "WebView kernel upgrade failed at startup", t);
        }
    }

    /** 抓 Java 未捕获异常写文件，再交给原来的 handler（不吞崩溃）。 */
    private void installCrashCapture() {
        final Thread.UncaughtExceptionHandler prev =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, t) -> {
            try {
                KernelStore.writeLastCrash(this, t);
            } catch (Throwable ignored) {
            }
            if (prev != null) {
                prev.uncaughtException(thread, t);
            }
        });
    }
}
