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
 */
public class MuseLauncherApp extends Application {

    private static final String TAG = "MuseLauncherApp";

    @Override
    public void onCreate() {
        super.onCreate();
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
}
