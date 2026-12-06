package com.seekstars.muselauncher;

/**
 * 面板滚动救援（纯 Java、无 Android 依赖，可单元测试）。
 *
 * 病理（真机探针实证）：muse.ai 的抽屉式面板（vaul/Radix，如预定任务面板、批准
 * 记录面板，同一组件）内有几何完好的滚动容器（overflowY=auto、scrollHeight 远
 * 大于 clientHeight，程序设 scrollTop 可完整滚动），但手指滑不动。
 *
 * v1 曾假设手势库把容器链 touch-action 设为 none、浏览器不做原生滚动；debug8
 * 真机日志证伪：打标前弹层根/容器/容器首子三处 computed touch-action 全是
 * auto。结论：容器健康 + touch-action auto + 程序可滚 + 手指不可滚 ⇒ 页面 JS
 * 在事件层吃掉了手势（抽屉/滚动锁类库在 document 级以 non-passive 监听
 * touchmove/wheel/pointermove 并 preventDefault 或做拖拽接管，容器收不到原生
 * 滚动手势）。聊天列表非此机制，滚动正常。
 *
 * 对策 v2（两层）：
 * 1. v1 打标保留（无害）：持续监测页面，命中「position:fixed 且面积 ≥ 视口
 *    40% 的弹层，其后代存在真正的滚动容器」时给弹层根打 class
 *    {@code muse-scroll-rescue} 并注入 touch-action: pan-y 样式。打标同时是
 *    守卫的作用域标记。
 * 2. 手势守卫（v2 新增）：注入时在 document 捕获阶段注册一组监听（页面生命
 *    周期只注册一次）。手势起点（touchstart/pointerdown）落在已打标弹层内的
 *    可滚区域时记为「受保护手势」；其 touchmove/pointermove 在捕获阶段被
 *    stopPropagation + stopImmediatePropagation 挡下，页面 JS 的手势处理收不到
 *    move 事件——但绝不 preventDefault，原生滚动靠 touch-action auto 自行发
 *    生。wheel 同理：目标在弹层可滚区内且容器能沿 deltaY 方向继续滚时挡下传
 *    播、不 preventDefault（为 Windows 端同机制预留，安卓无害）。起点不在已
 *    打标弹层内的一切手势/滚轮完全放行，聊天页零干预。
 *
 * React 重渲染可能抹掉 class 或样式元素：MutationObserver 防抖重扫，命中即
 * 补打/补注（幂等：已打标且样式在场则跳过，不重复上报）。
 *
 * DIAG 通道：经既有桥 MuseDownload.noteScrollRescue 回传，原生侧仅在
 * BuildConfig.DIAG 时写 DiagLog（标签 ScrollRescue），正式版静默；同时镜像
 * 存入 window.__museScrollRescueLog 供探针读取。回传内容：每次新打标一行
 * （弹层/容器 class、打标前三处 computed touch-action、弹层根及祖先链上的
 * data-* 属性名清单，帮助确认手势库）；守卫真正拦截到 move 事件时回传一行
 * 「守卫已拦截手势（页面 JS 未收到 move）」，同一页面最多报 3 次。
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
                // 弹层根及祖先链上的 data-* 属性名（去重、上限 12），帮助确认手势库
                + "function dataAttrs(el){var seen={},out=[];var n=0;"
                + "while(el&&n<8){"
                + "if(el.attributes){"
                + "for(var i=0;i<el.attributes.length;i++){"
                + "var nm=el.attributes[i].name;"
                + "if(nm&&nm.indexOf('data-')===0&&!seen[nm]){"
                + "seen[nm]=1;out.push(nm);"
                + "if(out.length>=12)return out.join(',');}}}"
                + "el=el.parentElement;n++;}"
                + "return out.join(',');}"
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
                + "var da=dataAttrs(el);"
                + "ensureStyle();"
                + "el.classList.add(CLS);"
                + "report('打标: 弹层='+cls40(el)+' | 容器='+cls40(sc)"
                + "+' | 打标前touch-action 弹层根='+tRoot+' 容器='+tSc+' 容器首子='+tChild"
                + "+' | data-attrs='+(da?da:'-'));}"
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
                // ---- v2 手势守卫 ----
                // 自 target 沿祖先链找：先遇到的真滚动容器，且其上（或其自身）有已打标弹层时返回它
                + "function findRescueScroller(target){"
                + "var el=target,sc=null,n=0;"
                + "while(el&&el.nodeType===1&&n<60){"
                + "if(el.classList&&el.classList.contains(CLS)){"
                + "if(!sc&&el.scrollHeight>el.clientHeight+20){"
                + "var st0=gcs(el);"
                + "if(st0&&(st0.overflowY==='auto'||st0.overflowY==='scroll'))sc=el;}"
                + "return sc;}"
                + "if(!sc&&el.scrollHeight>el.clientHeight+20){"
                + "var st=gcs(el);"
                + "if(st&&(st.overflowY==='auto'||st.overflowY==='scroll'))sc=el;}"
                + "el=el.parentElement;n++;}"
                + "return null;}"
                + "function canScrollY(el,dy){"
                + "if(!el||!dy)return false;"
                + "if(dy>0)return el.scrollTop+el.clientHeight<el.scrollHeight-1;"
                + "return el.scrollTop>0;}"
                + "var protTouch={},protPtr={},guardReports=0;"
                + "function guardReport(){"
                + "if(guardReports>=3)return;"
                + "guardReports++;"
                + "report('守卫已拦截手势（页面 JS 未收到 move）');}"
                + "function onStartTouch(e){try{"
                + "var ts=e.changedTouches||[];"
                + "for(var i=0;i<ts.length;i++){var t=ts[i];"
                + "if(findRescueScroller(t.target||e.target))protTouch[t.identifier]=true;}"
                + "}catch(err){}}"
                + "function onStartPtr(e){try{"
                + "if(findRescueScroller(e.target))protPtr[e.pointerId]=true;"
                + "}catch(err){}}"
                + "function onMoveTouch(e){try{"
                + "var ts=e.changedTouches||[];"
                + "for(var i=0;i<ts.length;i++){"
                + "if(protTouch[ts[i].identifier]){"
                // 只挡传播、绝不 preventDefault：原生滚动靠 touch-action auto 自行发生
                + "e.stopPropagation();e.stopImmediatePropagation();"
                + "guardReport();return;}}"
                + "}catch(err){}}"
                + "function onMovePtr(e){try{"
                + "if(protPtr[e.pointerId]){"
                + "e.stopPropagation();e.stopImmediatePropagation();"
                + "guardReport();}"
                + "}catch(err){}}"
                + "function onEndTouch(e){try{"
                + "var ts=e.changedTouches||[];"
                + "for(var i=0;i<ts.length;i++)delete protTouch[ts[i].identifier];"
                + "}catch(err){}}"
                + "function onEndPtr(e){try{"
                + "delete protPtr[e.pointerId];"
                + "}catch(err){}}"
                + "function onWheelGuard(e){try{"
                + "var sc=findRescueScroller(e.target);"
                + "if(sc&&canScrollY(sc,e.deltaY||0)){"
                + "e.stopPropagation();e.stopImmediatePropagation();}"
                + "}catch(err){}}"
                + "try{"
                + "document.addEventListener('touchstart',onStartTouch,true);"
                + "document.addEventListener('pointerdown',onStartPtr,true);"
                + "document.addEventListener('touchmove',onMoveTouch,{capture:true,passive:false});"
                + "document.addEventListener('pointermove',onMovePtr,{capture:true,passive:false});"
                + "document.addEventListener('touchend',onEndTouch,true);"
                + "document.addEventListener('touchcancel',onEndTouch,true);"
                + "document.addEventListener('pointerup',onEndPtr,true);"
                + "document.addEventListener('pointercancel',onEndPtr,true);"
                + "document.addEventListener('wheel',onWheelGuard,{capture:true,passive:false});"
                + "}catch(e){}"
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
