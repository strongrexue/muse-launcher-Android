package com.seekstars.muselauncher;

/**
 * 状态卡探针（仅诊断构建 BuildConfig.DIAG 使用，正式版零调用、零行为变化）。
 *
 * 背景：muse.ai 页面顶部有一张动态头像状态卡（头像图 + 助手名 + 实时状态，
 * 如「空闲中」「努力工作中」）。PC 端主会话与旁聊都有；安卓 WebView 里主会话
 * 正常显示，旁聊页面里看不见——用户判断卡在 DOM 里、是被页面元素遮挡了，
 * 不是没渲染。本探针就是去验证这一判断：找到卡、量它的位置与样式，再用
 * elementsFromPoint 看它中心点上最顶层到底是谁、祖先链上有没有谁把它裁掉。
 *
 * 交互：DIAG 浮动按钮「抓状态卡」（MainActivity，与「抓滚动」并列）直接对
 * 当前账号 WebView 执行 {@link #SCRIPT}，结果逐行写 DiagLog（标签
 * StatusCard）。原生按钮的点击不经过页面，页面状态不会被点外关闭干扰。
 *
 * 结果文本分段：
 *   env/url/title 三行页面信息；
 *   候选卡（深搜含 shadow DOM）：(a) 内含 src/data-src/poster 含 avatar 的
 *   img/video、且子树文本含状态词（空闲中|努力工作|工作中|连接中|制作中|
 *   等待中|思考中）或含短助手名文本；(b) fixed/absolute、位于视口上部 25%
 *   内、内含圆形媒体元素。命中后按「最小元素」过滤（丢掉包住更小候选的
 *   祖先），每张一行：标签/class（120 字）/rect/position/z-index/opacity/
 *   visibility/display/innerText（60 字）；
 *   遮挡检查：对最像卡的候选（优先同时含媒体+状态词者）取中心点，报 rect
 *   状态（正常/零尺寸/中心在视口外）；正常时用 elementsFromPoint 报最上层
 *   3 个元素与卡在命中栈的深度，并沿候选祖先链（可经 shadow 宿主跳出）逐层
 *   报 overflow/position/z-index，找裁剪或遮盖来源；
 *   一个候选都没有时明打「未找到状态卡候选」，并附全页 fixed/absolute 总数
 *   与视口上部 25% 区域内这类元素的简表，供人工判读。
 *
 * 本类纯 Java、无 Android 依赖；结果解码/分行复用 {@link ScrollProbe} 的
 * decodeJsStringResult / splitForLog。JS 本身只能真机验，单测只锁关键片段。
 */
public final class StatusCardProbe {

    private StatusCardProbe() {
    }

