package com.seekstars.muselauncher;

/**
 * 原装状态卡只读采集脚本生成器（v1.5.20 旁聊原生悬浮状态卡的数据来源）。
 *
 * 背景：muse.ai 主会话页顶部有平台原生的动态头像状态卡（class 含
 * group/status-avatar：56×56 圆形动态头像 VIDEO + 助手名 + 状态行），
 * 旁聊页平台不渲染此卡。用户选定方案：启动器用自己的原生 View 在旁聊页
 * 之上补一张同款卡，素材必须用原装卡的真实数据——本脚本负责在页面里
 * **只读观察**原生卡，把 {助手名, 状态文本, 视频/图片地址, poster, 候选}
 * 经 MuseCharm 桥回传宿主（{@link CharmHarvestStore} 按账号落盘）。
 *
 * 红线：脚本只读 DOM（querySelector / textContent / currentSrc /
 * performance 资源表）+ MutationObserver 观察 + fetch 页面自己的 blob
 * 字节，绝不改页面 DOM/样式，与 TaskProbeHelper 同性质。
 *
 * 媒体分槽（debug19，真机证据驱动）：卡内 VIDEO 的地址几乎总是 blob:
 * （原生层播不了），而同卡的 IMG 是可直达的 https 静态图。两者分开报：
 * VIDEO.currentSrc → videoSrc，IMG.src → imageSrc，poster 取 VIDEO 的
 * poster 属性。宿主侧按槽保优合并，https 图不会再被 blob 记录冲掉。
 *
 * 候选放宽（debug19）：videoSrc 不是 http(s) 时收集候选，两路合并去重
 * 上限 6——①URL 任意位置含 .mp4/.webm（带 query 也算）；②fetch/xhr 且
 * encodedBodySize ≥ 50KB 的资源（按体积降序）。仍以时间倒序为先。
 *
 * blob 字节回传兜底（debug19，debug20 扩图片）：宿主在「某状态只有
 * blobRef/imageBlobRef、无任何 http(s) 可播/可显媒体、本地无落盘文件」
 * 时调 requestBlob(statusText)，页面 fetch 该状态最近的 blob（video 槽
 * 优先、其次 image 槽）→ 校验 video/* 或 image/* 且 ≤8MB → base64
 * 分片（单片 ≤12KB）经 onBlobBegin/onBlobChunk/onBlobEnd 回传，宿主
 * 组装落盘后原生层按本地文件播放/显示。同一 blobRef 成功只传一次；
 * fetch 失败/类型不符/超限时经 onBlobReject 回一个 reject 事件
 * （reason=fetch|type|size）让宿主打日志，不再静默（debug19 时空闲态
 * 动图是 image/* 被 video-only 闸门静默丢弃，就是没日志才难定位）。
 *
 * 可点击祖先识别（debug20，debug21 补祖先链）：快照额外带
 * tapHref/tapInfo——原装卡在主会话页可点击、在**页内**打开审批面板
 * （不是网址跳转）。tapInfo 记录卡元素向上 12 层内最近的可点击祖先
 * （a/button/[role=button]）的 tag|class 前 80 字|aria-label/文本前
 * 20 字；12 层内找不到时改为记录祖先链（chain: 前缀，每层
 * tag|class 前 40 字|role）。tapHref（最近 a[href]）一并记下，两者
 * 都只进 harvest 日志供识别元素，不用于跳转。debug21 真机已证：原装
 * 卡向上 12 层没有任何 a/button/[role=button]，它就是带 React
 * onClick 的组件本体；手机旁聊页在左侧抽屉关闭时深搜不到这张卡。
 * debug22 的「借用主会话真卡」方案已被用户否决（电脑端旁聊里卡本
 * 来就能点，说明卡在旁聊页内只是手机布局下没直接渲染）。debug23
 * 曾走「开左侧抽屉再找卡」，真机证伪：被语义误命中的其实是旁聊
 * 标题按钮（隐藏文本含「打开聊天和旁聊」），点它弹出的只是旁聊
 * 会话任务列表，里面没有卡——抽屉路线已整条删除。debug24 改走
 * 测绘+定向：宿主点悬浮卡后对**当前旁聊页**执行
 * {@link #buildInPageCardTapScript()}——先深搜页内真卡；没有则只
 * 测绘顶部栏/底部栏的可点击元素（含 href）回传日志，再仅对文本/
 * aria/href 精确命中「审批/预定任务」的入口派发点击，其余一律不点。
 *
 * 注入落点：MainActivity.onPageFinished 的既有同步点（与 TaskProbe 并列），
 * 所有 muse.ai 页面都注入；没有原生卡的页面（旁聊等）扫不到目标就静默。
 * 快照去重：内容不变不重复回传；MutationObserver 节流 700ms 合并抖动。
 */
public final class CharmHarvestHelper {

    public static final String SCRIPT_VERSION = "1.2-launcher";

    private CharmHarvestHelper() {
    }

    public static String buildStartScript() {
        return getCoreScript()
            + "\n;(function(){try{if(window.__museCharmHarvest)window.__museCharmHarvest.start();}catch(e){}})();";
    }

    public static String buildStopScript() {
        return ";(function(){try{if(window.__museCharmHarvest)window.__museCharmHarvest.stop();}catch(e){}})();";
    }

