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
     * 结果为紧凑多行文本（约 3000 字符内），分段顺序如下：
     *   env 行（innerWidth/Height、visualViewport、devicePixelRatio）+ url 行；
     *   「覆盖层清单」：顶层文档里 position 为 fixed、或 absolute 且面积 ≥ 视口
     *   30% 的元素，按面积降序最多 8 个，各一行几何/计算 z-index/overflow-y
     *   + innerText 前 40 字——直接看有没有弹层、弹层里有没有「批准记录」字样；
     *   「iframe 清单」：每个 iframe（最多细列 10 个）一行 src 前 80 字 + rect；
     *   能读 contentDocument 的在其文档内做锚点搜索（命中给命中元素 + 5 层祖先
     *   几何），读不到的明确记「跨源不可读」；
     *   「弹层内部」：从覆盖层清单里选定目标弹层（优先 innerText 含「预定任务」
     *   或「批准记录」的 fixed 元素，否则面积最大的 fixed 覆盖层），输出 panel
     *   头一行后对其后代做 BFS（最多 14 个节点、深度 6，跳过 sr-only 与 0 尺寸
     *   装饰节点但继续遍历其子节点），逐个量几何/计算样式——抓「列表层长到内容
     *   高（sh==ch）、被中间层 overflow-hidden 截断、没有一层是真滚动容器」这
     *   类高度链断裂；后代里第一个溢出节点补程序滚动测试，一个都没有则明记
     *   「panel 内无溢出节点」；
     *   「深搜」：对顶层文档做递归遍历（含 shadowRoot，祖先链可经宿主元素跳出
     *   shadow 树），找文本含「批准记录」（退而求其次含「批准」）的节点，并报
     *   实际扫过的文本节点总数——命中则输出 anchor + 最多 10 层祖先几何 + 最近
     *   可滚祖先的程序滚动测试；计数让「未命中」可量化（扫了几千个节点仍没有，
     *   才算真不在这棵树里）；
     *   候选滚动容器（scrollHeight 超出 clientHeight 20 以上、且 overflowY 为
     *   auto/scroll 或 position 为 fixed/absolute）前 6 个各一行，对第一个候选
     *   沿 parentElement 上溯到 body 逐层各一行，每个候选与
     *   document.scrollingElement 各做一次程序滚动测试（scrollTop += 120 后
     *   回读再恢复）；无候选时记「未找到可滚候选」+ body/documentElement 的高；
     *   若顶层深搜与各 iframe 都未命中，最后一行输出结论行。整体超长时先砍
     *   cand1 祖先链 up4 之后的冗余行，保住前面的定性段与结论行。
     */
    public static final String SCRIPT =
            "(function(){try{"
            + "var L=[];"
            + "function cs(e,p){try{var w=(e.ownerDocument&&e.ownerDocument.defaultView)||window;"
            + "return w.getComputedStyle(e).getPropertyValue(p)}catch(x){return '?'}}"
            + "function ds(e){var r=e.getBoundingClientRect();"
            + "var c=(typeof e.className==='string')?e.className:'';"
            + "return e.tagName+' cls='+c.substring(0,48)"
            + "+' rect='+Math.round(r.width)+'x'+Math.round(r.height)"
            + "+' ch='+e.clientHeight+' sh='+e.scrollHeight"
            + "+' oy='+cs(e,'overflow-y')+' pos='+cs(e,'position')"
            + "+' h='+cs(e,'height')+' mh='+cs(e,'max-height')}"
            + "function pt(el,nm){if(!el){L.push('prog '+nm+' 无元素');return}"
            + "var b=el.scrollTop;el.scrollTop=b+120;var a=el.scrollTop;el.scrollTop=b;"
            + "L.push('prog '+nm+' 可程序滚动:'+(a!==b?'是':'否')+' '+b+'->'+a)}"
            + "function pd(e){var r=e.getBoundingClientRect();"
            + "var c=(typeof e.className==='string')?e.className:'';"
            + "return e.tagName+' cls='+c.substring(0,36)"
            + "+' rh='+Math.round(r.height)"
            + "+' ch='+e.clientHeight+' sh='+e.scrollHeight"
            + "+' oy='+cs(e,'overflow-y')+' pos='+cs(e,'position')"
            + "+' h='+cs(e,'height')+' mh='+cs(e,'max-height')}"
            + "function hostOf(el){try{var r=el.getRootNode();"
            + "return (r&&r.host)?r.host:null}catch(x){return null}}"
            + "function deepFind(root){"
            + "var scanned=0,hitF=null,hitP=null;"
            + "if(!root)return{scanned:0,hit:null,partial:false};"
            + "var stack=[root];"
            + "while(stack.length){"
            + "var n=stack.pop();if(!n)continue;"
            + "if(n.nodeType===3){scanned++;var v=n.nodeValue||'';"
            + "if(v.indexOf('批准记录')>=0){if(!hitF)hitF=n}"
            + "else if(v.indexOf('批准')>=0){if(!hitP)hitP=n}}"
            + "var chn=n.childNodes;"
            + "if(chn)for(var j=chn.length-1;j>=0;j--)stack.push(chn[j]);"
            + "if(n.nodeType===1&&n.shadowRoot)stack.push(n.shadowRoot)}"
            + "if(hitF)return{scanned:scanned,hit:hitF,partial:false};"
            + "if(hitP)return{scanned:scanned,hit:hitP,partial:true};"
            + "return{scanned:scanned,hit:null,partial:false}}"
            + "function chainUp(el,prefix,max){"
            + "var n=0,cur=el.parentElement||hostOf(el);"
            + "while(cur&&n<max){L.push(prefix+n+' '+ds(cur));"
            + "if(cur.tagName==='BODY')break;"
            + "cur=cur.parentElement||hostOf(cur);n++}}"
            + "var vv=window.visualViewport;"
            + "L.push('env iw='+innerWidth+' ih='+innerHeight+' dpr='+devicePixelRatio"
            + "+(vv?(' vv='+Math.round(vv.width)+'x'+Math.round(vv.height)+' s='+vv.scale):' vv=none'));"
            + "L.push('url='+location.href.substring(0,90));"
            + "var anyHit=false;"
            + "var vw=innerWidth,vh=innerHeight,OV=[],allE=document.querySelectorAll('*'),oi,oe,opos,orect;"
            + "for(oi=0;oi<allE.length;oi++){oe=allE[oi];opos=cs(oe,'position');"
            + "if(opos!=='fixed'&&opos!=='absolute')continue;"
            + "orect=oe.getBoundingClientRect();"
            + "if(opos==='absolute'&&orect.width*orect.height<0.3*vw*vh)continue;"
            + "OV.push({e:oe,r:orect,area:orect.width*orect.height,pos:opos})}"
            + "OV.sort(function(a,b){return b.area-a.area});"
            + "if(!OV.length)L.push('ov 无覆盖层');"
            + "for(oi=0;oi<OV.length&&oi<8;oi++){var ov=OV[oi];"
            + "var otxt=((ov.e.innerText||'').replace(/\\s+/g,' ')).substring(0,40);"
            + "var ocls=(typeof ov.e.className==='string')?ov.e.className:'';"
            + "L.push('ov'+(oi+1)+' '+ov.e.tagName+' cls='+ocls.substring(0,40)"
            + "+' rect='+Math.round(ov.r.width)+'x'+Math.round(ov.r.height)"
            + "+' z='+cs(ov.e,'z-index')+' oy='+cs(ov.e,'overflow-y')"
            + "+' pos='+ov.pos+' txt='+otxt)}"
            + "var frs=document.querySelectorAll('iframe'),k,fel,frect,fdoc,fres;"
            + "L.push('ifr 共 '+frs.length+' 个');"
            + "for(k=0;k<frs.length&&k<10;k++){fel=frs[k];frect=fel.getBoundingClientRect();"
            + "var fline='ifr'+(k+1)+' src='+(fel.src||'').substring(0,80)"
            + "+' rect='+Math.round(frect.width)+'x'+Math.round(frect.height);"
            + "fdoc=null;try{fdoc=fel.contentDocument}catch(x){}"
            + "if(!fdoc||!fdoc.body){L.push(fline+' 跨源不可读');continue}"
            + "fres=deepFind(fdoc.body);"
            + "if(fres.hit){anyHit=true;var fa=fres.hit.parentElement;"
            + "L.push(fline+' 命中'+(fres.partial?'「批准」':'「批准记录」'));"
            + "L.push('ifr'+(k+1)+' anchor '+ds(fa));"
            + "chainUp(fa,'ifr'+(k+1)+' aup',5)}"
            + "else L.push(fline+' 可读未命中(扫 '+fres.scanned+' 文本节点)')}"
            + "var panel=null,pk;"
            + "for(pk=0;pk<OV.length;pk++){if(OV[pk].pos!=='fixed')continue;"
            + "var ptx=OV[pk].e.innerText||'';"
            + "if(ptx.indexOf('预定任务')>=0||ptx.indexOf('批准记录')>=0){panel=OV[pk];break}}"
            + "if(!panel)for(pk=0;pk<OV.length;pk++){if(OV[pk].pos==='fixed'){panel=OV[pk];break}}"
            + "if(!panel)L.push('panel 无 fixed 弹层可倾卸');"
            + "else{var pcls=(typeof panel.e.className==='string')?panel.e.className:'';"
            + "var ptxt2=((panel.e.innerText||'').replace(/\\s+/g,' ')).substring(0,30);"
            + "L.push('panel '+panel.e.tagName+' cls='+pcls.substring(0,40)"
            + "+' rect='+Math.round(panel.r.width)+'x'+Math.round(panel.r.height)"
            + "+' oy='+cs(panel.e,'overflow-y')+' pos='+panel.pos+' txt='+ptxt2);"
            + "var Q=[],qk,shown=0,firstOver=null;"
            + "for(qk=0;qk<panel.e.children.length;qk++)Q.push({e:panel.e.children[qk],d:1});"
            + "while(Q.length&&shown<14){var cur=Q.shift(),ce=cur.e,cd2=cur.d;"
            + "var cr2=ce.getBoundingClientRect();"
            + "var ccl=(typeof ce.className==='string')?ce.className:'';"
            + "var skip=(ccl.indexOf('sr-only')>=0)||(cr2.width===0&&cr2.height===0);"
            + "if(!skip){shown++;L.push('p'+cd2+' '+'  '.repeat(cd2)+pd(ce));"
            + "if(!firstOver&&ce.scrollHeight>ce.clientHeight+20)firstOver=ce}"
            + "if(cd2<6){for(qk=0;qk<ce.children.length;qk++)Q.push({e:ce.children[qk],d:cd2+1})}}"
            + "if(firstOver)pt(firstOver,'panel');"
            + "else L.push('panel 内无溢出节点')}"
            + "var deep=deepFind(document.body||document.documentElement),anchor=null;"
            + "if(deep.hit){anyHit=true;anchor=deep.hit.parentElement;"
            + "L.push('深搜: 扫描文本节点 '+deep.scanned+' 个,命中'+(deep.partial?'「批准」':'「批准记录」'))}"
            + "else L.push('深搜: 扫描文本节点 '+deep.scanned+' 个,未命中');"
            + "if(anchor){"
            + "L.push('anchor '+ds(anchor));"
            + "var au=anchor.parentElement||hostOf(anchor),ad=0,at=false;"
            + "while(au&&ad<10){L.push('aup'+ad+' '+ds(au));"
            + "var aoy=cs(au,'overflow-y');"
            + "if(!at&&(aoy==='auto'||aoy==='scroll')){pt(au,'aup'+ad);at=true}"
            + "if(au===document.body)break;au=au.parentElement||hostOf(au);ad++}"
            + "if(!at)L.push('prog anchor链 无 auto/scroll 祖先');"
            + "}"
            + "var all=document.querySelectorAll('*'),C=[],i,e,oy,pos;"
            + "for(i=0;i<all.length&&C.length<6;i++){e=all[i];if(!e.clientHeight)continue;"
            + "if(e.scrollHeight>e.clientHeight+20){oy=cs(e,'overflow-y');pos=cs(e,'position');"
            + "if(oy==='auto'||oy==='scroll'||pos==='fixed'||pos==='absolute')C.push(e)}}"
            + "var upStart=-1,upCount=0;"
            + "if(!C.length){L.push('未找到可滚候选');"
            + "var de=document.documentElement,bd=document.body;"
            + "if(de)L.push('docEl ch='+de.clientHeight+' sh='+de.scrollHeight);"
            + "if(bd)L.push('body ch='+bd.clientHeight+' sh='+bd.scrollHeight)}"
            + "else{for(i=0;i<C.length;i++)L.push('cand'+(i+1)+' '+ds(C[i]));"
            + "var up=C[0].parentElement,d=0;upStart=L.length;"
            + "while(up&&d<10){L.push('up'+d+' '+ds(up));upCount++;"
            + "if(up===document.body)break;up=up.parentElement;d++}"
            + "for(i=0;i<C.length;i++)pt(C[i],'cand'+(i+1));"
            + "pt(document.scrollingElement,'scrollEl')}"
            + "var joined=L.join('\\n');"
            + "while(joined.length>2900&&upCount>4){L.splice(upStart+4,1);upCount--;joined=L.join('\\n')}"
            + "while(joined.length>2900&&upCount>2){L.splice(upStart+2,1);upCount--;joined=L.join('\\n')}"
            + "if(!anyHit)L.push('结论: 面板不在可达 DOM 内（未打开或跨源 iframe）');"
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
