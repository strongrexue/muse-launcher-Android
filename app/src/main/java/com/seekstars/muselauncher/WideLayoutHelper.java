package com.seekstars.muselauncher;

/**
 * 旁聊宽布局（debug25 起、debug29 改按需「面板模式」）的纯计算部分，
 * 便于 JVM 单元测试。
 *
 * 背景：Muse「状态屏」（动态/审批/预定任务/身份/邮箱）网页端唯一入口
 * 是聊天列顶部正中的头像（status-avatar 组件），官方文档明示窄窗口与
 * 某些旁聊视图里头像会被隐藏，没有第二个入口。桌面端旁聊能点，是因
 * 为宽度够时头像按桌面规则渲染。故宿主侧真改布局：把 WebView 本体
 * 按 {@link #TARGET_CSS_WIDTH} 的 CSS 宽度布局、再用 View 缩放贴回
 * 屏幕，页面看到的布局视口真实变大（debug12–15 的 JS 伪装改不了
 * CSS 媒体查询看的真实布局视口，全灭）。应用/恢复的 View 操作在
 * MainActivity.updateWideLayout，本类只管判定与数值。
 *
 * debug29 方向变更（用户拍板）：旁聊常驻宽布局被否决——整个界面缩到
 * 约 1/3 没法日常用。改为按需触发的「面板模式」：旁聊平时是正常手机
 * 布局 + 原生悬浮卡显示状态；只有用户点悬浮卡时才临时切宽布局、点出
 * 原装卡打开状态屏，面板关掉后自动恢复。面板模式的状态进/出判定与
 * 「取景放大」（面板打开后把面板区域放大贴满屏幕）的换算也放在本类。
 */
public final class WideLayoutHelper {

    /**
     * 目标布局 CSS 宽度：debug25/26 用 768（Tailwind md 断点）真机实测
     * 只翻了桌面外壳、头像卡仍不渲染——它的断点比 768 更高；debug27
     * 拉到 1280 的桌面窗口档，真机实证头像卡渲染出来了且确实能点
     * （断点在 (768, 1280] 之间）；debug28 曾试 1024 探下限（未验证），
     * debug29 面板模式先用回已实证的 1280 保稳。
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
     * 宽布局应用态判据（debug25 起）：WebView 的 View 缩放被设为
     * 1/factor（用户机约 0.321，目标 1280 口径），明显小于 1 即已应用；
     * 恢复态恒为 1.0f。debug29 起 updateWideLayout 的应用态改以布局
     * 宽度为准（{@link #isWideLayoutApplied}）——取景放大时 View 缩放
     * 会被改到约 1.0，本判据只剩悬浮卡闸门等处的辅助用途。
     */
    public static boolean isWideApplied(float scaleX) {
        return scaleX < 0.999f;
    }

    /**
     * 宽布局应用态的布局宽度判据（debug29）：应用分支把 WebView 的
     * LayoutParams.width 设成明确的放大像素值（正数），恢复分支与新建
     * WebView 都是 MATCH_PARENT（-1）。取景放大只改 View 的 scale 与
     * translation、不动 LayoutParams，故面板模式全程（含取景态）本
     * 判据稳定为真，updateWideLayout 钩子重入时不会误把取景冲掉。
     */
    public static boolean isWideLayoutApplied(int layoutWidthPx) {
        return layoutWidthPx > 0;
    }

    // ---------- debug29 面板模式：状态进/出判定 ----------

    /**
     * 进入面板模式的判定（悬浮卡点击时）：当前页是真实旁聊且尚未在
     * 面板模式才进入；已在面板模式（卡本应被闸门隐藏，理论上点不到）
     * 或非真实旁聊页都不重复进入。
     */
    public static boolean shouldEnterPanelMode(String url, boolean inPanelMode) {
        return !inPanelMode && isRealThreadUrl(url);
    }

    /**
     * 面板模式的 URL 退出判定：面板模式是在某个旁聊页里进入的，页面
     * URL 的 threadId 一旦变样（跳到别的旁聊、回主页、/thread/new 等
     * threadId 为 null 的页面）即退出。状态屏是页内浮层、打开/关闭不
     * 改 URL（路径仍是原旁聊，query 不影响 threadId 解析），故同
     * threadId 的 URL 变化不退出。
     */
    public static boolean shouldExitOnUrlChange(String panelThreadId, String newUrl) {
        if (panelThreadId == null || panelThreadId.isEmpty()) return false;
        String tid = MuseUrlHelper.threadId(newUrl);
        return tid == null || !tid.equals(panelThreadId);
    }

    // ---------- debug29 取景放大：面板区域 → 贴满屏幕的变换换算 ----------

    /** 取景缩放上限：面板很窄时也不过放，避免面板内容糊成一片 */
    public static final double FRAME_SCALE_MAX = 1.6;

    /**
     * 取景后的 WebView 总缩放（替换宽布局的 1/factor）：
     * scale2 = 屏幕CSS宽 / 面板CSS宽——变换链为「页面 CSS px
     * ──×density──▶ View px ──×scale──▶ 屏幕 px」，面板要在屏幕上
     * 恰好占满屏幕宽（baseW = 屏幕CSS宽 × density），需
     * 面板宽 × density × scale2 = 屏幕CSS宽 × density，即
     * scale2 = 屏幕CSS宽 / 面板宽（面板宽约 400 CSS px、屏幕约
     * 411 CSS px 时 ≈ 1.0，即接近 1:1 原大显示）。
     * 钳制在 [1/factor, {@link #FRAME_SCALE_MAX}]：面板比布局还宽
     * 时不缩得比宽布局本身更小；面板很窄时不过放。入参非法
     * （面板宽/屏幕宽 ≤ 0）退回宽布局缩放 1/factor 本身。
     */
    public static double frameScale(double rectWidthCss, double screenCssWidth,
                                    double factor) {
        double lo = factor > 0 ? 1.0 / factor : 1.0;
        if (rectWidthCss <= 0 || screenCssWidth <= 0) return lo;
        double s = screenCssWidth / rectWidthCss;
        if (s < lo) return lo;
        if (s > FRAME_SCALE_MAX) return FRAME_SCALE_MAX;
        return s;
    }

