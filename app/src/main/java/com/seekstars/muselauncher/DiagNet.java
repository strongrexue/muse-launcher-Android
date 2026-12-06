package com.seekstars.muselauncher;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/**
 * 当前网络类型的小工具（诊断专用）：区分 WiFi / 移动数据 / 以太网 / 其他 / 无网络。
 * 流量模式下代理超时的排查第一步就是确认检测发生在哪种网络上，诊断页打开与
 * 每次检测开始时各记一行。只读 ConnectivityManager，不改任何网络状态。
 */
public final class DiagNet {

    private DiagNet() {
    }

    /** 当前默认网络的类型名（中文，供日志直接使用） */
    public static String describe(Context ctx) {
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return "未知（无 ConnectivityManager）";
            Network network = cm.getActiveNetwork();
            if (network == null) return "无网络";
            NetworkCapabilities cap = cm.getNetworkCapabilities(network);
            if (cap == null) return "未知";
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "WiFi";
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "移动数据";
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "以太网";
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "VPN";
            return "其他";
        } catch (Exception e) {
            return "未知（" + e.getClass().getSimpleName() + "）";
        }
    }

    /** 记一行当前网络类型到诊断日志 */
    public static void logNow(Context ctx) {
        DiagLog.log("Diag", "网络类型: " + describe(ctx));
    }
}
