package com.seekstars.muselauncher;

/**
 * 全伪装探针（仅诊断构建 BuildConfig.DIAG 使用，正式版零调用、零行为变化）。
 *
 * 背景：动态头像状态卡在主会话页（muse.ai/）有、旁聊页（muse.ai/thread/&lt;id&gt;）
 * 的 DOM 里完全没有。前几轮单项探针的结论：
 * debug12 桌面模式探针——桌面 UA（JS 与 HTTP 都换了）单独喂给页面，卡仍无；
 * debug14 环境伪装探针——document-start 伪装 JS 信号（innerWidth=1280、
 * matchMedia 按桌面答、maxTouchPoints=0，三项回读全真）单独施加，卡仍无，
 * 但页面布局明显有反应（fixed/absolute 元素 60→100、标题栏缩窄），说明伪装
 * 被应用读到了。⇒ 每个单项都不是门，只剩「UA + 全部 JS 信号同时桌面化」
 * 的组合没测过。本探针就是这个组合，外加 navigator.userAgentData 一并
 * 伪装，做最后一轮环境判定：组合之下卡若出现，门控就是多信号联合判定；
 * 仍不出现，环境这条线即可排除，转查别的渲染条件。
 *
 * 组合方式（调度在 MainActivity，本类只放新增件，不复制既有实现）：
 * 宿主侧设置（桌面 UA + 宽视口 + 概览模式 + 快照恢复）照
 * {@link DesktopModeProbe} 的既有做法，UA 常量直接引用
 * {@link DesktopModeProbe#DESKTOP_UA}；JS 信号伪装直接引用
 * {@link EnvSpoofProbe#SPOOF_SCRIPT}，其后拼接本类的 {@link #UAD_SCRIPT}
 * （userAgentData 追加伪装）组成 {@link #COMBINED_SCRIPT}，经同一条
 * document-start 通道（androidx.webkit，源规则沿用
 * {@link EnvSpoofProbe#ORIGIN_RULE}；不支持时退用 onPageStarted 注入）一次
 * 注册。重载完成后延时回读模式行，再自动跑一次 StatusCardProbe 扫描。
 *
 * userAgentData 伪装口径（{@link #UAD_SCRIPT}）：brands 为 Chromium 143 与
 * Google Chrome 143、mobile=false、platform='Windows'，
 * getHighEntropyValues 返回 platform/architecture/bitness 等桌面值的
 * Promise，toJSON 返回空对象。成败记入 window.__museFullSpoof={uad}，
 * 同时回写进 {@link EnvSpoofProbe} 的结果对象（__museEnvSpoof.uad），
 * 供模式行回读自证。
 *
 * 交互：DIAG 浮动按钮「测全伪装」（MainActivity，与前五钮同列）开关式
 * 切换；与桌面模式探针、宽视口探针、环境伪装探针互斥（开启任一先关其余）。
 * 全部状态只存内存，不持久化，App 重启即清零。
 *
 * 本类纯 Java、无 Android 依赖；组合调度在 MainActivity，扫描脚本与结果
 * 解码复用 {@link StatusCardProbe} / {@link ScrollProbe} 的既有通道。
 */
public final class FullSpoofProbe {

    private FullSpoofProbe() {
    }

    /** DIAG 浮动按钮文案。 */
    public static final String BUTTON_TEXT = "测全伪装";

    /** 页面加载完成后、自动扫描前的等待（等 React 把页面渲染出来）。 */
    public static final long SCAN_DELAY_MS = 2500L;

    /** 关闭探针时写 DiagLog 的一行。 */
    public static final String OFF_LINE = "全伪装探针 OFF 已恢复";

    /**
     * userAgentData 追加伪装脚本：document start 时机紧跟
     * {@link EnvSpoofProbe#SPOOF_SCRIPT} 执行（见 {@link #COMBINED_SCRIPT}）。
     * 幂等（__museFullSpoofUadInstalled 守卫）；用 defineProperty 给
     * navigator.userAgentData 装 getter 恒返回桌面对象（brands/mobile/
     * platform/getHighEntropyValues/toJSON，口径见类注释），当场回读
     * platform 与 mobile 验证，成败写入 window.__museFullSpoof={uad} 并
     * 回写 __museEnvSpoof.uad（对象在时）。整体包 try/catch，探针脚本自身
     * 绝不许把页面搞挂。
     */
    public static final String UAD_SCRIPT =
            "(function(){try{"
                    + "if(window.__museFullSpoofUadInstalled)return;"
                    + "window.__museFullSpoofUadInstalled=true;"
                    + "var ok=false;"
                    + "try{"
                    + "var uad={"
                    + "brands:[{brand:'Chromium',version:'143'},{brand:'Google Chrome',version:'143'}],"
                    + "mobile:false,"
                    + "platform:'Windows',"
                    + "getHighEntropyValues:function(){return Promise.resolve({"
                    + "platform:'Windows',mobile:false,architecture:'x86',bitness:'64',"
                    + "model:'',platformVersion:'10.0.0'});},"
                    + "toJSON:function(){return {};}"
                    + "};"
                    + "Object.defineProperty(navigator,'userAgentData',"
                    + "{configurable:true,get:function(){return uad;}});"
                    + "var v=navigator.userAgentData;"
                    + "ok=!!v&&v.platform==='Windows'&&v.mobile===false;"
                    + "}catch(e){}"
                    + "try{"
                    + "if(window.__museEnvSpoof)window.__museEnvSpoof.uad=ok;"
                    + "window.__museFullSpoof={uad:ok};"
                    + "}catch(e){}"
                    + "}catch(e){}})()";