    /**
     * 取景平移量（屏幕 px）：View 以 pivot (0,0) 缩放 scale 后，页面
     * CSS 坐标 edge 处的屏幕坐标 = edge × density × scale +
     * translation；要让面板左缘（或上缘）对齐屏幕左缘（或顶端），
     * 令其为 0，得 translation = -(edge × density × scale)。横轴传
     * rect.left、纵轴传 rect.top，公式相同。
     */
    public static float frameTranslation(double edgeCss, double scale, float density) {
        if (density <= 0f) return 0f;
        return (float) (-(edgeCss * density) * scale);
    }

    // ---------- debug32 取景自校正：面板 rect 与页签/头部并集 + 重取景判定 ----------

    /** 页签上方给头像+名字预留的头部高度（CSS px） */
    public static final int FRAME_HEADER_RESERVE_CSS = 220;

    /** 同一面板会话内最多取景次数（首次 + 有限次自校正，防抖动） */
    public static final int FRAME_MAX_COUNT = 4;

    /** rect/tabRect 变化超过此阈值（CSS px）才值得重取景/重发 */
    public static final int FRAME_CHANGE_THRESHOLD_CSS = 4;

    /** 取景矩形（CSS px），frameRectUnion 的返回值 */
    public static final class FrameRect {
        public final int l;
        public final int t;
        public final int w;
        public final int h;

        public FrameRect(int l, int t, int w, int h) {
            this.l = l;
            this.t = t;
            this.w = w;
            this.h = h;
        }
    }

    /**
     * 取景 rect = 面板 rect 与页签/头部区域的并集（debug32）。
     * debug31 真机仍只见列表中段，说明页签/头部可能落在探针报的
     * panel rect 之外（上方或左侧），宿主只按 panel rect 取景会把
     * 它裁掉。页签有效且与面板相邻/重叠时：左缘取两者最小、右缘
     * 取两者最大；上缘取 min(panelT, tabT - 头部预留)，把页签上方
     * 的头像+名字一并框进来——tabT 已在 panelT 下方足够远（≥预留）
     * 时上缘就是 panelT，不额外推高造成顶部空白。页签缺失/无效或
     * 离面板太远（疑似误认聊天内容）时原样返回 panel rect。
     */
    public static FrameRect frameRectUnion(int panelL, int panelT, int panelW, int panelH,
                                           int tabs, int tabL, int tabT, int tabW, int tabH) {
        FrameRect panel = new FrameRect(panelL, panelT, panelW, panelH);
        if (panelW <= 0 || panelH <= 0) return panel;
        if (tabs <= 0 || tabW <= 0 || tabH <= 0) return panel;
        int panelRight = panelL + panelW;
        int panelBottom = panelT + panelH;
        int tabRight = tabL + tabW;
        int tabBottom = tabT + tabH;
        // 相邻判定：页签在面板左侧最多隔 360、上方最多隔 480 才算
        // 同一面板的头部/页签栏；更远视为误认，不并入取景
        if (tabRight < panelL - 360 || tabL > panelRight + 80) return panel;
        if (tabBottom < panelT - 480 || tabT > panelBottom + 80) return panel;
        int l = Math.min(panelL, tabL);
        int r = Math.max(panelRight, tabRight);
        int t = Math.min(panelT, tabT - FRAME_HEADER_RESERVE_CSS);
        int b = Math.max(panelBottom, tabBottom);
        return new FrameRect(l, t, r - l, b - t);
    }

    /**
     * 是否需要（重新）取景（debug32）：首次必取；之后同一面板会话
     * 内最多 {@link #FRAME_MAX_COUNT} 次，且仅当并集 rect / tabRect
     * 与上次取景所用值差异超过阈值、页签数变化、或页签落在上次
     * 取景框之外时才重取。无变化不重取，防探针 rect 抖动反复缩放。
     */
    public static boolean shouldReframe(int frameCount,
                                        int lastL, int lastT, int lastW, int lastH,
                                        int lastTabs, int lastTabL, int lastTabT,
                                        int lastTabW, int lastTabH,
                                        FrameRect next, int nextTabs,
                                        int nextTabL, int nextTabT,
                                        int nextTabW, int nextTabH) {
        if (next == null || next.w <= 0 || next.h <= 0) return false;
        if (frameCount <= 0) return true;
        if (frameCount >= FRAME_MAX_COUNT) return false;
        int th = FRAME_CHANGE_THRESHOLD_CSS;
        if (Math.abs(next.l - lastL) > th || Math.abs(next.t - lastT) > th
                || Math.abs(next.w - lastW) > th || Math.abs(next.h - lastH) > th) {
            return true;
        }
        if (nextTabs != lastTabs) return true;
        if (Math.abs(nextTabL - lastTabL) > th || Math.abs(nextTabT - lastTabT) > th
                || Math.abs(nextTabW - lastTabW) > th || Math.abs(nextTabH - lastTabH) > th) {
            return true;
        }
        // 页签落在上次取景框之外（左/上/右；纵向下缘面板本身很高不判）
        if (nextTabs > 0 && nextTabW > 0 && nextTabH > 0) {
            if (nextTabL < lastL - th || nextTabT < lastT - th
                    || nextTabL + nextTabW > lastL + lastW + th) {
                return true;
            }
        }
        return false;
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
