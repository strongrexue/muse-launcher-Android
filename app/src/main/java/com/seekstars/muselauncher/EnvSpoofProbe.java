package com.seekstars.muselauncher;

/**
 * 环境伪装探针（仅诊断构建 BuildConfig.DIAG 使用，正式版零调用、零行为变化）。
 *
 * 背景：动态头像状态卡在主会话页（muse.ai/）有、旁聊页（muse.ai/thread/&lt;id&gt;）
 * 的 DOM 里完全没有。前两轮探针已排除/未测成：
 * debug12 桌面模式探针——桌面 UA 喂到页面（回读确认）卡仍无，UA 单独不是门；
 * debug13 宽视口探针——页面加载后用 JS 改写 viewport meta 为 width=1024，
 * innerWidth 纹丝不动（355→355）：WebView 按加载时的 meta 定布局视口，事后
 * 改 meta 不重排，宽度变量在真机上仍未真正测成。
 *
 * muse.ai 是 React 应用，环境判定大概率读 JS 层信号：window.innerWidth、
 * matchMedia（min-width / pointer / hover）、navigator.maxTouchPoints。
 * 本探针在文档开始（document start）就把这些信号伪装成桌面值，赶在应用
 * 脚本执行前生效：宿主侧经 androidx.webkit 的
 * WebViewCompat.addDocumentStartJavaScript 注册 {@link #SPOOF_SCRIPT}
 * （设备 WebView 不支持 DOCUMENT_START_SCRIPT 特性时退用 onPageStarted
 * 尽早注入，挂点在 MainActivity）。重载完成后延时回读一行模式行，再自动跑
 * 一次 StatusCardProbe 扫描，看卡会不会在「JS 眼中的桌面环境」下被渲染。
 *
 * 伪装口径（目标宽度 {@link #TARGET_WIDTH}=1280）：
 * innerWidth 恒读 1280；matchMedia 包装——查询去空白小写后判定：
 * pointer:fine / hover:hover → true，pointer:coarse / hover:none → false，
 * min-width 阈值按 1280 判（≤1280 为 true、&gt;1280 为 false），
 * max-width 阈值 &lt;1280 → false、≥1280 委托原生，其余查询一律委托原生
 * matchMedia；maxTouchPoints 恒读 0。每项成败记入
 * window.__museEnvSpoof（{iw,mq,mtp}），供模式行回读自证。组合查询
 * （如 min-width 与 hover 用 and 连接）按首个命中的规则近似判定——探针
 * 只为定位门控信号，不追求媒体查询求值器的完备性。
 *
 * 交互：DIAG 浮动按钮「测环境伪装」（MainActivity，与前四钮同列）开关式
 * 切换；与桌面模式探针、宽视口探针互斥（开启任一先关其余）。全部状态只
 * 存内存，不持久化，App 重启即清零。
 *
 * 本类纯 Java、无 Android 依赖；注册/注销与扫描调度在 MainActivity，扫描
 * 脚本与结果解码复用 {@link StatusCardProbe} / {@link ScrollProbe} 的既有通道。
 */
public final class EnvSpoofProbe {

    private EnvSpoofProbe() {
    }

    /** DIAG 浮动按钮文案。 */
    public static final String BUTTON_TEXT = "测环境伪装";

    /** 伪装目标宽度（CSS px）：innerWidth 与 matchMedia 宽度规则都按它判。 */
    public static final int TARGET_WIDTH = 1280;

    /** document-start 脚本允许生效的源（只伪装 muse.ai 页面自身）。 */
    public static final String ORIGIN_RULE = "https://muse.ai";

    /** 页面加载完成后、自动扫描前的等待（等 React 把页面渲染出来）。 */
    public static final long SCAN_DELAY_MS = 2500L;

    /** 关闭探针时写 DiagLog 的一行。 */
    public static final String OFF_LINE = "环境伪装探针 OFF 已恢复";