    /**
     * 组合伪装脚本：{@link EnvSpoofProbe#SPOOF_SCRIPT}（innerWidth /
     * matchMedia / maxTouchPoints 三项）+ {@link #UAD_SCRIPT}
     * （userAgentData），document-start 一次注册、依次执行。不另抄一份
     * EnvSpoof 的实现，两段各自幂等、各自记成败。两段之间必须以分号分隔：
     * 两段都是自执行函数表达式，直接相邻拼接会被解析成「拿第二段当参数
     * 调用第一段的返回值」而抛错（冒烟实测踩过），第二段根本不会执行。
     */
    public static final String COMBINED_SCRIPT =
            EnvSpoofProbe.SPOOF_SCRIPT + ";" + UAD_SCRIPT;

    /**
     * 扫描前模式回读小脚本：返回六行文本——ua= 页面所见 navigator.userAgent
     * 前 60 字、iw= window.innerWidth、mq768= matchMedia('(min-width: 768px)')
     * 的 matches、mtp= navigator.maxTouchPoints、uad= userAgentData 的
     * platform/mobile（形如 Windows/false，对象不在时为 ?）、spoof=
     * __museEnvSpoof 三项成败 + __museFullSpoof 的 uad 成败拼成
     * iw:true,mq:true,mtp:true,uad:true 形式（对象都不在时为 ?）。供
     * {@link #formatModeLine(String)} 组装扫描前模式行。
     */
    public static final String MODE_SCRIPT =
            "(function(){try{"
                    + "var ua='';try{ua=String(navigator.userAgent||'')}catch(x){}"
                    + "var mq='?';"
                    + "try{mq=String(window.matchMedia('(min-width: 768px)').matches);}catch(x){}"
                    + "var mtp='?';"
                    + "try{mtp=String(navigator.maxTouchPoints);}catch(x){}"
                    + "var uad='?';"
                    + "try{var u=navigator.userAgentData;"
                    + "if(u)uad=String(u.platform)+'/'+String(u.mobile);}catch(x){}"
                    + "var spoof='?';"
                    + "var sp=window.__museEnvSpoof;"
                    + "var fu=window.__museFullSpoof;"
                    + "if(sp||fu){"
                    + "spoof='iw:'+!!(sp&&sp.iw)+',mq:'+!!(sp&&sp.mq)"
                    + "+',mtp:'+!!(sp&&sp.mtp)+',uad:'+!!(fu&&fu.uad);"
                    + "}"
                    + "return 'ua='+ua.substring(0,60)+'\\n'"
                    + "+'iw='+String(window.innerWidth)+'\\n'"
                    + "+'mq768='+mq+'\\n'"
                    + "+'mtp='+mtp+'\\n'"
                    + "+'uad='+uad+'\\n'"
                    + "+'spoof='+spoof;"
                    + "}catch(e){return 'probe-error: '+((e&&e.message)?e.message:String(e))}})()";

    /**
     * 把 {@link #MODE_SCRIPT} 的回读文本组装成扫描前模式行：
     * 「全伪装探针 ON ua=&lt;前 60 字&gt; iw=&lt;innerWidth&gt; mq768=&lt;matches&gt;
     * mtp=&lt;maxTouchPoints&gt; uad=&lt;platform/mobile&gt; spoof=&lt;四项成败&gt;」。
     * 回读缺失或格式不对时对应项以 ? 占位，行照样打出。
     */
    public static String formatModeLine(String modeText) {
        String ua = "?";
        String iw = "?";
        String mq768 = "?";
        String mtp = "?";
        String uad = "?";
        String spoof = "?";
        if (modeText != null) {
            for (String line : modeText.split("\n")) {
                String t = line.trim();
                if (t.startsWith("ua=")) {
                    ua = t.substring(3);
                } else if (t.startsWith("iw=")) {
                    iw = t.substring(3);
                } else if (t.startsWith("mq768=")) {
                    mq768 = t.substring(6);
                } else if (t.startsWith("mtp=")) {
                    mtp = t.substring(4);
                } else if (t.startsWith("uad=")) {
                    uad = t.substring(4);
                } else if (t.startsWith("spoof=")) {
                    spoof = t.substring(6);
                }
            }
        }
        return "全伪装探针 ON ua=" + ua + " iw=" + iw + " mq768=" + mq768
                + " mtp=" + mtp + " uad=" + uad + " spoof=" + spoof;
    }
}