    /** 探针 JS：自执行函数，整体 try/catch，出错把错误信息作为结果返回。 */
    public static final String SCRIPT =
            "(function(){try{"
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
            + "function rs(r){return Math.round(r.left)+','+Math.round(r.top)"
            + "+' '+Math.round(r.width)+'x'+Math.round(r.height)}"
            + "function isAnc(a,e){var cur=e;"
            + "while(cur){if(cur===a)return true;cur=cur.parentElement||hostOf(cur)}"
            + "return false}"
            + "var STATUS=/空闲中|努力工作|工作中|连接中|制作中|等待中|思考中/;"
            + "var ALL=[];"
            + "(function(){var stack=[document.documentElement];"
            + "while(stack.length){var n=stack.pop();if(!n||n.nodeType!==1)continue;"
            + "ALL.push(n);"
            + "var ch=n.children;if(ch)for(var i=ch.length-1;i>=0;i--)stack.push(ch[i]);"
            + "if(n.shadowRoot){var sc=n.shadowRoot.children;"
            + "if(sc)for(var j=sc.length-1;j>=0;j--)stack.push(sc[j])}}})();"
            + "function mediaList(e){var out=[];"
            + "try{var ms=e.querySelectorAll('img,video');"
            + "for(var i=0;i<ms.length;i++)out.push(ms[i])}catch(x){}"
            + "if(e.shadowRoot){try{var m2=e.shadowRoot.querySelectorAll('img,video');"
            + "for(var j=0;j<m2.length;j++)out.push(m2[j])}catch(x){}}"
            + "return out}"
            + "function avatarMedia(e){var ms=mediaList(e);"
            + "for(var i=0;i<ms.length;i++){var m=ms[i],s='';"
            + "try{s=(m.getAttribute('src')||'')+' '+(m.getAttribute('data-src')||'')"
            + "+' '+(m.getAttribute('poster')||'')+' '+(m.src||'')+' '+(m.currentSrc||'')}catch(x){}"
            + "if(s.toLowerCase().indexOf('avatar')>=0)return m}"
            + "return null}"
            + "function nameOf(e){var stack=[];"
            + "function pk(x){var ch=x.children;"
            + "if(ch)for(var i=0;i<ch.length;i++)stack.push(ch[i]);"
            + "if(x.shadowRoot){var sc=x.shadowRoot.children;"
            + "if(sc)for(var j=0;j<sc.length;j++)stack.push(sc[j])}}"
            + "pk(e);var g=0;"
            + "while(stack.length&&g++<400){var n=stack.pop();"
            + "if(!n||n.nodeType!==1)continue;"
            + "var own='',cn=n.childNodes;"
            + "if(cn)for(var k=0;k<cn.length;k++)"
            + "{if(cn[k].nodeType===3)own+=cn[k].nodeValue||''}"
            + "own=own.replace(/\\s+/g,' ').trim();"
            + "if(own.length>=1&&own.length<=12&&!STATUS.test(own))return own;"
            + "pk(n)}"
            + "return null}"
            + "function isRound(el){var br=cs(el,'border-radius');"
            + "if(!br||br==='?')return false;"
            + "if(br.indexOf('50%')>=0)return true;"
            + "var r;try{r=el.getBoundingClientRect()}catch(x){return false}"
            + "var mn=Math.min(r.width,r.height);if(mn<=0)return false;"
            + "var px=parseFloat(br.split(' ')[0]);"
            + "return !isNaN(px)&&px>=mn/2-2}"
            + "function roundMedia(e){var ms=mediaList(e);"
            + "for(var i=0;i<ms.length;i++){if(isRound(ms[i]))return ms[i];"
            + "var p=ms[i].parentElement;if(p&&isRound(p))return ms[i]}"
            + "return null}"
            + "var iw=innerWidth,ih=innerHeight;"
            + "L.push('env iw='+iw+' ih='+ih+' dpr='+devicePixelRatio);"
            + "L.push('url='+(location.href||'').substring(0,90));"
            + "L.push('title='+((document.title||'').substring(0,60)));"
            + "var CANDS=[];"
            + "for(var i2=0;i2<ALL.length;i2++){var e2=ALL[i2];"
            + "if(e2.tagName==='SCRIPT'||e2.tagName==='STYLE')continue;"
            + "var hasKids=(e2.children&&e2.children.length>0)||!!e2.shadowRoot;"
            + "if(!hasKids)continue;"
            + "var r2;try{r2=e2.getBoundingClientRect()}catch(x){continue}"
            + "var pos2=cs(e2,'position');"
            + "var am2=avatarMedia(e2);"
            + "var st2=am2?STATUS.test(txt(e2,300)):false;"
            + "var nm2=(am2&&!st2)?nameOf(e2):null;"
            + "var kind='';"
            + "if(am2&&(st2||nm2))kind='a';"
            + "if(!kind&&(pos2==='fixed'||pos2==='absolute')"
            + "&&r2.top<ih*0.25&&r2.bottom>0&&r2.width>0&&roundMedia(e2))kind='b';"
            + "if(kind){var sc2=(st2?4:0)+(am2?2:0)"
            + "+((pos2==='fixed'||pos2==='absolute')?1:0)"
            + "+((r2.top<ih*0.25&&r2.bottom>0)?1:0);"
            + "CANDS.push({e:e2,r:r2,pos:pos2,am:am2,st:st2,nm:nm2,kind:kind,"
            + "score:sc2,area:r2.width*r2.height})}}"
            + "var MIN=CANDS.filter(function(c){"
            + "for(var j2=0;j2<CANDS.length;j2++)"
            + "{if(CANDS[j2]!==c&&isAnc(c.e,CANDS[j2].e))return false}"
            + "return true});"
            + "MIN.sort(function(x,y){return (y.score-x.score)||(x.area-y.area)});"
            + "if(!MIN.length){"
            + "L.push('未找到状态卡候选');"
            + "var FA=[];"
            + "for(var i3=0;i3<ALL.length;i3++){var e3=ALL[i3];"
            + "var p3=cs(e3,'position');"
            + "if(p3==='fixed'||p3==='absolute'){var r3;"
            + "try{r3=e3.getBoundingClientRect()}catch(x){continue}"
            + "FA.push({e:e3,r:r3,pos:p3,area:r3.width*r3.height})}}"
            + "L.push('fixed/absolute 共 '+FA.length+' 个');"
            + "var TOP=FA.filter(function(f){return f.r.top<ih*0.25&&f.r.bottom>0});"
            + "TOP.sort(function(x,y){return y.area-x.area});"
            + "L.push('顶部区(视口上 25%) fixed/absolute '+TOP.length+' 个');"
            + "for(var i4=0;i4<TOP.length&&i4<10;i4++){var t4=TOP[i4];"
            + "L.push('t'+(i4+1)+' '+t4.e.tagName+' cls='+clz(t4.e,48)"
            + "+' rect='+rs(t4.r)+' pos='+t4.pos+' txt='+txt(t4.e,20))}"
            + "return L.join('\\n')}"
            + "for(var i5=0;i5<MIN.length&&i5<6;i5++){var c5=MIN[i5];"
            + "L.push('card'+(i5+1)+' '+c5.e.tagName+' cls='+clz(c5.e,120)"
            + "+' rect='+rs(c5.r)+' pos='+c5.pos+' z='+cs(c5.e,'z-index')"
            + "+' op='+cs(c5.e,'opacity')+' vis='+cs(c5.e,'visibility')"
            + "+' disp='+cs(c5.e,'display')+' kind='+c5.kind"
            + "+(c5.st?' 状态词:有':'')+(c5.nm?(' 名:'+c5.nm):'')"
            + "+' txt='+txt(c5.e,60))}"
            + "var bst=MIN[0],brt=bst.r;"
            + "var cx=Math.round(brt.left+brt.width/2),"
            + "cy=Math.round(brt.top+brt.height/2);"
            + "var state=(brt.width===0||brt.height===0)?'零尺寸'"
            + ":((cx<0||cy<0||cx>iw||cy>ih)?'中心在视口外':'正常');"
            + "L.push('best 中心='+cx+','+cy+' rect状态='+state);"
            + "if(state==='正常'){"
            + "var hits=[];"
            + "try{if(document.elementsFromPoint)hits=document.elementsFromPoint(cx,cy);"
            + "else{var one=document.elementFromPoint(cx,cy);if(one)hits=[one]}}catch(x){}"
            + "if(!hits.length)L.push('hit 无（elementsFromPoint 返回空）');"
            + "var depth=-1;"
            + "for(var hi2=0;hi2<hits.length&&hi2<3;hi2++){var hh=hits[hi2];"
            + "if(!hh)continue;"
            + "var rel=(hh===bst.e)?'卡本身'"
            + ":(isAnc(bst.e,hh)?'卡后代':(isAnc(hh,bst.e)?'卡祖先/宿主':'无关'));"
            + "if(depth<0&&(hh===bst.e||isAnc(bst.e,hh)))depth=hi2;"
            + "var hr2;try{hr2=hh.getBoundingClientRect()}catch(x){hr2=null}"
            + "L.push('hit'+(hi2+1)+' '+hh.tagName+' cls='+clz(hh,60)"
            + "+(hr2?(' rect='+rs(hr2)):'')+' z='+cs(hh,'z-index')+' rel='+rel)}"
            + "if(hits.length)L.push(depth>=0"
            + "?('卡在命中栈深度='+depth+'（0=最上层）')"
            + ":'卡不在命中栈内（被完全盖住）')}"
            + "var cur2=bst.e.parentElement||hostOf(bst.e),un2=0;"
            + "while(cur2&&un2<8){var ur2;"
            + "try{ur2=cur2.getBoundingClientRect()}catch(x){break}"
            + "L.push('up'+un2+' '+cur2.tagName+' cls='+clz(cur2,36)"
            + "+' rect='+rs(ur2)+' ov='+cs(cur2,'overflow')"
            + "+' oy='+cs(cur2,'overflow-y')+' pos='+cs(cur2,'position')"
            + "+' z='+cs(cur2,'z-index'));"
            + "if(cur2.tagName==='BODY')break;"
            + "cur2=cur2.parentElement||hostOf(cur2);un2++}"
            + "return L.join('\\n');"
            + "}catch(e){return 'probe-error: '+((e&&e.message)||e)}})()";
}
