package com.seekstars.muselauncher;

/**
 * 旁聊宽布局（debug25）的纯计算部分，便于 JVM 单元测试。
 *
 * 背景：Muse「状态屏」（动态/审批/预定任务/身份/邮箱）网页端唯一入口
 * 是聊天列顶部正中的头像（status-avatar 组件），官方文档明示窄窗口与
 * 某些旁聊视图里头像会被隐藏，没有第二个入口。桌面端旁聊能点，是因
 * 为宽度够时头像按桌面规则渲染——harvest 抓到的头像祖先链带 Tailwind
 * `md:` 类，md 断点 = 768 CSS px。故宿主侧真改布局：旁聊页把 WebView
 * 本体按 {@link #TARGET_CSS_WIDTH} 的 CSS 宽度布局、再用 View 缩放贴
 * 回屏幕，页面看到的布局视口真实变大（debug12–15 的 JS 伪装改不了
 * CSS 媒体查询看的真实布局视口，全灭）。应用/恢复的 View 操作在
 * MainActivity.updateWideLayout，本类只管判定与数值。
 */
public final class WideLayoutHelper {

    /**
     * 目标布局 CSS 宽度：debug25/26 用 768（Tailwind md 断点）真机实测
     * 只翻了桌面外壳、头像卡仍不渲染——它的断点比 768 更高；debug27
     * 直接拉到 1280 的桌面窗口档，一次到位验证头像卡出不出来。
     */
    public static final int TARGET_CSS_WIDTH = 1280;

    private WideLayoutHelper() {
    }

    /**
     * 真实旁聊页判定：复用 {@link MuseUrlHelper#threadId}（muse.ai 的
     * /thread/<id> 才有值），排除 null 与新建页 "new"。与悬浮卡显示
     * 条件同口径，不另造判定。
     */
    public static boolean isRealThreadUrl(String url) {
        String tid = MuseUrlHelper.threadId(url);
        return tid != null && !"new".equals(tid);
    }

    /** 当前布局 CSS 宽度 = 视口像素宽 / density；入参非法返回 0 */
    public static double cssWidthNow(int viewportWidthPx, float density) {
        if (viewportWidthPx <= 0 || density <= 0f) return 0;
        return viewportWidthPx / (double) density;
    }

    /**
     * WebView 本体需要放大的倍数：当前 CSS 宽不足目标时为
     * TARGET / cssWidthNow（>1），已够宽或入参非法时为 1.0（不处理、
     * 绝不缩小）。
     */
    public static double computeFactor(int viewportWidthPx, float density) {
        double css = cssWidthNow(viewportWidthPx, density);
        if (css <= 0 || css >= TARGET_CSS_WIDTH) return 1.0;
        return TARGET_CSS_WIDTH / css;
    }

    /** 放大后的布局像素尺寸 = base * factor 四舍五入；factor ≤ 1 或 base ≤ 0 时原样返回 */
    public static int scaledSize(int basePx, double factor) {
        if (basePx <= 0 || factor <= 1.0) return basePx;
        return (int) Math.round(basePx * factor);
    }

    /** 贴回屏幕的 View 缩放 = factor 倒数；factor ≤ 1 时 1.0f */
    public static float viewScale(double factor) {
        if (factor <= 1.0) return 1.0f;
        return (float) (1.0 / factor);
    }

    /**
     * 宽布局应用态判据（debug25 起，MainActivity.updateWideLayout 的状态
     * 唯一来源）：WebView 的 View 缩放被设为 1/factor（用户机约 0.54），
     * 明显小于 1 即已应用；恢复态恒为 1.0f。
     */
    public static boolean isWideApplied(float scaleX) {
        return scaleX < 0.999f;
    }

    /**
     * debug26 闸门：宽布局生效时原生悬浮卡必须隐藏——宽布局下真卡已在
     * 页内顶部正中渲染，悬浮卡恰好同位压在它上面（topMargin 6dp +
     * elevation + bringToFront），会把用户点真卡的点击吃掉（debug25
     * 真机实测：卡出来了、点它没反应）。判定只看宽布局状态，不依赖
     * 探针 nativeCard（它在 debug25 真机上没生效）。
     */
    public static boolean shouldHideCard(boolean wideApplied) {
        return wideApplied;
    }

    /** 宽布局时的文字缩放（%）：debug27 布局撑到 1280、scale 约 0.32，文字放大提到 150 补偿（debug26 为 768/125） */
    public static final int TEXT_ZOOM_WIDE = 150;

    /** 正常（非宽布局）文字缩放（%），恢复分支用 */
    public static final int TEXT_ZOOM_NORMAL = 100;

    /** updateWideLayout 应用分支取 {@link #TEXT_ZOOM_WIDE}、恢复分支取 {@link #TEXT_ZOOM_NORMAL} */
    public static int textZoomFor(boolean wide) {
        return wide ? TEXT_ZOOM_WIDE : TEXT_ZOOM_NORMAL;
    }
}