    /**
     * 环境伪装脚本：document start 时机执行（应用脚本之前）。幂等：重复执行
     * 直接返回（__museEnvSpoofInstalled 守卫）。三项伪装各自 try/catch，
     * 成败写入 window.__museEnvSpoof={iw,mq,mtp}；innerWidth 与
     * maxTouchPoints 用 defineProperty 装 getter 并当场回读验证，
     * matchMedia 换成包装函数（规则见类注释，判不了的查询委托原生）。
     * 整体再包一层 try/catch，探针脚本自身绝不许把页面搞挂。
     */
    public static final String SPOOF_SCRIPT =
            "(function(){try{"
                    + "if(window.__museEnvSpoofInstalled)return;"
                    + "window.__museEnvSpoofInstalled=true;"
                    + "var res={iw:false,mq:false,mtp:false};"
                    + "window.__museEnvSpoof=res;"
                    + "var W=" + TARGET_WIDTH + ";"
                    + "try{"
                    + "Object.defineProperty(window,'innerWidth',{configurable:true,get:function(){return W;}});"
                    + "res.iw=(window.innerWidth===W);"
                    + "}catch(e){}"
                    + "try{"
                    + "Object.defineProperty(navigator,'maxTouchPoints',{configurable:true,get:function(){return 0;}});"
                    + "res.mtp=(navigator.maxTouchPoints===0);"
                    + "}catch(e){}"
                    + "try{"
                    + "var origMq=window.matchMedia;"
                    + "var nativeMq=(typeof origMq==='function')?origMq.bind(window):null;"
                    + "function fakeMql(q,matches){"
                    + "var ls=[];"
                    + "return{media:String(q),matches:!!matches,onchange:null,"
                    + "addEventListener:function(t,cb){if(t==='change'&&typeof cb==='function')ls.push(cb);},"
                    + "removeEventListener:function(t,cb){var i=ls.indexOf(cb);if(i>=0)ls.splice(i,1);},"
                    + "addListener:function(cb){if(typeof cb==='function')ls.push(cb);},"
                    + "removeListener:function(cb){var i=ls.indexOf(cb);if(i>=0)ls.splice(i,1);},"
                    + "dispatchEvent:function(){return false;}};}"
                    + "function rule(q){"
                    + "var s=String(q||'').toLowerCase().replace(/\\s+/g,'');"
                    + "if(s.indexOf('pointer:fine')>=0)return true;"
                    + "if(s.indexOf('pointer:coarse')>=0)return false;"
                    + "if(s.indexOf('hover:hover')>=0)return true;"
                    + "if(s.indexOf('hover:none')>=0)return false;"
                    + "var m=s.match(/min-width:([0-9.]+)px/);"
                    + "if(m)return parseFloat(m[1])<=W;"
                    + "m=s.match(/max-width:([0-9.]+)px/);"
                    + "if(m)return parseFloat(m[1])<W?false:null;"
                    + "return null;}"
                    + "window.matchMedia=function(q){"
                    + "var r=rule(q);"
                    + "if(r===null)return nativeMq?nativeMq(q):fakeMql(q,false);"
                    + "return fakeMql(q,r);};"
                    + "res.mq=(window.matchMedia!==origMq);"
                    + "}catch(e){}"
                    + "}catch(e){}})()";

    /**
     * 扫描前模式回读小脚本：返回四行文本——iw= 回读 window.innerWidth、
     * mq768= 回读 matchMedia('(min-width: 768px)').matches、mtp= 回读
     * navigator.maxTouchPoints、spoof= 把 __museEnvSpoof 三项成败拼成
     * iw:true,mq:true,mtp:true 形式（对象不在时为 ?）。供
     * {@link #formatModeLine(String)} 组装扫描前模式行。
     */
    public static final String MODE_SCRIPT =
            "(function(){try{"
                    + "var spoof='?';"
                    + "var sp=window.__museEnvSpoof;"
                    + "if(sp){spoof='iw:'+!!sp.iw+',mq:'+!!sp.mq+',mtp:'+!!sp.mtp;}"
                    + "var mq='?';"
                    + "try{mq=String(window.matchMedia('(min-width: 768px)').matches);}catch(x){}"
                    + "var mtp='?';"
                    + "try{mtp=String(navigator.maxTouchPoints);}catch(x){}"
                    + "return 'iw='+String(window.innerWidth)+'\\n'"
                    + "+'mq768='+mq+'\\n'"
                    + "+'mtp='+mtp+'\\n'"
                    + "+'spoof='+spoof;"
                    + "}catch(e){return 'probe-error: '+((e&&e.message)?e.message:String(e))}})()";

    /**
     * 把 {@link #MODE_SCRIPT} 的回读文本组装成扫描前模式行：
     * 「环境伪装探针 ON iw=&lt;innerWidth&gt; mq768=&lt;matches&gt; mtp=&lt;maxTouchPoints&gt;
     * spoof=&lt;三项成败&gt;」。回读缺失或格式不对时对应项以 ? 占位，行照样打出。
     */
    public static String formatModeLine(String modeText) {
        String iw = "?";
        String mq768 = "?";
        String mtp = "?";
        String spoof = "?";
        if (modeText != null) {
            for (String line : modeText.split("\n")) {
                String t = line.trim();
                if (t.startsWith("iw=")) {
                    iw = t.substring(3);
                } else if (t.startsWith("mq768=")) {
                    mq768 = t.substring(6);
                } else if (t.startsWith("mtp=")) {
                    mtp = t.substring(4);
                } else if (t.startsWith("spoof=")) {
                    spoof = t.substring(6);
                }
            }
        }
        return "环境伪装探针 ON iw=" + iw + " mq768=" + mq768
                + " mtp=" + mtp + " spoof=" + spoof;
    }
}
