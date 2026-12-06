package com.seekstars.muselauncher;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;

/**
 * 诊断日志（纯 Java、无 Android 依赖，可单元测试）。
 *
 * 线程安全的内存环形缓冲：最多保留最近 {@link #CAPACITY} 行，满了淘汰最旧。
 * 每行格式固定为 {@code HH:mm:ss.SSS [标签] 内容}，供诊断页展示/复制后截图排查。
 *
 * 启用口径：仅诊断构建（BuildConfig.DIAG=true）才有调用方写入；正式版所有打点
 * 都被 BuildConfig.DIAG 守卫，本类在正式版只是躺着不用，不改变任何行为。
 *
 * 红线：调用方绝不许把代理账号/密码写进来——只许 scheme、host、port 与
 * 「带认证:是/否」。本类只负责存取，不做内容过滤，脱敏责任在各打点处
 * （统一走 ProxyChecker.describe / LocalProxyBridge.Upstream.describe）。
 */
public final class DiagLog {

    /** 环形缓冲容量（行） */
    static final int CAPACITY = 300;

    private static final Deque<String> LINES = new ArrayDeque<>(CAPACITY);
    // SimpleDateFormat 非线程安全：只在 synchronized 方法内用，天然互斥
    private static final SimpleDateFormat TS_FORMAT =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);

    private DiagLog() {
    }

    /** 追加一行（时间戳取当前时刻） */
    public static void log(String tag, String msg) {
        logAt(System.currentTimeMillis(), tag, msg);
    }

    static synchronized void logAt(long epochMs, String tag, String msg) {
        while (LINES.size() >= CAPACITY) {
            LINES.pollFirst();
        }
        LINES.addLast(formatLine(epochMs, tag, msg));
    }

    /** 一行的定版格式：{@code HH:mm:ss.SSS [tag] msg} */
    static String formatLine(long epochMs, String tag, String msg) {
        String ts;
        synchronized (DiagLog.class) {
            ts = TS_FORMAT.format(new Date(epochMs));
        }
        return ts + " [" + (tag == null ? "" : tag) + "] " + (msg == null ? "" : msg);
    }

    /** 全部日志的快照（每行一条、换行连接），无日志时返回空串 */
    public static synchronized String snapshot() {
        return String.join("\n", LINES);
    }

    /** 清空全部日志 */
    public static synchronized void clear() {
        LINES.clear();
    }

    /** 当前行数（测试与诊断页状态展示用） */
    public static synchronized int size() {
        return LINES.size();
    }
}
