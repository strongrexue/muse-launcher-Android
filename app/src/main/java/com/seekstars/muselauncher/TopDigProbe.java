package com.seekstars.muselauncher;

/**
 * 深挖顶部探针（仅诊断构建 BuildConfig.DIAG 使用，正式版零调用、零行为变化）。
 *
 * 背景：动态头像状态卡（group/status-avatar / hatch-muse-charm-*）在主会话页
 * 有、旁聊页（/thread/&lt;id&gt;）用 {@link StatusCardProbe} 按类名与状态词深搜
 * （含 shadow DOM）找不到，顶部 fixed/absolute 元素也只有 7~10 个、无卡。
 * 但用户 2026-12-06 23:12 的截图显示：旁聊页顶部中央出现了一个活动胶囊
 * （文案「更新后端逻辑」，带图标），与会话标题胶囊在同一位置互相重叠——
 * thread 视图里有状态元素在工作，只是形态与主会话的卡不同。用户据此判断
 * 卡是被遮挡/折叠而非不存在。本探针把顶部区域一次性挖干净，分清
 * 「存在但被藏/被盖」与「确实不存在」。
 *
 * 与前六个探针的区别：本探针不重载页面、不改 UA/视口/JS 环境，点按钮即对
 * 当前页面执行一次 {@link #SCRIPT}。正因如此，执行前必须确认没有任何伪装
 * 探针开着（桌面/宽视口/环境伪装/全伪装任一开启都会污染页面环境），
 * MainActivity 在开启状态下直接跳过并打一行「TopDig 跳过: 有探针开启中」。
 *
 * 结果分段（每行带段前缀，便于在日志里引用）：
 *   env/url/title 三行页面信息（与既有探针一致）；
 *   活动胶囊（cap）：顶部 160px 内、textContent 含「更新后端逻辑」（一档）
 *   或匹配 /(逻辑|思考|运行|执行|更新|生成)/ 且文本较短（二档）的最小元素，
 *   输出其 tag/class/rect/position/z-index/display/visibility/opacity，
 *   再向上 6 层父链（cap-up0..5），及其父元素内的兄弟元素清单（cap-sib）；
 *   找不到时明打「cap 未找到活动胶囊」；
 *   顶部带（top）：所有与视口顶部 160px 带相交、非零尺寸的元素（含 in-flow，
 *   深搜含 shadow DOM），按面积降序最多 40 行，超出注明截断；
 *   头像候选（med/avc）：全页 IMG/VIDEO 逐个输出 src 前 80 字（blob: 另加
 *   [blob] 标记）/class/rect/visibility；class 含 avatar（不区分大小写、
 *   且未在 med 段出现过）的元素同样输出；
 *   命中栈（stack44/stack90）：对 (iw/2, 44) 与 (iw/2, 90) 两点各做
 *   elementsFromPoint，全栈逐层输出 tag/class/rect；
 *   隐藏嫌疑（hid）：全页 class 含 status/charm/avatar（不区分大小写）且
 *   computed display:none 或 visibility:hidden 或 rect 高为 0 的元素——
 *   这类正是「被折叠/被藏」的证据，逐个输出并注明命中原因 why。
 *
 * 结果字符上限比 ScrollProbe 大（{@link #MAX_RESULT_CHARS}）：顶部带 40 行
 * 加媒体清单远超 3000 字符，沿用 ScrollProbe 的上限会把后半段截没；行数
 * 仍受 DiagLog 300 行环形缓冲约束，各段都设了行数上限与截断注记。
 * 解码复用 {@link ScrollProbe#decodeJsStringResult}，分行用本类
 * {@link #splitForLog}（同逻辑、不同上限）。JS 本身只能真机验，单测只锁
 * 关键片段。
 */
public final class TopDigProbe {

    /** 结果文本上限（字符）：比 ScrollProbe 的 3000 大，容纳顶部带全量清单 */
    static final int MAX_RESULT_CHARS = 20000;

    private TopDigProbe() {
    }

    /** DIAG 浮动按钮文案。 */
    public static final String BUTTON_TEXT = "深挖顶部";