    /**
     * 悬浮卡点击的页内触发脚本（debug24 立框架，debug29 改 step1
     * 轮询，debug30 改点卡内层）：用户点悬浮卡时宿主对**当前旁聊页**
     * 执行本脚本，全程不离开旁聊页——
     * step1：全页深搜原装卡（快路径 querySelector + 含 shadow DOM
     * 的 walkAll 慢路径，与采集器找卡同口径）；debug29 起改轮询：
     * 宿主刚切宽布局时页面要重排、卡不会立刻出现，故最多约 3 秒、
     * 每 300ms 重搜一次。debug30 起命中外层 status-avatar 容器后，
     * 不再直接点容器（真机证明显式 click 只向上冒泡、到不了挂在
     * 内层头像上的处理）：先找容器内 video/img 媒体（优先
     * hatch-muse-charm-media），以其中心点 elementFromPoint 取最
     * 内层命中元素为目标；无媒体则找 button/[role=button] 后代，
     * 再没有才退回容器。对最终目标依次 dispatch
     * pointerdown→mousedown→pointerup→mouseup→click（bubbles/
     * cancelable，坐标取元素中心），再调 el.click() 兜底，报
     * step=1 ok=true detail=最终目标 tag|class 前 40，step2/3 报 skipped，
     * 再走 step4；全程无卡报 step=1 ok=false detail=card-timeout
     * （宿主据此回滚面板模式），然后仍走下面的 step2/3 兜底；
     * step2：只测绘不点击——枚举顶部栏（rect.top&lt;64 且高≤72）与
     * 底部栏（rect.bottom&gt;innerHeight-70）的可点击元素
     * （A/BUTTON/[role=button]/[role=tab]），排除标题 pill（class
     * 含 bg-fill-blur-thick 的 BUTTON），顶部按 left 升序在前、
     * 底部按 left 升序在后、合计上限 14 条，逐个以 step=0 回传
     * （tag|class前40|文本前16|aria前20|href前48|w×h@x,y）；
     * step3：在 step2 名单里找文本/aria/href 精确命中「审批」/
     * 「预定任务」/approvals/scheduled 的元素，有才对它派发同样的
     * 点击序列并报 step=3 ok=true，然后走 step4；无命中报
     * step=3 ok=false detail=no-named-entry，不点任何东西；
     * step4：点中后轮询最多约 2.5 秒等审批面板出现——可见元素
     * 文本含「审批」，或出现 role=dialog / [data-state="open"] 的
     * 可见弹层 → ok=true，超时报 detail=panel-timeout。
     * 每步结果经 MuseCharm 桥 onTapStep 回传（kind=tapStep），宿主
     * 在 DIAG 下打 `tap step` 日志。脚本只由用户点击手势触发，
     * 不随页面注入常驻。
     */
    public static String buildInPageCardTapScript() {
        StringBuilder sb = new StringBuilder(6144);
        sb.append("(function () {\n");
        sb.append("  'use strict';\n");
        sb.append("  function report(step, ok, detail) {\n");
        sb.append("    var payload = { __museCharm: true, kind: 'tapStep', step: step, ok: !!ok,\n");
        sb.append("      detail: String(detail || '').slice(0, 120) };\n");
        sb.append("    var raw = JSON.stringify(payload);\n");
        sb.append("    try {\n");
        sb.append("      if (window.MuseCharm && typeof window.MuseCharm.onTapStep === 'function') {\n");
        sb.append("        window.MuseCharm.onTapStep(raw);\n");
        sb.append("        return;\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    try {\n");
        sb.append("      if (window.chrome && window.chrome.webview) window.chrome.webview.postMessage(raw);\n");
        sb.append("    } catch (e) {}\n");
        sb.append("  }\n");
        sb.append("  function cls(e) {\n");
        sb.append("    return (e && typeof e.className === 'string') ? e.className : '';\n");
        sb.append("  }\n");
        sb.append("  function brief(e) {\n");
        sb.append("    return (e.tagName || '') + '|' + cls(e).slice(0, 80);\n");
        sb.append("  }\n");
        sb.append("  function visible(e) {\n");
        sb.append("    if (!e || !e.getBoundingClientRect) return false;\n");
        sb.append("    var r = e.getBoundingClientRect();\n");
        sb.append("    return !!r && r.width > 0 && r.height > 0;\n");
        sb.append("  }\n");
        sb.append("  function fire(el, type) {\n");
        sb.append("    var r = null;\n");
        sb.append("    try { r = el.getBoundingClientRect(); } catch (e) {}\n");
        sb.append("    var x = r ? (r.left + r.width / 2) : 0;\n");
        sb.append("    var y = r ? (r.top + r.height / 2) : 0;\n");
        sb.append("    var ev = null;\n");
        sb.append("    try {\n");
        sb.append("      var Ctor = type.indexOf('pointer') === 0 ? window.PointerEvent : window.MouseEvent;\n");
        sb.append("      if (Ctor) {\n");
        sb.append("        ev = new Ctor(type, { bubbles: true, cancelable: true, view: window,\n");
        sb.append("          clientX: x, clientY: y, screenX: x, screenY: y, button: 0,\n");
        sb.append("          buttons: (type === 'pointerdown' || type === 'mousedown') ? 1 : 0,\n");
        sb.append("          pointerId: 1, pointerType: 'touch', isPrimary: true });\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    if (!ev) {\n");
        sb.append("      try {\n");
        sb.append("        ev = document.createEvent('MouseEvents');\n");
        sb.append("        ev.initMouseEvent(type, true, true, window, 1, x, y, x, y,\n");
        sb.append("          false, false, false, false, 0, null);\n");
        sb.append("      } catch (e) {}\n");
        sb.append("    }\n");
        sb.append("    if (ev && el.dispatchEvent) el.dispatchEvent(ev);\n");
        sb.append("  }\n");
        sb.append("  function rectOf(e) {\n");
        sb.append("    try { return e.getBoundingClientRect(); } catch (err) { return null; }\n");
        sb.append("  }\n");
        sb.append("  function briefRect(e) {\n");
        sb.append("    var r = rectOf(e);\n");
        sb.append("    if (!r) return brief(e);\n");
        sb.append("    return brief(e) + ' @' + Math.round(r.left) + ',' + Math.round(r.top)\n");
        sb.append("      + ' ' + Math.round(r.width) + 'x' + Math.round(r.height);\n");
        sb.append("  }\n");
        sb.append("  function normText(s) {\n");
        sb.append("    return (s || '').replace(/\\s+/g, ' ').trim();\n");
        sb.append("  }\n");
        sb.append("  // 深度遍历（含 shadow DOM），与采集器找卡的慢路径同口径\n");
        sb.append("  function walkAll(root, out) {\n");
        sb.append("    var stack = [root];\n");
        sb.append("    var guard = 0;\n");
        sb.append("    while (stack.length && guard++ < 60000) {\n");
        sb.append("      var n = stack.pop();\n");
        sb.append("      if (!n || n.nodeType !== 1) continue;\n");
        sb.append("      out.push(n);\n");
        sb.append("      var ch = n.children;\n");
        sb.append("      if (ch) for (var i = ch.length - 1; i >= 0; i--) stack.push(ch[i]);\n");
        sb.append("      if (n.shadowRoot && n.shadowRoot.children) {\n");
        sb.append("        var sc = n.shadowRoot.children;\n");
        sb.append("        for (var j = sc.length - 1; j >= 0; j--) stack.push(sc[j]);\n");
        sb.append("      }\n");
        sb.append("    }\n");
        sb.append("    return out;\n");
        sb.append("  }\n");
        sb.append("  function allElements() {\n");
        sb.append("    try { return walkAll(document.documentElement, []); }\n");
        sb.append("    catch (e) { return []; }\n");
        sb.append("  }\n");
        sb.append("  function findCard() {\n");
        sb.append("    try {\n");
        sb.append("      var fast = document.querySelector('[class*=\"status-avatar\"]');\n");
        sb.append("      if (fast) return fast;\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    var all = allElements();\n");
        sb.append("    for (var i = 0; i < all.length; i++) {\n");
        sb.append("      if (cls(all[i]).indexOf('status-avatar') >= 0) return all[i];\n");
        sb.append("    }\n");
        sb.append("    return null;\n");
        sb.append("  }\n");
        sb.append("  function isSurveyClickable(e) {\n");
        sb.append("    if (!e) return false;\n");
        sb.append("    if (e.tagName === 'A' || e.tagName === 'BUTTON') return true;\n");
        sb.append("    if (!e.getAttribute) return false;\n");
        sb.append("    var role = '';\n");
        sb.append("    try { role = e.getAttribute('role') || ''; } catch (err) {}\n");
        sb.append("    return role === 'button' || role === 'tab';\n");
        sb.append("  }\n");
        sb.append("  function hrefOf(e) {\n");
        sb.append("    try { return e.getAttribute('href') || ''; } catch (err) { return ''; }\n");
        sb.append("  }\n");
        sb.append("  function ariaOf(e) {\n");
        sb.append("    try { return e.getAttribute('aria-label') || ''; } catch (err) { return ''; }\n");
        sb.append("  }\n");
        sb.append("  // step2：只测绘不点击——枚举顶部栏（top<64、高≤72）与底部栏\n");
        sb.append("  // （bottom>innerHeight-70）的可点击元素逐个 step=0 回传（含 href），\n");
        sb.append("  // 标题 pill（bg-fill-blur-thick 的 BUTTON）排除；返回最终名单\n");
        sb.append("  // （顶部按 left 升序在前、底部按 left 升序在后，合计上限 14 条）\n");
        sb.append("  function surveyBars() {\n");
        sb.append("    var ih = window.innerHeight || 0;\n");
        sb.append("    var all = allElements();\n");
        sb.append("    var top = [], bottom = [];\n");
        sb.append("    for (var i = 0; i < all.length; i++) {\n");
        sb.append("      var e = all[i];\n");
        sb.append("      if (!isSurveyClickable(e)) continue;\n");
        sb.append("      if (e.tagName === 'BUTTON' && cls(e).indexOf('bg-fill-blur-thick') >= 0) continue;\n");
        sb.append("      var r = rectOf(e);\n");
        sb.append("      if (!r || r.width <= 0 || r.height <= 0) continue;\n");
        sb.append("      if (r.top < 64 && r.height <= 72 && r.bottom > 0) { top.push({ e: e, r: r }); continue; }\n");
        sb.append("      if (ih > 0 && r.bottom > ih - 70 && r.top < ih) bottom.push({ e: e, r: r });\n");
        sb.append("    }\n");
        sb.append("    var byLeft = function (a, b) { return a.r.left - b.r.left; };\n");
        sb.append("    top.sort(byLeft);\n");
        sb.append("    bottom.sort(byLeft);\n");
        sb.append("    var picked = top.concat(bottom).slice(0, 14);\n");
        sb.append("    for (var j = 0; j < picked.length; j++) {\n");
        sb.append("      var p = picked[j];\n");
        sb.append("      report(0, false, (p.e.tagName || '') + '|' + cls(p.e).slice(0, 40)\n");
        sb.append("        + '|' + normText(p.e.textContent).slice(0, 16)\n");
        sb.append("        + '|' + normText(ariaOf(p.e)).slice(0, 20)\n");
        sb.append("        + '|' + hrefOf(p.e).slice(0, 48)\n");
        sb.append("        + '|' + Math.round(p.r.width) + 'x' + Math.round(p.r.height)\n");
        sb.append("        + '@' + Math.round(p.r.left) + ',' + Math.round(p.r.top));\n");
        sb.append("    }\n");
        sb.append("    return picked;\n");
        sb.append("  }\n");
        sb.append("  // step3：只认精确命名入口——文本/aria/href 任一命中\n");
        sb.append("  // 「审批」/「预定任务」/approvals/scheduled 才点，其余不点\n");
        sb.append("  function findNamedEntry(picked) {\n");
        sb.append("    for (var i = 0; i < picked.length; i++) {\n");
        sb.append("      var e = picked[i].e;\n");
        sb.append("      var hay = (normText(e.textContent) + ' ' + normText(ariaOf(e))\n");
        sb.append("        + ' ' + hrefOf(e)).toLowerCase();\n");
        sb.append("      if (hay.indexOf('审批') >= 0 || hay.indexOf('预定任务') >= 0\n");
        sb.append("          || hay.indexOf('approvals') >= 0 || hay.indexOf('scheduled') >= 0) return e;\n");
        sb.append("    }\n");
        sb.append("    return null;\n");
        sb.append("  }\n");
        sb.append("  function panelPresent() {\n");
        sb.append("    try {\n");
        sb.append("      var layers = document.querySelectorAll('[role=\"dialog\"],[data-state=\"open\"]');\n");
        sb.append("      for (var i = 0; i < layers.length; i++) if (visible(layers[i])) return true;\n");
        sb.append("      var all = document.querySelectorAll('a,button,[role=\"tab\"],[role=\"button\"],[role=\"dialog\"],div,span');\n");
        sb.append("      for (var j = 0; j < all.length; j++) {\n");
        sb.append("        var t = (all[j].textContent || '').replace(/\\s+/g, ' ').trim();\n");
        sb.append("        if (t.indexOf('审批') >= 0 && visible(all[j])) return true;\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("  function waitPanel(tries) {\n");
        sb.append("    if (panelPresent()) { report(4, true, 'panel'); return; }\n");
        sb.append("    if (tries >= 10) { report(4, false, 'panel-timeout'); return; }\n");
        sb.append("    setTimeout(function () { waitPanel(tries + 1); }, 250);\n");
        sb.append("  }\n");
        sb.append("  function fireClickSequence(el) {\n");
        sb.append("    var types = ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'];\n");
        sb.append("    for (var i = 0; i < types.length; i++) fire(el, types[i]);\n");
        sb.append("    try { el.click(); } catch (e) {}\n");
        sb.append("  }\n");
        sb.append("  function isStrictDescendant(root, el) {\n");
        sb.append("    var n = el;\n");
        sb.append("    while (n && n !== root) n = n.parentElement;\n");
        sb.append("    return !!n && el !== root;\n");
        sb.append("  }\n");
        sb.append("  // debug30：status-avatar 是撑满的 flex 外框，面板点击处理挂在\n");
        sb.append("  // 内层头像上；对容器派发 click 只向上冒泡、传不到内层。优先以\n");
        sb.append("  // 媒体中心点 elementFromPoint 取最内层命中元素；命中若落回容器\n");
        sb.append("  // 本身/容器外（媒体 pointer-events:none、shadow 重定向等），退回\n");
        sb.append("  // 媒体元素本身，保证事件从内层向上冒泡。无媒体再找按钮后代。\n");
        sb.append("  function cardClickTarget(card) {\n");
        sb.append("    var all = walkAll(card, []).slice(1);\n");
        sb.append("    var media = null, firstMedia = null;\n");
        sb.append("    for (var i = 0; i < all.length; i++) {\n");
        sb.append("      var e = all[i];\n");
        sb.append("      if (e.tagName !== 'VIDEO' && e.tagName !== 'IMG') continue;\n");
        sb.append("      if (!firstMedia) firstMedia = e;\n");
        sb.append("      if (cls(e).indexOf('hatch-muse-charm-media') >= 0) { media = e; break; }\n");
        sb.append("    }\n");
        sb.append("    media = media || firstMedia;\n");
        sb.append("    if (media) {\n");
        sb.append("      var r = rectOf(media);\n");
        sb.append("      if (r && r.width > 0 && r.height > 0) {\n");
        sb.append("        try {\n");
        sb.append("          var hit = document.elementFromPoint(\n");
        sb.append("            r.left + r.width / 2, r.top + r.height / 2);\n");
        sb.append("          if (hit && isStrictDescendant(card, hit)) return hit;\n");
        sb.append("        } catch (err) {}\n");
        sb.append("      }\n");
        sb.append("      return media;\n");
        sb.append("    }\n");
        sb.append("    for (var j = 0; j < all.length; j++) {\n");
        sb.append("      var b = all[j];\n");
        sb.append("      var role = '';\n");
        sb.append("      try { role = b.getAttribute ? (b.getAttribute('role') || '') : ''; } catch (err) {}\n");
        sb.append("      if (b.tagName === 'BUTTON' || role === 'button') return b;\n");
        sb.append("    }\n");
        sb.append("    return card;\n");
        sb.append("  }\n");
        sb.append("  function clickCard(el, step) {\n");
        sb.append("    var target = cardClickTarget(el);\n");
        sb.append("    fireClickSequence(target);\n");
        sb.append("    report(step, true, (target.tagName || '') + '|' + cls(target).slice(0, 40));\n");
        sb.append("    if (step === 1) { report(2, false, 'skipped'); report(3, false, 'skipped'); }\n");
        sb.append("    waitPanel(0);\n");
        sb.append("  }\n");
        sb.append("  // step2/3 兜底（debug24 原样保留）：测绘顶/底栏，只点精确命名的\n");
        sb.append("  // 审批/预定任务入口，无命中不点任何东西\n");
        sb.append("  function legacyFallback() {\n");
        sb.append("    var pickedBars = surveyBars();\n");
        sb.append("    var entry = findNamedEntry(pickedBars);\n");
        sb.append("    if (!entry) {\n");
        sb.append("      report(3, false, 'no-named-entry');\n");
        sb.append("      return;\n");
        sb.append("    }\n");
        sb.append("    fireClickSequence(entry);\n");
        sb.append("    report(3, true, briefRect(entry));\n");
        sb.append("    waitPanel(0);\n");
        sb.append("  }\n");
        sb.append("  // 主流程 step1（debug29 改轮询）：宿主刚把页面切到宽布局时页面\n");
        sb.append("  // 需要重排渲染，原装卡不会立刻出现——最多约 3 秒、每 300ms 深搜\n");
        sb.append("  // 一次，出现即点卡内层头像走 step4；全程无卡报 step1 card-timeout\n");
        sb.append("  // （宿主据此回滚面板模式），然后仍走 step2/3 兜底\n");
        sb.append("  function seekCard(tries) {\n");
        sb.append("    var el = findCard();\n");
        sb.append("    if (el) { clickCard(el, 1); return; }\n");
        sb.append("    if (tries >= 10) {\n");
        sb.append("      report(1, false, 'card-timeout');\n");
        sb.append("      legacyFallback();\n");
        sb.append("      return;\n");
        sb.append("    }\n");
        sb.append("    setTimeout(function () { seekCard(tries + 1); }, 300);\n");
        sb.append("  }\n");
        sb.append("  seekCard(0);\n");
        sb.append("})();\n");
        return sb.toString();
    }

    /**
     * 面板关闭脚本（debug29，Android 返回键在面板模式下用）：在当前页
     * 里找状态屏面板（与探针 panelInfo 同口径：可见弹层含「预定任务」，
     * 取面积最小者），先找它内部的关闭按钮（aria-label/文本含 关闭
     * 或 Close）派发点击；找不到关闭按钮则对 document 与面板各派发
     * 一次 Escape keydown。返回字符串 "1" 表示已尝试关闭（面板存在
     * 且动作已派发）、"0" 表示页内没找到面板——宿主据此决定是等探针
     * 报 closed 走常规退出，还是立即退出面板模式。只由返回键手势
     * 触发，不常驻。
     */
    public static String buildPanelCloseScript() {
        StringBuilder sb = new StringBuilder(3072);
        sb.append("(function () {\n");
        sb.append("  'use strict';\n");
        sb.append("  function norm(s) { return (s || '').replace(/\\s+/g, ' ').trim(); }\n");
        sb.append("  function cls(e) { return (e && typeof e.className === 'string') ? e.className : ''; }\n");
        sb.append("  function visible(e) {\n");
        sb.append("    if (!e || !e.getBoundingClientRect) return false;\n");
        sb.append("    var r = e.getBoundingClientRect();\n");
        sb.append("    return !!r && r.width > 0 && r.height > 0;\n");
        sb.append("  }\n");
        sb.append("  function isOverlayPos(e) {\n");
        sb.append("    var c = ' ' + cls(e) + ' ';\n");
        sb.append("    if (c.indexOf(' fixed ') >= 0 || c.indexOf(' absolute ') >= 0) return true;\n");
        sb.append("    try {\n");
        sb.append("      if (window.getComputedStyle) {\n");
        sb.append("        var p = window.getComputedStyle(e).position;\n");
        sb.append("        return p === 'fixed' || p === 'absolute';\n");
        sb.append("      }\n");
        sb.append("    } catch (err) {}\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("  var cands;\n");
        sb.append("  try {\n");
        sb.append("    cands = document.querySelectorAll('[role=\"dialog\"], [data-state=\"open\"], [class*=\"fixed\"], [class*=\"absolute\"]');\n");
        sb.append("  } catch (e) { return '0'; }\n");
        sb.append("  var panel = null;\n");
        sb.append("  var bestArea = Infinity;\n");
        sb.append("  for (var i = 0; i < cands.length; i++) {\n");
        sb.append("    var e = cands[i];\n");
        sb.append("    if (!visible(e)) continue;\n");
        sb.append("    var r = e.getBoundingClientRect();\n");
        sb.append("    if (!r || r.width < 120 || r.height < 120) continue;\n");
        sb.append("    var txt = norm(e.textContent);\n");
        sb.append("    if (txt.indexOf('预定任务') < 0) continue;\n");
        sb.append("    var isDlg = false;\n");
        sb.append("    try { isDlg = e.getAttribute('role') === 'dialog'; } catch (err) {}\n");
        sb.append("    if (!isDlg) {\n");
        sb.append("      if (txt.indexOf('审批') < 0) continue;\n");
        sb.append("      if (!isOverlayPos(e)) continue;\n");
        sb.append("    }\n");
        sb.append("    var area = r.width * r.height;\n");
        sb.append("    if (area < bestArea) { bestArea = area; panel = e; }\n");
        sb.append("  }\n");
        sb.append("  if (!panel) return '0';\n");
        sb.append("  // 1) 面板内的关闭按钮（aria-label/文本含 关闭/Close）\n");
        sb.append("  try {\n");
        sb.append("    var btns = panel.querySelectorAll('button, [role=\"button\"], a');\n");
        sb.append("    for (var j = 0; j < btns.length; j++) {\n");
        sb.append("      var b = btns[j];\n");
        sb.append("      if (!visible(b)) continue;\n");
        sb.append("      var lbl = '';\n");
        sb.append("      try { lbl = norm(b.getAttribute('aria-label') || ''); } catch (err) {}\n");
        sb.append("      var hay = lbl + ' ' + norm(b.textContent);\n");
        sb.append("      if (/关闭|close/i.test(hay)) { b.click(); return '1'; }\n");
        sb.append("    }\n");
        sb.append("  } catch (e) {}\n");
        sb.append("  // 2) 兜底：Escape 键（多数弹层组件认这个关闭手势）\n");
        sb.append("  try {\n");
        sb.append("    var Ctor = window.KeyboardEvent;\n");
        sb.append("    if (Ctor) {\n");
        sb.append("      var opts = { key: 'Escape', code: 'Escape', keyCode: 27, which: 27,\n");
        sb.append("        bubbles: true, cancelable: true, view: window };\n");
        sb.append("      document.dispatchEvent(new Ctor('keydown', opts));\n");
        sb.append("      panel.dispatchEvent(new Ctor('keydown', opts));\n");
        sb.append("      return '1';\n");
        sb.append("    }\n");
        sb.append("  } catch (e) {}\n");
        sb.append("  return '0';\n");
        sb.append("})();\n");
        return sb.toString();
    }

    private static String getCoreScript() {
        StringBuilder sb = new StringBuilder(10240);
        sb.append("(function () {\n");
        sb.append("  'use strict';\n");
        sb.append("\n");
        sb.append("  var VERSION = '1.2-launcher';\n");
        sb.append("  if (window.__museCharmHarvest && window.__museCharmHarvest.version === VERSION) {\n");
        sb.append("    return;\n");
        sb.append("  }\n");
        sb.append("  if (window.__museCharmHarvest && typeof window.__museCharmHarvest.stop === 'function') {\n");
        sb.append("    try { window.__museCharmHarvest.stop(); } catch (e) {}\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  var STATUS_RE = /努力工作中|空闲中|努力工作|工作中|连接中|制作中|等待中|思考中/;\n");
        sb.append("  var DEBOUNCE_MS = 700;\n");
        sb.append("  var DEEP_WALK_MIN_GAP_MS = 3000;\n");
        sb.append("  var MAX_CANDIDATES = 6;\n");
        sb.append("  var BIG_FETCH_BYTES = 51200;\n");
        sb.append("  var MAX_BLOB_BYTES = 8 * 1024 * 1024;\n");
        sb.append("  var CHUNK_RAW_BYTES = 9216;\n"); // 9216 % 3 == 0，分片 base64 恰 12288 字符（12KB）
        sb.append("\n");
        sb.append("  var running = false;\n");
        sb.append("  var observer = null;\n");
        sb.append("  var debounceTimer = null;\n");
        sb.append("  var lastSent = '';\n");
        sb.append("  var lastDeepWalkAt = 0;\n");
        sb.append("  var lastBlobByStatus = {};\n"); // 状态文本 → 最近见到的 blob: 视频地址
        sb.append("  var lastImgBlobByStatus = {};\n"); // 状态文本 → 最近见到的 blob: 图片地址（debug20）
        sb.append("  var sentBlobRefs = {};\n");     // 已成功回传过的 blobRef（只传一次；失败会摘除以便重试）
        sb.append("  var blobSeq = 0;\n");
        sb.append("\n");
        sb.append("  function norm(s) {\n");
        sb.append("    return (s || '').replace(/\\s+/g, ' ').trim();\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function cls(e) {\n");
        sb.append("    return (e && typeof e.className === 'string') ? e.className : '';\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function sendBridge(method, payload) {\n");
        sb.append("    if (!payload) return false;\n");
        sb.append("    payload.__museCharm = true;\n");
        sb.append("    var raw = JSON.stringify(payload);\n");
        sb.append("    try {\n");
        sb.append("      if (window.MuseCharm && typeof window.MuseCharm[method] === 'function') {\n");
        sb.append("        window.MuseCharm[method](raw);\n");
        sb.append("        return true;\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    try {\n");
        sb.append("      if (window.chrome && window.chrome.webview && typeof window.chrome.webview.postMessage === 'function') {\n");
        sb.append("        window.chrome.webview.postMessage(raw);\n");
        sb.append("        return true;\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function emit(payload) {\n");
        sb.append("    if (!running || !payload) return;\n");
        sb.append("    payload.kind = 'harvest';\n");
        sb.append("    payload.url = window.location ? window.location.href : '';\n");
        sb.append("    var raw = JSON.stringify(payload);\n");
        sb.append("    if (raw === lastSent) return;\n");
        sb.append("    lastSent = raw;\n");
        sb.append("    // sendBridge 会补 __museCharm 标记；这里先比对的是不含标记的原文，\n");
        sb.append("    // 与上一版一致用 payload 自身序列化去重\n");
        sb.append("    sendBridge('onHarvest', payload);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 深度遍历（含 shadow DOM），收集全部元素；找卡的慢路径兜底用\n");
        sb.append("  function walkAll(root, out) {\n");
        sb.append("    var stack = [root];\n");
        sb.append("    var guard = 0;\n");
        sb.append("    while (stack.length && guard++ < 60000) {\n");
        sb.append("      var n = stack.pop();\n");
        sb.append("      if (!n || n.nodeType !== 1) continue;\n");
        sb.append("      out.push(n);\n");
        sb.append("      var ch = n.children;\n");
        sb.append("      if (ch) for (var i = ch.length - 1; i >= 0; i--) stack.push(ch[i]);\n");
        sb.append("      if (n.shadowRoot && n.shadowRoot.children) {\n");
        sb.append("        var sc = n.shadowRoot.children;\n");
        sb.append("        for (var j = sc.length - 1; j >= 0; j--) stack.push(sc[j]);\n");
        sb.append("      }\n");
        sb.append("    }\n");
        sb.append("    return out;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function findCard() {\n");
        sb.append("    try {\n");
        sb.append("      var fast = document.querySelector('[class*=\"status-avatar\"]');\n");
        sb.append("      if (fast) return fast;\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    var now = Date.now();\n");
        sb.append("    if (now - lastDeepWalkAt < DEEP_WALK_MIN_GAP_MS) return null;\n");
        sb.append("    lastDeepWalkAt = now;\n");
        sb.append("    var all = walkAll(document.documentElement, []);\n");
        sb.append("    for (var i = 0; i < all.length; i++) {\n");
        sb.append("      if (cls(all[i]).indexOf('status-avatar') >= 0) return all[i];\n");
        sb.append("    }\n");
        sb.append("    return null;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 分槽取媒体：VIDEO 与 IMG 各取其一（带 charm 类名者优先），互不混槽\n");
        sb.append("  function mediaOf(card) {\n");
        sb.append("    var all = walkAll(card, []);\n");
        sb.append("    var video = null, img = null, charmVideo = null, charmImg = null;\n");
        sb.append("    for (var i = 0; i < all.length; i++) {\n");
        sb.append("      var e = all[i];\n");
        sb.append("      var isCharm = cls(e).indexOf('hatch-muse-charm-media') >= 0;\n");
        sb.append("      if (e.tagName === 'VIDEO') {\n");
        sb.append("        if (isCharm && !charmVideo) charmVideo = e;\n");
        sb.append("        if (!video) video = e;\n");
        sb.append("      } else if (e.tagName === 'IMG') {\n");
        sb.append("        if (isCharm && !charmImg) charmImg = e;\n");
        sb.append("        if (!img) img = e;\n");
        sb.append("      }\n");
        sb.append("    }\n");
        sb.append("    return { video: charmVideo || video, img: charmImg || img };\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function textsOf(card) {\n");
        sb.append("    var all = walkAll(card, []);\n");
        sb.append("    var name = '', status = '';\n");
        sb.append("    for (var i = 0; i < all.length; i++) {\n");
        sb.append("      var e = all[i];\n");
        sb.append("      if (e.children && e.children.length > 0) continue;\n");
        sb.append("      var own = '';\n");
        sb.append("      var cn = e.childNodes;\n");
        sb.append("      if (cn) for (var k = 0; k < cn.length; k++) {\n");
        sb.append("        if (cn[k].nodeType === 3) own += cn[k].nodeValue || '';\n");
        sb.append("      }\n");
        sb.append("      var t = norm(own || e.textContent);\n");
        sb.append("      if (!t) continue;\n");
        sb.append("      var m = t.match(STATUS_RE);\n");
        sb.append("      if (m) { if (!status) status = m[0]; continue; }\n");
        sb.append("      if (!name && t.length >= 1 && t.length <= 12 && !/^[\\d\\W]+$/.test(t)) name = t;\n");
        sb.append("    }\n");
        sb.append("    return { name: name, status: status };\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 可点击祖先识别：自卡元素起向上 12 层找最近的 a[href]（仅日志\n");
        sb.append("  // 参考）与最近的可点击祖先（a/button/[role=button]）的识别信息\n");
        sb.append("  // tapInfo；12 层内仍找不到可点击祖先时（debug21：debug20 真机\n");
        sb.append("  // 全程为空），tapInfo 改记祖先链 chain:tag|class前40|role>...\n");
        sb.append("  function tapOf(card) {\n");
        sb.append("    var href = '', info = '';\n");
        sb.append("    var chain = [];\n");
        sb.append("    var n = card;\n");
        sb.append("    var guard = 0;\n");
        sb.append("    while (n && guard++ < 12) {\n");
        sb.append("      try {\n");
        sb.append("        var role = (n.getAttribute && n.getAttribute('role')) || '';\n");
        sb.append("        chain.push((n.tagName || '') + '|' + cls(n).slice(0, 40) + '|' + role);\n");
        sb.append("        if (!href && n.tagName === 'A') {\n");
        sb.append("          var h = n.getAttribute('href') || '';\n");
        sb.append("          if (h) href = h;\n");
        sb.append("        }\n");
        sb.append("        if (!info && (n.tagName === 'A' || n.tagName === 'BUTTON'\n");
        sb.append("            || role === 'button')) {\n");
        sb.append("          var lbl = norm(n.getAttribute('aria-label') || n.textContent || '').slice(0, 20);\n");
        sb.append("          info = n.tagName + '|' + cls(n).slice(0, 80) + '|' + lbl;\n");
        sb.append("        }\n");
        sb.append("      } catch (e) {}\n");
        sb.append("      if (href && info) break;\n");
        sb.append("      n = n.parentElement;\n");
        sb.append("    }\n");
        sb.append("    if (!info && chain.length) info = 'chain:' + chain.join('>');\n");
        sb.append("    return { href: href, info: info };\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 候选两路合并：①URL 含 .mp4/.webm（任意位置，时间倒序）\n");
        sb.append("  // ②fetch/xhr 且 encodedBodySize ≥ 50KB（体积降序），去重上限 6\n");
        sb.append("  function resourceCandidates() {\n");
        sb.append("    var out = [];\n");
        sb.append("    try {\n");
        sb.append("      if (!window.performance || typeof window.performance.getEntriesByType !== 'function') return out;\n");
        sb.append("      var entries = window.performance.getEntriesByType('resource') || [];\n");
        sb.append("      var media = [], big = [], seen = {};\n");
        sb.append("      for (var i = 0; i < entries.length; i++) {\n");
        sb.append("        var e = entries[i];\n");
        sb.append("        if (!e || !e.name) continue;\n");
        sb.append("        if (/\\.(mp4|webm)/i.test(e.name)) media.push(e.name);\n");
        sb.append("        var it = e.initiatorType || '';\n");
        sb.append("        if ((it === 'fetch' || it === 'xmlhttprequest')\n");
        sb.append("            && (e.encodedBodySize || 0) >= BIG_FETCH_BYTES) big.push(e);\n");
        sb.append("      }\n");
        sb.append("      big.sort(function (a, b) { return (b.encodedBodySize || 0) - (a.encodedBodySize || 0); });\n");
        sb.append("      for (var j = media.length - 1; j >= 0 && out.length < MAX_CANDIDATES; j--) {\n");
        sb.append("        if (!seen[media[j]]) { seen[media[j]] = true; out.push(media[j]); }\n");
        sb.append("      }\n");
        sb.append("      for (var k = 0; k < big.length && out.length < MAX_CANDIDATES; k++) {\n");
        sb.append("        if (!seen[big[k].name]) { seen[big[k].name] = true; out.push(big[k].name); }\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    return out;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function elemSrc(el) {\n");
        sb.append("    if (!el) return '';\n");
        sb.append("    try { return el.currentSrc || el.src || el.getAttribute('src') || ''; } catch (e) { return ''; }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function scan() {\n");
        sb.append("    if (!running) return;\n");
        sb.append("    var card = findCard();\n");
        sb.append("    if (!card) return;\n");
        sb.append("    var media = mediaOf(card);\n");
        sb.append("    var texts = textsOf(card);\n");
        sb.append("    var videoSrc = elemSrc(media.video);\n");
        sb.append("    var imageSrc = elemSrc(media.img);\n");
        sb.append("    var poster = '';\n");
        sb.append("    if (media.video) {\n");
        sb.append("      try { poster = media.video.poster || media.video.getAttribute('poster') || ''; } catch (e) {}\n");
        sb.append("    }\n");
        sb.append("    if (texts.status && videoSrc.indexOf('blob:') === 0) {\n");
        sb.append("      lastBlobByStatus[texts.status] = videoSrc;\n");
        sb.append("    }\n");
        sb.append("    if (texts.status && imageSrc.indexOf('blob:') === 0) {\n");
        sb.append("      lastImgBlobByStatus[texts.status] = imageSrc;\n");
        sb.append("    }\n");
        sb.append("    var tap = tapOf(card);\n");
        sb.append("    var candidates = [];\n");
        sb.append("    if (!/^https?:\\/\\//i.test(videoSrc)) candidates = resourceCandidates();\n");
        sb.append("    emit({\n");
        sb.append("      name: texts.name,\n");
        sb.append("      statusText: texts.status,\n");
        sb.append("      videoSrc: videoSrc,\n");
        sb.append("      imageSrc: imageSrc,\n");
        sb.append("      poster: poster,\n");
        sb.append("      candidates: candidates,\n");
        sb.append("      tapHref: tap.href,\n");
        sb.append("      tapInfo: tap.info,\n");
        sb.append("      nativeCard: true\n");
        sb.append("    });\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // ---------- blob 字节回传兜底 ----------\n");
        sb.append("\n");
        sb.append("  function b64Chunks(buf) {\n");
        sb.append("    var bytes = new Uint8Array(buf);\n");
        sb.append("    var parts = [];\n");
        sb.append("    for (var off = 0; off < bytes.length; off += CHUNK_RAW_BYTES) {\n");
        sb.append("      var slice = bytes.subarray(off, Math.min(off + CHUNK_RAW_BYTES, bytes.length));\n");
        sb.append("      var bin = '';\n");
        sb.append("      var STEP = 8192;\n");
        sb.append("      for (var i = 0; i < slice.length; i += STEP) {\n");
        sb.append("        bin += String.fromCharCode.apply(null, slice.subarray(i, Math.min(i + STEP, slice.length)));\n");
        sb.append("      }\n");
        sb.append("      parts.push(btoa(bin));\n");
        sb.append("    }\n");
        sb.append("    return parts;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function blobToBuffer(blob) {\n");
        sb.append("    if (blob && typeof blob.arrayBuffer === 'function') return blob.arrayBuffer();\n");
        sb.append("    return new Promise(function (resolve, reject) {\n");
        sb.append("      try {\n");
        sb.append("        var fr = new FileReader();\n");
        sb.append("        fr.onload = function () { resolve(fr.result); };\n");
        sb.append("        fr.onerror = function () { reject(fr.error); };\n");
        sb.append("        fr.readAsArrayBuffer(blob);\n");
        sb.append("      } catch (e) { reject(e); }\n");
        sb.append("    });\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function emitReject(status, reason) {\n");
        sb.append("    sendBridge('onBlobReject', { kind: 'blobReject', status: status, reason: reason });\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 宿主在「只有 blobRef/imageBlobRef、无 http 可播/可显媒体、无本地\n");
        sb.append("  // 文件」时调用；video 槽优先、其次 image 槽。同一 blobRef 成功只传\n");
        sb.append("  // 一次；失败摘除已传标记以便宿主重试，并回 reject 事件说明原因。\n");
        sb.append("  // 返回 Promise 便于测试等待。\n");
        sb.append("  function requestBlob(status) {\n");
        sb.append("    if (!running || !status) return Promise.resolve(false);\n");
        sb.append("    var ref = lastBlobByStatus[status] || lastImgBlobByStatus[status];\n");
        sb.append("    if (!ref || sentBlobRefs[ref]) return Promise.resolve(false);\n");
        sb.append("    if (typeof fetch !== 'function') { emitReject(status, 'fetch'); return Promise.resolve(false); }\n");
        sb.append("    sentBlobRefs[ref] = true;\n");
        sb.append("    return fetch(ref).then(function (resp) { return resp.blob(); }).then(function (blob) {\n");
        sb.append("      if (!blob) throw { r: 'fetch' };\n");
        sb.append("      var type = blob.type || '';\n");
        sb.append("      if (type.indexOf('video/') !== 0 && type.indexOf('image/') !== 0) throw { r: 'type' };\n");
        sb.append("      if (!blob.size || blob.size > MAX_BLOB_BYTES) throw { r: 'size' };\n");
        sb.append("      return blobToBuffer(blob).then(function (buf) {\n");
        sb.append("        if (!buf || buf.byteLength !== blob.size) throw { r: 'fetch' };\n");
        sb.append("        var tid = 'b' + (++blobSeq) + 'x' + Math.floor(Math.random() * 4294967296).toString(36);\n");
        sb.append("        var chunks = b64Chunks(buf);\n");
        sb.append("        sendBridge('onBlobBegin', { kind: 'blobBegin', tid: tid, status: status, mime: type, size: blob.size });\n");
        sb.append("        for (var i = 0; i < chunks.length; i++) {\n");
        sb.append("          sendBridge('onBlobChunk', { kind: 'blobChunk', tid: tid, seq: i, b64: chunks[i] });\n");
        sb.append("        }\n");
        sb.append("        sendBridge('onBlobEnd', { kind: 'blobEnd', tid: tid });\n");
        sb.append("        return true;\n");
        sb.append("      });\n");
        sb.append("    }).catch(function (e) {\n");
        sb.append("      delete sentBlobRefs[ref];\n");
        sb.append("      emitReject(status, (e && e.r) || 'fetch');\n");
        sb.append("      return false;\n");
        sb.append("    });\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function scheduleScan() {\n");
        sb.append("    if (debounceTimer) return;\n");
        sb.append("    debounceTimer = setTimeout(function () {\n");
        sb.append("      debounceTimer = null;\n");
        sb.append("      scan();\n");
        sb.append("    }, DEBOUNCE_MS);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function start() {\n");
        sb.append("    if (running) return;\n");
        sb.append("    running = true;\n");
        sb.append("    lastSent = '';\n");
        sb.append("    scan();\n");
        sb.append("    if (typeof MutationObserver === 'function') {\n");
        sb.append("      try {\n");
        sb.append("        observer = new MutationObserver(scheduleScan);\n");
        sb.append("        var root = document.documentElement || document.body;\n");
        sb.append("        if (root) {\n");
        sb.append("          observer.observe(root, { childList: true, subtree: true, characterData: true,\n");
        sb.append("            attributes: true, attributeFilter: ['src', 'poster', 'class'] });\n");
        sb.append("        }\n");
        sb.append("      } catch (e) {}\n");
        sb.append("    }\n");
        sb.append("    // 页面晚渲染兜底：卡常在首帧之后才挂上，补扫两次\n");
        sb.append("    setTimeout(scan, 1500);\n");
        sb.append("    setTimeout(scan, 4000);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function stop() {\n");
        sb.append("    if (!running) return;\n");
        sb.append("    running = false;\n");
        sb.append("    if (observer) { try { observer.disconnect(); } catch (e) {} observer = null; }\n");
        sb.append("    if (debounceTimer) { clearTimeout(debounceTimer); debounceTimer = null; }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  window.__museCharmHarvest = {\n");
        sb.append("    version: VERSION,\n");
        sb.append("    start: start,\n");
        sb.append("    stop: stop,\n");
        sb.append("    requestBlob: requestBlob,\n");
        sb.append("    isRunning: function () { return running; }\n");
        sb.append("  };\n");
        sb.append("})();\n");
        return sb.toString();
    }
}
