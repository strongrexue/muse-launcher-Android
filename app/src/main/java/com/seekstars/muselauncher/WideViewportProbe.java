package com.seekstars.muselauncher;

/**
 * 宽视口探针（仅诊断构建 BuildConfig.DIAG 使用，正式版零调用、零行为变化）。
 *
 * 背景：动态头像状态卡在主会话页（muse.ai/）有、旁聊页（muse.ai/thread/&lt;id&gt;）
 * 的 DOM 里完全没有。debug12 的桌面模式探针试过桌面 UA + WebSettings 宽视口：
 * UA 切换成功（页面回读为桌面 Chrome UA），但 innerWidth 仍是 355——muse.ai
 * 页面自带 viewport meta（width=device-width）把布局宽度钉死，WebSettings 的
 * UseWideViewPort 没生效，卡仍未出现。也就是说 UA 单独不是门，而「宽度」这条
 * 变量实际上还没真正测成。本探针专门把宽度真正改掉再测：武装后在目标 WebView
 * 每次导航的 onPageStarted（及 onPageFinished 补一次，防页面在加载中重置）时
 * 注入改写脚本，把页面 viewport meta 的 content 改写为 width=1024，页面随即
 * 按 1024 的布局宽度重排；重载完成后延时自动跑一次 StatusCardProbe 扫描，
 * 看状态卡会不会在宽布局下被渲染出来。
 *
 * 交互：DIAG 浮动按钮「测宽视口」（MainActivity，与「抓滚动」「抓状态卡」
 * 「测桌面渲染」同列）开关式切换。开启即重载当前页（当前 URL 由 reload 沿用），
 * 关闭则解除武装并重载（页面回到自带 viewport）。与桌面模式探针互斥：开一个
 * 先自动关另一个。全部状态只存内存，不持久化，App 重启即清零。
 *
 * 本类纯 Java、无 Android 依赖；注入挂点与扫描调度在 MainActivity，扫描脚本与
 * 结果解码复用 {@link StatusCardProbe} / {@link ScrollProbe} 的既有通道。
 */
public final class WideViewportProbe {

    private WideViewportProbe() {
    }

    /** DIAG 浮动按钮文案。 */
    public static final String BUTTON_TEXT = "测宽视口";

    /** 改写目标布局宽度（CSS px）：足够越过常见的桌面断点，又不至于缩得太小。 */
    public static final int TARGET_WIDTH = 1024;

    /** 页面加载完成后、自动扫描前的等待（等 React 把页面渲染出来）。 */
    public static final long SCAN_DELAY_MS = 2500L;

    /** 关闭探针时写 DiagLog 的一行。 */
    public static final String OFF_LINE = "宽视口探针 OFF 已恢复";

    /**
     * 视口改写脚本：在当前文档内同步执行。先记下改写前 innerWidth，再把所有
     * meta[name="viewport"] 的 content 改为 width={@link #TARGET_WIDTH}；页面没有
     * viewport meta 时新建一个插入 head（head 不存在时退到 documentElement）。
     * 返回两行文本：before= 改写前 innerWidth、after= 改写后同步回读的
     * innerWidth（浏览器是否当场重排以回读为准，改没改成一眼可见）。整体
     * try/catch，出错把错误作为结果返回。
     */
    public static final String REWRITE_SCRIPT =
            "(function(){try{"
                    + "var before=String(window.innerWidth);"
                    + "var w='" + TARGET_WIDTH + "';"
                    + "var metas=document.querySelectorAll('meta[name=\"viewport\"]');"
                    + "if(!metas||metas.length===0){"
                    + "var m=document.createElement('meta');"
                    + "m.setAttribute('name','viewport');"
                    + "m.setAttribute('content','width='+w);"
                    + "(document.head||document.documentElement).appendChild(m);"
                    + "}else{"
                    + "for(var i=0;i<metas.length;i++){metas[i].setAttribute('content','width='+w);}"
                    + "}"
                    + "return 'before='+before+'\\n'+'after='+String(window.innerWidth);"
                    + "}catch(e){return 'probe-error: '+((e&&e.message)?e.message:String(e))}})()";

    /**
     * 扫描前模式回读小脚本：只回读 window.innerWidth 一项（iw=），供
     * {@link #formatModeLine(String)} 组装扫描前模式行。
     */
    public static final String MODE_SCRIPT =
            "(function(){try{"
                    + "return 'iw='+String(window.innerWidth);"
                    + "}catch(e){return 'probe-error: '+((e&&e.message)?e.message:String(e))}})()";

    /**
     * 把 {@link #REWRITE_SCRIPT} 的回读文本组装成改写行：
     * 「宽视口探针 改写前 iw=&lt;before&gt; 改写后 iw=&lt;after&gt;」。
     * 回读缺失或格式不对时对应项以 ? 占位，行照样打出，便于判读。
     */
    public static String formatRewriteLine(String rewriteText) {
        String before = "?";
        String after = "?";
        if (rewriteText != null) {
            for (String line : rewriteText.split("\n")) {
                String t = line.trim();
                if (t.startsWith("before=")) {
                    before = t.substring(7);
                } else if (t.startsWith("after=")) {
                    after = t.substring(6);
                }
            }
        }
        return "宽视口探针 改写前 iw=" + before + " 改写后 iw=" + after;
    }

    /**
     * 把 {@link #MODE_SCRIPT} 的回读文本组装成扫描前模式行：
     * 「宽视口探针 ON iw=&lt;innerWidth&gt;」。回读缺失时以 ? 占位。
     */
    public static String formatModeLine(String modeText) {
        String iw = "?";
        if (modeText != null) {
            for (String line : modeText.split("\n")) {
                String t = line.trim();
                if (t.startsWith("iw=")) {
                    iw = t.substring(3);
                }
            }
        }
        return "宽视口探针 ON iw=" + iw;
    }
}