    /** 探针 JS：自执行函数，整体 try/catch，出错把错误信息作为结果返回。 */
    public static final String SCRIPT =
            "(function(){try{"
            + "if(window.__museTopDigRunning)return 'TopDig 执行中，跳过重复执行';"
            + "window.__museTopDigRunning=true;"
            + "var L=[];"
            + "function cs(e,p){try{var w=(e.ownerDocument&&e.ownerDocument.defaultView)||window;"
            + "return w.getComputedStyle(e).getPropertyValue(p)}catch(x){return '?'}}"
            + "function hostOf(el){try{var r=el.getRootNode();"
            + "return (r&&r.host)?r.host:null}catch(x){return null}}"
            + "function clz(e,n){var c=(typeof e.className==='string')?e.className:'';"
            + "return c.substring(0,n)}"
            + "function txt(e,n){var t='';"
            + "try{t=(e.textContent||'').replace(/\\s+/g,' ').trim()}catch(x){}"
            + "return t.substring(0,n)}"
            + "function rawTxt(e){var t='';"
            + "try{t=(e.textContent||'').replace(/\\s+/g,' ').trim()}catch(x){}"
            + "return t}"
            + "function rs(r){return Math.round(r.left)+','+Math.round(r.top)"
            + "+' '+Math.round(r.width)+'x'+Math.round(r.height)}"
            + "function rectOf(e){try{return e.getBoundingClientRect()}catch(x){return null}}"
            + "var iw=innerWidth,ih=innerHeight;"
            + "L.push('env iw='+iw+' ih='+ih+' dpr='+devicePixelRatio);"
            + "L.push('url='+(location.href||'').substring(0,90));"
            + "L.push('title='+((document.title||'').substring(0,60)));"
            + "var ALL=[];"
            + "(function(){var stack=[document.documentElement];"
            + "while(stack.length){var n=stack.pop();if(!n||n.nodeType!==1)continue;"
            + "ALL.push(n);"
            + "var ch=n.children;if(ch)for(var i=ch.length-1;i>=0;i--)stack.push(ch[i]);"
            + "if(n.shadowRoot){var sc=n.shadowRoot.children;"
            + "if(sc)for(var j=sc.length-1;j>=0;j--)stack.push(sc[j])}}})();"
            + "var BAND=160;"
            + "var bandEls=[];"
            + "for(var bi=0;bi<ALL.length;bi++){var be=ALL[bi];"
            + "if(be.tagName==='SCRIPT'||be.tagName==='STYLE')continue;"
            + "var br=rectOf(be);"
            + "if(br&&br.top<BAND&&br.bottom>0&&br.width>0&&br.height>0)"
            + "bandEls.push({e:be,r:br,area:br.width*br.height})}"
            + "var ACT=/逻辑|思考|运行|执行|更新|生成/;"
            + "var asc=bandEls.slice().sort(function(x,y){return x.area-y.area});"
            + "var cap=null;"
            + "for(var ci=0;ci<asc.length&&!cap;ci++){var ct=rawTxt(asc[ci].e);"
            + "if(ct.length<=80&&ct.indexOf('更新后端逻辑')>=0)cap=asc[ci]}"
            + "if(!cap)for(var cj=0;cj<asc.length&&!cap;cj++){var ct2=rawTxt(asc[cj].e);"
            + "if(ct2.length<=60&&ACT.test(ct2))cap=asc[cj]}"
            + "if(cap){"
            + "L.push('cap '+cap.e.tagName+' cls='+clz(cap.e,48)"
            + "+' rect='+rs(cap.r)+' pos='+cs(cap.e,'position')"
            + "+' z='+cs(cap.e,'z-index')+' disp='+cs(cap.e,'display')"
            + "+' vis='+cs(cap.e,'visibility')+' op='+cs(cap.e,'opacity')"
            + "+' txt='+txt(cap.e,40));"
            + "var cur=cap.e.parentElement||hostOf(cap.e),un=0;"
            + "while(cur&&un<6){var ur=rectOf(cur);"
            + "L.push('cap-up'+un+' '+cur.tagName+' cls='+clz(cur,36)"
            + "+' rect='+(ur?rs(ur):'?')+' pos='+cs(cur,'position')"
            + "+' z='+cs(cur,'z-index'));"
            + "if(cur.tagName==='BODY')break;"
            + "cur=cur.parentElement||hostOf(cur);un++}"
            + "var par=cap.e.parentElement;"
            + "if(par&&par.children){"
            + "L.push('cap 父元素子元素共 '+par.children.length+' 个');"
            + "for(var si=0;si<par.children.length&&si<12;si++){var sb=par.children[si];"
            + "var sr=rectOf(sb);"
            + "L.push('cap-sib'+si+' '+sb.tagName+' cls='+clz(sb,36)"
            + "+' rect='+(sr?rs(sr):'?')+' txt='+txt(sb,20))}"
            + "if(par.children.length>12)"
            + "L.push('cap-sib 已截断: 共 '+par.children.length+' 个，仅列前 12')"
            + "}else L.push('cap-sib 无父元素（或父元素在 shadow 根下）')"
            + "}else L.push('cap 未找到活动胶囊（顶部 160px 内无匹配文案元素）');"
            + "var TB=bandEls.slice().sort(function(x,y){return y.area-x.area});"
            + "L.push('顶部带 共 '+TB.length+' 个元素（与顶部 160px 相交、非零尺寸）');"
            + "for(var ti=0;ti<TB.length&&ti<40;ti++){var te=TB[ti];"
            + "L.push('top'+(ti+1)+' '+te.e.tagName+' cls='+clz(te.e,48)"
            + "+' rect='+rs(te.r)+' pos='+cs(te.e,'position')"
            + "+' vis='+cs(te.e,'visibility')+' disp='+cs(te.e,'display')"
            + "+' op='+cs(te.e,'opacity')+' txt='+txt(te.e,24))}"
            + "if(TB.length>40)L.push('顶部带 已截断: 共 '+TB.length+' 个，仅列前 40');"
            + "function srcOf(m){var s='';"
            + "try{s=m.currentSrc||m.src||m.getAttribute('src')||''}catch(x){}"
            + "if(!s)return '(空)';"
            + "return s.substring(0,80)+(s.indexOf('blob:')===0?' [blob]':'')}"
            + "var MED=[],AVC=[],seen=[];"
            + "for(var mi=0;mi<ALL.length;mi++){var me=ALL[mi];"
            + "if(me.tagName==='IMG'||me.tagName==='VIDEO'){MED.push(me);seen.push(me)}}"
            + "for(var ai=0;ai<ALL.length;ai++){var ae=ALL[ai];"
            + "if(seen.indexOf(ae)>=0)continue;"
            + "if(clz(ae,1000).toLowerCase().indexOf('avatar')>=0)AVC.push(ae)}"
            + "L.push('媒体 IMG/VIDEO 共 '+MED.length+' 个');"
            + "for(var mj=0;mj<MED.length&&mj<60;mj++){var md=MED[mj];var mr=rectOf(md);"
            + "L.push('med'+(mj+1)+' '+md.tagName+' cls='+clz(md,40)"
            + "+' rect='+(mr?rs(mr):'?')+' vis='+cs(md,'visibility')"
            + "+' src='+srcOf(md))}"
            + "if(MED.length>60)L.push('媒体 已截断: 共 '+MED.length+' 个，仅列前 60');"
            + "L.push('avatar 类名元素 共 '+AVC.length+' 个（媒体段已列出的不重复）');"
            + "for(var aj=0;aj<AVC.length&&aj<40;aj++){var av=AVC[aj];var ar=rectOf(av);"
            + "L.push('avc'+(aj+1)+' '+av.tagName+' cls='+clz(av,40)"
            + "+' rect='+(ar?rs(ar):'?')+' vis='+cs(av,'visibility')"
            + "+' src='+srcOf(av))}"
            + "if(AVC.length>40)"
            + "L.push('avatar 类名 已截断: 共 '+AVC.length+' 个，仅列前 40');"
            + "function stackAt(y,label){var pts=[];"
            + "try{if(document.elementsFromPoint)"
            + "pts=document.elementsFromPoint(Math.round(iw/2),y)||[]}catch(x){}"
            + "if(!pts.length){try{var one=document.elementFromPoint(Math.round(iw/2),y);"
            + "if(one)pts=[one]}catch(x){}}"
            + "L.push(label+' 命中 '+pts.length+' 层');"
            + "for(var hi=0;hi<pts.length&&hi<12;hi++){var hh=pts[hi];if(!hh)continue;"
            + "var hr=rectOf(hh);"
            + "L.push(label+'-'+hi+' '+hh.tagName+' cls='+clz(hh,48)"
            + "+' rect='+(hr?rs(hr):'?'))}}"
            + "stackAt(44,'stack44');"
            + "stackAt(90,'stack90');"
            + "var HID=[];"
            + "for(var di=0;di<ALL.length;di++){var de2=ALL[di];"
            + "var dcl=clz(de2,1000).toLowerCase();"
            + "if(dcl.indexOf('status')<0&&dcl.indexOf('charm')<0"
            + "&&dcl.indexOf('avatar')<0)continue;"
            + "var dr=rectOf(de2);"
            + "var dd=cs(de2,'display'),dv=cs(de2,'visibility');"
            + "var why=(dd==='none')?'disp:none'"
            + ":((dv==='hidden')?'vis:hidden':((dr&&dr.height===0)?'h=0':''));"
            + "if(why)HID.push({e:de2,r:dr,why:why})}"
            + "L.push('隐藏嫌疑 共 '+HID.length"
            + "+' 个（class 含 status/charm/avatar 且 disp:none / vis:hidden / 高=0）');"
            + "for(var dj=0;dj<HID.length&&dj<20;dj++){var hd=HID[dj];"
            + "L.push('hid'+(dj+1)+' '+hd.e.tagName+' cls='+clz(hd.e,48)"
            + "+' rect='+(hd.r?rs(hd.r):'?')+' why='+hd.why"
            + "+' txt='+txt(hd.e,24))}"
            + "if(HID.length>20)"
            + "L.push('隐藏嫌疑 已截断: 共 '+HID.length+' 个，仅列前 20');"
            + "window.__museTopDigRunning=false;"
            + "return L.join('\\n');"
            + "}catch(e){try{window.__museTopDigRunning=false}catch(x){}"
            + "return 'probe-error: '+((e&&e.message)||e)}})()";

    /**
     * 结果文本分行：与 {@link ScrollProbe#splitForLog} 同逻辑（截断后末行加
     * 标记、按换行切分、去掉空行），但上限用本类的 {@link #MAX_RESULT_CHARS}。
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
