package com.seekstars.muselauncher;

/**
 * 页面滚动探针（仅诊断构建 BuildConfig.DIAG 使用，正式版零调用、零行为变化）。
 *
 * 解决的问题：muse.ai 的弹层面板（头像资料面板、批准记录页）在启动器 WebView 里
 * 滑不动，普通聊天页可滚、浏览器里同面板可滚，且已排除注入脚本拦截。需要量出
 * 面板滚动容器在 WebView 里的真实几何（clientHeight/scrollHeight）与计算样式
 * （overflow-y / position / height / max-height），以及它能否被程序滚动。
 *
 * 交互流程（跨 Activity 的静态待办标记）：
 *   ① 用户先在 WebView 里打开滑不动的面板；
 *   ② 进诊断页点「抓取页面滚动信息」→ {@link #request()} 置标记并 finish 回主界面；
 *   ③ MainActivity.onResume 检查并 {@link #consume()} 标记，对当前账号 WebView
 *      执行 {@link #SCRIPT}，结果逐行写进 DiagLog（标签 ScrollProbe）；
 *   ④ 用户重开诊断页看日志。
 * 另有浮动按钮路径（同为 DIAG 专用，MainActivity 在 WebView 上方放「抓滚动」）：
 * 面板开着时直接点它即对当前 WebView 执行 {@link #SCRIPT} 并写日志，不经排队——
 * 因为去点抽屉/设置会让 muse.ai 弹层被点外关闭，排队路径抓到的只是聊天页。
 *
 * 本类纯 Java、无 Android 依赖：标记、JS 结果解码（evaluateJavascript 回的是
 * JSON 编码字符串）与分行都可 JVM 单测；JS 本身只能真机验。
 */
public final class ScrollProbe {

    /** 探针结果文本上限（字符）：DiagLog 环形缓冲 300 行，按行切分写入前先截断 */
    static final int MAX_RESULT_CHARS = 3000;

    private static volatile boolean pending;

    private ScrollProbe() {
    }

    /** 诊断页排队：回到主界面后执行一次探针 */
    public static void request() {
        pending = true;
    }

    /** MainActivity.onResume 取走标记：返回 true 表示本次要执行探针 */
    public static boolean consume() {
        boolean was = pending;
        pending = false;
        return was;
    }

    /** 是否有待执行的探针（测试/状态展示用） */
    public static boolean isPending() {
        return pending;
    }

