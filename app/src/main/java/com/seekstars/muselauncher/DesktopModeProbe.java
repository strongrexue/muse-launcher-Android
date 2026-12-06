package com.seekstars.muselauncher;

/**
 * 桌面模式探针（仅诊断构建 BuildConfig.DIAG 使用，正式版零调用、零行为变化）。
 *
 * 背景：动态头像状态卡（group/status-avatar，媒体 class hatch-muse-charm-media）
 * 在主会话页（muse.ai/）正常渲染，但在旁聊页（muse.ai/thread/&lt;id&gt;）的 DOM
 * 里完全不存在（debug11 的 StatusCardProbe 实测，含 shadow DOM 深搜 + 顶部浮层
 * 清单）。PC 端旁聊却有此卡，推测页面按客户端环境（布局宽度 / UA 等）决定不
 * 渲染。本探针就是去验证这一推测：把当前账号 WebView 临时切成桌面环境（桌面
 * UA + 宽视口 + 概览模式），重载旁聊页，等渲染后自动跑一次 StatusCardProbe
 * 扫描——卡若出现，说明门控条件就是这几项，正式版可按同样条件放行。
 *
 * 交互：DIAG 浮动按钮「测桌面渲染」（MainActivity，与「抓滚动」「抓状态卡」
 * 同列）开关式切换。开启时先保存该 WebView 的现行设置（UA / UseWideViewPort /
 * LoadWithOverviewMode），改完重载当前页；页面 onPageFinished 后再等
 * {@link #SCAN_DELAY_MS} 毫秒，先回读页面所见 UA 与 innerWidth 打一行模式行，
 * 再执行 StatusCardProbe 扫描，结果都写 DiagLog（标签 StatusCard）。关闭时恢复
 * 保存的原设置并重载。全部状态只存内存，不持久化，App 重启即回到默认设置。
 *
 * 本类纯 Java、无 Android 依赖；设置切换与扫描调度在 MainActivity，扫描脚本与
 * 结果解码复用 {@link StatusCardProbe} / {@link ScrollProbe} 的既有通道。
 */
public final class DesktopModeProbe {

    private DesktopModeProbe() {
    }

    /** DIAG 浮动按钮文案。 */
    public static final String BUTTON_TEXT = "测桌面渲染";

    /**
     * 探针用的桌面 UA：现行桌面版 Chrome（Windows）UA，写死于此。
     * 要点是不带 Android / Mobile / ; wv 等移动端标识，让页面按桌面端渲染。
     */
    public static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36";

    /** 页面加载完成后、自动扫描前的等待（等 React 把页面渲染出来）。 */
    public static final long SCAN_DELAY_MS = 2500L;

    /** 关闭探针时写 DiagLog 的一行。 */
    public static final String OFF_LINE = "桌面模式探针 OFF 已恢复";

    /**
     * 模式回读小脚本：返回两行文本，ua= 为页面所见 navigator.userAgent 前 80 字，
     * iw= 为 window.innerWidth。自执行函数，整体 try/catch，出错把错误作为结果返回。
     */
    public static final String MODE_SCRIPT =
            "(function(){try{"
                    + "var ua='';try{ua=String(navigator.userAgent||'')}catch(x){}"
                    + "return 'ua='+ua.substring(0,80)+'\\n'+'iw='+String(window.innerWidth);"
                    + "}catch(e){return 'probe-error: '+((e&&e.message)?e.message:String(e))}})()";

    /**
     * 把 {@link #MODE_SCRIPT} 的回读文本组装成模式行：
     * 「桌面模式探针 ON ua=&lt;前 80 字&gt; iw=&lt;innerWidth&gt;」。
     * 回读缺失或格式不对时对应项以 ? 占位，模式行照样打出，便于判读。
     */
    public static String formatModeLine(String modeText) {
        String ua = "?";
        String iw = "?";
        if (modeText != null) {
            for (String line : modeText.split("\n")) {
                String t = line.trim();
                if (t.startsWith("ua=")) {
                    ua = t.substring(3);
                } else if (t.startsWith("iw=")) {
                    iw = t.substring(3);
                }
            }
        }
        return "桌面模式探针 ON ua=" + ua + " iw=" + iw;
    }
}
