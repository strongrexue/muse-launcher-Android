package com.seekstars.muselauncher;

/**
 * 面板滚动救援（纯 Java、无 Android 依赖，可单元测试）。
 *
 * 病理（真机探针实证）：muse.ai 的抽屉式面板（vaul/Radix，如预定任务面板）内有
 * 几何完好的滚动容器（overflowY=auto、scrollHeight 远大于 clientHeight，程序设
 * scrollTop 可完整滚动），但手指滑不动——手势滚动被页面手势库接管（容器链
 * touch-action 被设为 none，浏览器不做原生滚动、由库在 pointermove 里自己滚），
 * 该机制在启动器 WebView 里失效。聊天列表非此机制，滚动正常。
 *
 * 对策：注入脚本持续监测页面，命中「position:fixed 且面积 ≥ 视口 40% 的弹层，
 * 其后代存在真正的滚动容器」时，给弹层根打 class {@code muse-scroll-rescue}，
 * 并注入全局样式 {@code .muse-scroll-rescue, .muse-scroll-rescue * {
 * touch-action: pan-y !important; }}，让触摸链的 touch-action 交集恢复 pan-y，
 * 由 WebView 原生滚动接管。只作用于命中的弹层，页面其他区域零干预；无弹层
 * 命中时不打标、不注样式。
 *
 * React 重渲染可能抹掉 class 或样式元素：MutationObserver 防抖重扫，命中即
 * 补打/补注（幂等：已打标且样式在场则跳过，不重复上报）。
 *
 * DIAG 通道：每次新打标经既有桥 MuseDownload.noteScrollRescue 回传一行
 * （弹层/容器 class 与打标前三处 computed touch-action），原生侧仅在
 * BuildConfig.DIAG 时写 DiagLog（标签 ScrollRescue），正式版静默；同时镜像
 * 存入 window.__museScrollRescueLog 供探针读取。
 */
public final class PanelScrollRescue {

    private PanelScrollRescue() {
    }

    public static String buildRescueScript() {
        return "(function(){try{"
                + "if(window.__museScrollRescue)return;"
                + "window.__museScrollRescue=true;"
                + "var CLS='muse-scroll-rescue';"
                + "var STYLE_ID='muse-scroll-rescue-style';"
                + "var log=[];"
                + "window.__museScrollRescueLog=log;"
                + "function gcs(el){try{return window.getComputedStyle(el);}catch(e){return null;}}"
                + "function cls40(el){try{var c=el.className;"
                + "if(typeof c!=='string')c='';return c.slice(0,40);}catch(e){return '';}}"
                + "function taOf(el){if(!el)return '-';var st=gcs(el);"
                + "return st?(st.touchAction||'auto'):'-';}"
                + "function report(s){log.push(s);"
                + "try{var b=window.MuseDownload;"
                + "if(b&&b.noteScrollRescue)b.noteScrollRescue(s);}catch(e){}}"
                + "function ensureStyle(){"
                + "if(document.getElementById(STYLE_ID))return;"
                + "var st=document.createElement('style');"
                + "st.id=STYLE_ID;"
                + "st.textContent='.'+CLS+',.'+CLS+' *{touch-action:pan-y !important;}';"
                + "(document.head||document.documentElement).appendChild(st);}"
                + "function findScroller(root){"
                + "var nodes;try{nodes=root.querySelectorAll('*');}catch(e){return null;}"
                + "var n=Math.min(nodes.length,800);"
                + "for(var i=0;i<n;i++){var el=nodes[i];"
                + "if(el.scrollHeight>el.clientHeight+20){"
                + "var st=gcs(el);"
                + "if(st&&(st.overflowY==='auto'||st.overflowY==='scroll'))return el;}}"
                + "return null;}"
                + "function mark(el,sc){"
                // touch-action 必须在打标之前读：打标后会被自家样式改成 pan-y
                + "var tRoot=taOf(el),tSc=taOf(sc),"
                + "tChild=taOf(sc?sc.firstElementChild:null);"
                + "ensureStyle();"
                + "el.classList.add(CLS);"
                + "report('打标: 弹层='+cls40(el)+' | 容器='+cls40(sc)"
                + "+' | 打标前touch-action 弹层根='+tRoot+' 容器='+tSc+' 容器首子='+tChild);}"
                + "function scan(){try{"
                + "var vw=window.innerWidth||0,vh=window.innerHeight||0;"
                + "if(vw<=0||vh<=0)return;"
                + "var minArea=vw*vh*0.4;"
                + "var root=document.body||document.documentElement;"
                + "if(!root||!root.querySelectorAll)return;"
                + "var all=root.querySelectorAll('*');"
                + "var anyMarked=false;"
                + "for(var i=0;i<all.length;i++){var el=all[i];"
                + "if(el.classList&&el.classList.contains(CLS)){anyMarked=true;continue;}"
                + "var r;try{r=el.getBoundingClientRect();}catch(e){continue;}"
                + "if(!r||r.width*r.height<minArea)continue;"
                + "var st=gcs(el);"
                + "if(!st||st.position!=='fixed')continue;"
                + "var sc=findScroller(el);"
                + "if(sc)mark(el,sc);}"
                // 已打标但样式被抹掉时补注（打标本身走上面的命中路径）
                + "if(anyMarked)ensureStyle();"
                + "}catch(e){}}"
                + "var timer=null;"
                + "function schedule(){"
                + "if(timer)return;"
                + "timer=setTimeout(function(){timer=null;scan();},300);}"
                + "try{"
                + "var mo=new MutationObserver(schedule);"
                + "mo.observe(document.documentElement,"
                + "{childList:true,subtree:true,attributes:true,"
                + "attributeFilter:['class','style']});"
                + "}catch(e){}"
                + "scan();"
                + "}catch(e){}})();";
    }
}