    /**
     * 探针 JS：自执行函数，整体 try/catch，出错把错误信息作为结果返回。
     * 结果为紧凑多行文本（约 3000 字符内）：
     *   env 行（innerWidth/Height、visualViewport、devicePixelRatio）+ url 行；
     *   候选滚动容器（scrollHeight 超出 clientHeight 20 以上、且 overflowY 为
     *   auto/scroll 或 position 为 fixed/absolute）前 6 个，各一行几何+计算样式；
     *   对第一个候选沿 parentElement 上溯到 body 逐层各一行；
     *   每个候选与 document.scrollingElement 各做一次程序滚动测试
     *   （scrollTop += 120 后回读再恢复，判「可程序滚动:是/否」）；
     *   无候选时记「未找到可滚候选」+ body/documentElement 的高；
     *   末尾另加「锚点链」：用 TreeWalker 找可见文本含「批准记录」（退而求其次
     *   含「批准」）的元素，不受候选过滤限制地输出它与最多 10 层祖先的几何，
     *   并对最近的 overflowY 为 auto/scroll 的祖先做程序滚动测试——面板开着时
     *   抓到的就是面板自己的滚动容器链，而不是被候选过滤漏掉的弹层。
     */
    public static final String SCRIPT =
            "(function(){try{"
            + "var L=[];"
            + "function cs(e,p){try{return getComputedStyle(e).getPropertyValue(p)}catch(x){return '?'}}"
            + "function ds(e){var r=e.getBoundingClientRect();"
            + "var c=(typeof e.className==='string')?e.className:'';"
            + "return e.tagName+' cls='+c.substring(0,48)"
            + "+' rect='+Math.round(r.width)+'x'+Math.round(r.height)"
            + "+' ch='+e.clientHeight+' sh='+e.scrollHeight"
            + "+' oy='+cs(e,'overflow-y')+' pos='+cs(e,'position')"
            + "+' h='+cs(e,'height')+' mh='+cs(e,'max-height')}"
            + "var vv=window.visualViewport;"
            + "L.push('env iw='+innerWidth+' ih='+innerHeight+' dpr='+devicePixelRatio"
            + "+(vv?(' vv='+Math.round(vv.width)+'x'+Math.round(vv.height)+' s='+vv.scale):' vv=none'));"
            + "L.push('url='+location.href.substring(0,90));"
            + "var all=document.querySelectorAll('*'),C=[],i,e,oy,pos;"
            + "for(i=0;i<all.length&&C.length<6;i++){e=all[i];if(!e.clientHeight)continue;"
            + "if(e.scrollHeight>e.clientHeight+20){oy=cs(e,'overflow-y');pos=cs(e,'position');"
            + "if(oy==='auto'||oy==='scroll'||pos==='fixed'||pos==='absolute')C.push(e)}}"
            + "function pt(el,nm){if(!el){L.push('prog '+nm+' 无元素');return}"
            + "var b=el.scrollTop;el.scrollTop=b+120;var a=el.scrollTop;el.scrollTop=b;"
            + "L.push('prog '+nm+' 可程序滚动:'+(a!==b?'是':'否')+' '+b+'->'+a)}"
            + "if(!C.length){L.push('未找到可滚候选');"
            + "var de=document.documentElement,bd=document.body;"
            + "if(de)L.push('docEl ch='+de.clientHeight+' sh='+de.scrollHeight);"
            + "if(bd)L.push('body ch='+bd.clientHeight+' sh='+bd.scrollHeight)}"
            + "else{for(i=0;i<C.length;i++)L.push('cand'+(i+1)+' '+ds(C[i]));"
            + "var up=C[0].parentElement,d=0;"
            + "while(up&&d<10){L.push('up'+d+' '+ds(up));"
            + "if(up===document.body)break;up=up.parentElement;d++}"
            + "for(i=0;i<C.length;i++)pt(C[i],'cand'+(i+1));"
            + "pt(document.scrollingElement,'scrollEl')}"
            + "var anchor=null;"
            + "try{"
            + "var tw=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),nd;"
            + "while(nd=tw.nextNode()){if((nd.nodeValue||'').indexOf('批准记录')>=0){anchor=nd.parentElement;break}}"
            + "if(!anchor){tw=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);"
            + "while(nd=tw.nextNode()){if((nd.nodeValue||'').indexOf('批准')>=0){anchor=nd.parentElement;break}}}"
            + "}catch(x){}"
            + "if(anchor){"
            + "L.push('anchor '+ds(anchor));"
            + "var au=anchor.parentElement,ad=0,at=false;"
            + "while(au&&ad<10){L.push('aup'+ad+' '+ds(au));"
            + "var aoy=cs(au,'overflow-y');"
            + "if(!at&&(aoy==='auto'||aoy==='scroll')){pt(au,'aup'+ad);at=true}"
            + "if(au===document.body)break;au=au.parentElement;ad++}"
            + "if(!at)L.push('prog anchor链 无 auto/scroll 祖先');"
            + "}else{L.push('未找到批准记录锚点')}"
            + "return L.join('\\n');"
            + "}catch(e){return 'probe-error: '+((e&&e.message)||e)}})()";

    /**
     * 解码 evaluateJavascript 的回调值：JS 返回字符串时回调拿到的是 JSON 编码
     * 形式（带引号与转义）；JS 返回 null/undefined 时回调为 "null"。
     * 解不出（null、"null"、非字符串）时返回 null。
     */
    public static String decodeJsStringResult(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || "null".equals(s)) return null;
        if (s.length() < 2 || s.charAt(0) != '"' || s.charAt(s.length() - 1) != '"') {
            return s; // 不是 JSON 字符串：原样当文本用（防御）
        }
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 1; i < s.length() - 1; i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length() - 1) {
                out.append(c);
                continue;
            }
            char esc = s.charAt(++i);
            switch (esc) {
                case 'n': out.append('\n'); break;
                case 'r': out.append('\r'); break;
                case 't': out.append('\t'); break;
                case 'b': out.append('\b'); break;
                case 'f': out.append('\f'); break;
                case '/': out.append('/'); break;
                case '"': out.append('"'); break;
                case '\\': out.append('\\'); break;
                case 'u':
                    if (i + 4 < s.length()) {
                        try {
                            out.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                            i += 4;
                        } catch (NumberFormatException bad) {
                            out.append('u');
                        }
                    } else {
                        out.append('u');
                    }
                    break;
                default: out.append(esc); break;
            }
        }
        return out.toString();
    }

    /**
     * 结果文本分行：先按 {@link #MAX_RESULT_CHARS} 截断（截断时末行加标记），
     * 再按换行切分、去掉空行，供逐行写 DiagLog。
     */
    public static String[] splitForLog(String text) {
        if (text == null || text.isEmpty()) return new String[0];
        String t = text;
        boolean truncated = false;
        if (t.length() > MAX_RESULT_CHARS) {
            t = t.substring(0, MAX_RESULT_CHARS);
            truncated = true;
        }
        String[] rawLines = t.split("\n");
        java.util.ArrayList<String> lines = new java.util.ArrayList<>(rawLines.length + 1);
        for (String line : rawLines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) lines.add(trimmed);
        }
        if (truncated) lines.add("…（结果过长已截断）");
        return lines.toArray(new String[0]);
    }
}
