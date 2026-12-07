package com.seekstars.muselauncher;

/**
 * 旁聊活动只读观察脚本生成器（v1.5.20 原生悬浮状态卡的活动信号来源）。
 *
 * 背景：旁聊页（/thread/<真实 id>）平台不渲染动态头像状态卡，但有现成的
 * 活动信号——「当前任务胶囊」：class 含 bg-fill-blur-thick + rounded-full
 * 的 DIV（约 87×32，文本如「✈️构建产品」「更新后端逻辑」），位于聊天区
 * 顶部居中容器内，干活时出现、闲时消失（TopDigProbe debug16/17 实证）。
 * 本脚本每秒只读检查一次页面，把 {working, taskText, nativeCard, iw} 经
 * MuseCharm 桥回传宿主，驱动原生悬浮卡的忙闲切换。iw = 页面
 * window.innerWidth（debug25 加报）：宿主给旁聊页上宽布局后，用它在
 * DIAG 日志里确认布局宽度真的到了目标宽（现 1280）、真卡是否随之出现。
 *
 * 判定口径：
 * - 任务胶囊：class 含 bg-fill-blur-thick 且 rounded-full、文本非空，
 *   且排除标题按钮（BUTTON 标签，TopDig pill2 实证标题按钮同为
 *   bg-fill-blur-thick+rounded-full）与输入框（含 textarea/contenteditable
 *   后代或自身可编辑）、位置须在视口上部 30% 内、尺寸 ≤360×64；
 * - 无胶囊时找「停止生成」类控件（button/[role=button] 的 aria-label
 *   或文本含 停止|Stop 且可见）→ working=true、taskText 为空；
 * - nativeCard：页面里存在 class 含 status-avatar 的元素（平台哪天自己
 *   渲染了卡，原生悬浮卡靠这条让位）；
 * - panelOpen（debug29，debug31 收紧）：状态屏面板是否打开——仅在
 *   宽布局（iw>=768）下判定（窄布局聊天内容含「预定任务+审批」文本
 *   会误报，debug30 真机 iw=355 误报过）；存在可见的 fixed/absolute
 *   弹层（class token 或 computed position 判定）且其文本同时含
 *   「预定任务」与「审批」，或存在可见的 role=dialog 弹层且其文本
 *   含「预定任务」。命中多个时先取面积最小的一个定位面板本体，再
 *   向上爬到仍属面板的最外层容器（absolute inset-y-0 end-0 那层，
 *   宽度不显著变大、左缘不显著左移的祖先）取其 rect（CSS px）随
 *   回传带出（panelRectL/T/W/H），供宿主取景放大——取最小命中会把
 *   头像头/页签栏裁在框外（debug30 真机只见活动列表）。宿主靠
 *   panelOpen 的开→关跳变退出面板模式。
 * - 面板滚顶（debug31，debug32 增强）：debug31 真机仍只见列表
 *   中段，说明打开瞬间只滚容器+后代一次不够——实际滚动容器可能
 *   是面板祖先/document，或头部迟到渲染/React 打开后恢复滚动。
 *   故打开后的约 2 秒内在 tick 里重试滚顶（打开 tick + 后续约
 *   1s/2s 两 tick），对象扩大到面板本体、祖先链（到 body）、内部
 *   可滚后代、document.scrollingElement/documentElement/body，
 *   只把 scrollTop>0 的置 0（全屏 app 根 scrollTop 本来 0 就不
 *   动，不乱滚聊天区）；检出页签且其 rect 在视口外时再对页签
 *   scrollIntoView({block:'start'})。重试窗口过后不再干预用户
 *   滚动。这是本脚本唯一的页面写入，其余全程只读。回传另带页签
 *   检测（panelTabs + 首个页签 rect；面板内找不到页签时再到
 *   document 内找与 panel rect 相邻/重叠的 role=tab/页签
 *   aria-label 元素，覆盖页签落在 panel rect 之外的情况）与滚顶
 *   前/后最大 scrollTop（panelScrollBefore/After），供 DIAG 对账。
 *
 * 回传纪律：状态签名（working|taskText|nativeCard|threadId|iw|
 * panelOpen）变化才发，另加 15 秒心跳防丢；SPA 切到别的旁聊会因
 * threadId 入签名自动重发，宽布局开/关引起 innerWidth 变化也会因
 * iw 入签名立即重发。面板打开期间 panel rect/tabRect 变化超过
 * 4 CSS px 或页签数变化时也重发（debug32，供宿主二次取景；
 * 小抖动不发，避免连发）。非真实旁聊页（主页、/thread/new 等）
 * 永不回传。脚本除面板打开后约 2 秒内滚顶重试外全程只读，不改
 * 页面 DOM/样式，与 TaskProbeHelper 同性质。
 *
 * 注入落点：MainActivity.onPageFinished 既有同步点，所有 muse.ai 页面
 * 都注入；脚本内部以 location.pathname 自检，非旁聊页仅保留 1 秒一次
 * 的路径检查（为 SPA 跳进旁聊时能接上），不做任何 DOM 扫描。
 */
public final class ThreadActivityProbe {

    public static final String SCRIPT_VERSION = "1.3-launcher";

    private ThreadActivityProbe() {
    }

    public static String buildStartScript() {
        return getCoreScript()
            + "\n;(function(){try{if(window.__museThreadActivity)window.__museThreadActivity.start();}catch(e){}})();";
    }

    public static String buildStopScript() {
        return ";(function(){try{if(window.__museThreadActivity)window.__museThreadActivity.stop();}catch(e){}})();";
    }

    private static String getCoreScript() {
        StringBuilder sb = new StringBuilder(5632);
        sb.append("(function () {\n");
        sb.append("  'use strict';\n");
        sb.append("\n");
        sb.append("  var VERSION = '1.3-launcher';\n");
        sb.append("  if (window.__museThreadActivity && window.__museThreadActivity.version === VERSION) {\n");
        sb.append("    return;\n");
        sb.append("  }\n");
        sb.append("  if (window.__museThreadActivity && typeof window.__museThreadActivity.stop === 'function') {\n");
        sb.append("    try { window.__museThreadActivity.stop(); } catch (e) {}\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  var TICK_MS = 1000;\n");
        sb.append("  var HEARTBEAT_MS = 15000;\n");
        sb.append("  var STOP_RE = /停止|stop/i;\n");
        sb.append("\n");
        sb.append("  var running = false;\n");
        sb.append("  var timer = null;\n");
        sb.append("  var lastSig = '';\n");
        sb.append("  var lastSentAt = 0;\n");
        sb.append("  var wasPanelOpen = false;\n");
        sb.append("  var panelScrollRetry = 0;\n");
        sb.append("  var lastPanelGeom = null;\n");
        sb.append("  var lastPanelScrollBefore = 0;\n");
        sb.append("  var lastPanelScrollAfter = 0;\n");
        sb.append("\n");
        sb.append("  function norm(s) {\n");
        sb.append("    return (s || '').replace(/\\s+/g, ' ').trim();\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function cls(e) {\n");
        sb.append("    return (e && typeof e.className === 'string') ? e.className : '';\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function threadId() {\n");
        sb.append("    var p = (window.location && window.location.pathname) || '';\n");
        sb.append("    var m = p.match(/^\\/thread\\/([^\\/]+)\\/?$/);\n");
        sb.append("    if (!m || !m[1] || m[1] === 'new') return null;\n");
        sb.append("    return m[1];\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function emit(payload) {\n");
        sb.append("    payload.__museCharm = true;\n");
        sb.append("    payload.kind = 'activity';\n");
        sb.append("    payload.url = window.location ? window.location.href : '';\n");
        sb.append("    var raw = JSON.stringify(payload);\n");
        sb.append("    try {\n");
        sb.append("      if (window.MuseCharm && typeof window.MuseCharm.onActivity === 'function') {\n");
        sb.append("        window.MuseCharm.onActivity(raw);\n");
        sb.append("        return;\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    try {\n");
        sb.append("      if (window.chrome && window.chrome.webview && typeof window.chrome.webview.postMessage === 'function') {\n");
        sb.append("        window.chrome.webview.postMessage(raw);\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isVisibleEl(e) {\n");
        sb.append("    if (!e || !e.getBoundingClientRect) return false;\n");
        sb.append("    var r = e.getBoundingClientRect();\n");
        sb.append("    return !!r && r.width > 0 && r.height > 0;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 任务胶囊：干活时出现在聊天区顶部的当前任务名（✈️构建产品 等）\n");
        sb.append("  function findCapsuleText() {\n");
        sb.append("    var all;\n");
        sb.append("    try { all = document.querySelectorAll('[class*=\"bg-fill-blur-thick\"]'); } catch (e) { return null; }\n");
        sb.append("    var ih = window.innerHeight || 0;\n");
        sb.append("    for (var i = 0; i < all.length; i++) {\n");
        sb.append("      var e = all[i];\n");
        sb.append("      var c = cls(e);\n");
        sb.append("      if (c.indexOf('rounded-full') < 0) continue;\n");
        sb.append("      if (e.tagName === 'BUTTON') continue;\n");
        sb.append("      if (e.isContentEditable) continue;\n");
        sb.append("      if (e.querySelector && e.querySelector('textarea, [contenteditable=\"true\"]')) continue;\n");
        sb.append("      var t = norm(e.textContent);\n");
        sb.append("      if (!t) continue;\n");
        sb.append("      if (!isVisibleEl(e)) continue;\n");
        sb.append("      var r = e.getBoundingClientRect();\n");
        sb.append("      if (ih && r.top > ih * 0.3) continue;\n");
        sb.append("      if (r.width > 360 || r.height > 64) continue;\n");
        sb.append("      return t.length > 60 ? t.slice(0, 60) : t;\n");
        sb.append("    }\n");
        sb.append("    return null;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function hasStopButton() {\n");
        sb.append("    var btns;\n");
        sb.append("    try { btns = document.querySelectorAll('button, [role=\"button\"]'); } catch (e) { return false; }\n");
        sb.append("    for (var i = 0; i < btns.length; i++) {\n");
        sb.append("      var b = btns[i];\n");
        sb.append("      if (!isVisibleEl(b)) continue;\n");
        sb.append("      var lbl = norm(b.getAttribute('aria-label') || b.getAttribute('title') || '');\n");
        sb.append("      var t = norm(b.textContent);\n");
        sb.append("      if ((lbl && STOP_RE.test(lbl)) || (t && STOP_RE.test(t))) return true;\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function nativeCardPresent() {\n");
        sb.append("    try { return !!document.querySelector('[class*=\"status-avatar\"]'); } catch (e) { return false; }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 弹层定位判定：class token 含 fixed/absolute（Tailwind 口径），\n");
        sb.append("  // 或 computed position 为 fixed/absolute（兜底）\n");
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
        sb.append("\n");
        sb.append("  // 页签词（debug31 页签检测：role=tab 或 aria-label/短文本命中）\n");
        sb.append("  var TAB_RE = /动态|审批|预定任务|身份|邮箱|Activity|Approvals|Upcoming|Identity|Mail/;\n");
        sb.append("  var TAB_EXACT_RE = /^(动态|审批|预定任务|身份|邮箱|Activity|Approvals|Upcoming|Identity|Mail)$/;\n");
        sb.append("\n");
        sb.append("  // 页签元素判定：role=tab、或带页签词 aria-label 的可点元素；\n");
        sb.append("  // allowText 时再认文本恰为页签词的短元素（面板内才放宽，\n");
        sb.append("  // document 外找时只认 role/aria-label，防误认聊天内容）\n");
        sb.append("  function isTabEl(e, allowText) {\n");
        sb.append("    var role = '';\n");
        sb.append("    var lbl = '';\n");
        sb.append("    try {\n");
        sb.append("      role = e.getAttribute('role') || '';\n");
        sb.append("      lbl = norm(e.getAttribute('aria-label') || '');\n");
        sb.append("    } catch (err) {}\n");
        sb.append("    if (role === 'tab') return true;\n");
        sb.append("    if (lbl && TAB_RE.test(lbl)\n");
        sb.append("        && (e.tagName === 'BUTTON' || role === 'button')) return true;\n");
        sb.append("    if (allowText) {\n");
        sb.append("      var t = norm(e.textContent);\n");
        sb.append("      if (t && t.length <= 12 && TAB_EXACT_RE.test(t)) return true;\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 页签 rect 与 panel rect 是否相邻/重叠（debug32 外找口径）：\n");
        sb.append("  // 左侧最多隔 360、上方最多隔 480，超出视为无关元素\n");
        sb.append("  function nearPanel(r, pr) {\n");
        sb.append("    if (!r || !pr) return false;\n");
        sb.append("    var pRight = pr.left + pr.width;\n");
        sb.append("    var pBottom = pr.top + pr.height;\n");
        sb.append("    if (r.right < pr.left - 360 || r.left > pRight + 80) return false;\n");
        sb.append("    if (r.bottom < pr.top - 480 || r.top > pBottom + 80) return false;\n");
        sb.append("    return true;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 在 root 内数页签；panelRect 非空时只收相邻/重叠者。\n");
        sb.append("  // 返回个数、首个页签 rect 与首个页签元素（滚顶 scrollIntoView 用）\n");
        sb.append("  function collectTabs(root, panelRect, allowText) {\n");
        sb.append("    var out = { n: 0, l: 0, t: 0, w: 0, h: 0, el: null };\n");
        sb.append("    var all;\n");
        sb.append("    try { all = root.querySelectorAll('*'); } catch (e) { return out; }\n");
        sb.append("    for (var i = 0; i < all.length; i++) {\n");
        sb.append("      var e = all[i];\n");
        sb.append("      if (!isTabEl(e, allowText) || !isVisibleEl(e)) continue;\n");
        sb.append("      var r = e.getBoundingClientRect();\n");
        sb.append("      if (panelRect && !nearPanel(r, panelRect)) continue;\n");
        sb.append("      if (out.n === 0) {\n");
        sb.append("        out.l = Math.round(r.left); out.t = Math.round(r.top);\n");
        sb.append("        out.w = Math.round(r.width); out.h = Math.round(r.height);\n");
        sb.append("        out.el = e;\n");
        sb.append("      }\n");
        sb.append("      out.n++;\n");
        sb.append("    }\n");
        sb.append("    return out;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 页签检测（debug32）：先在面板容器内找；找不到再到 document\n");
        sb.append("  // 内找与 panel rect 相邻/重叠的 role=tab/页签 aria-label 元素\n");
        sb.append("  // （页签/头部可能落在 panel rect 上方或左侧）\n");
        sb.append("  function findTabs(root, panelRect) {\n");
        sb.append("    var inside = collectTabs(root, null, true);\n");
        sb.append("    if (inside.n > 0) return inside;\n");
        sb.append("    return collectTabs(document, panelRect, false);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 面板滚顶（debug31，debug32 扩大+重试）：面板本体、祖先链\n");
        sb.append("  // （到 body）、内部可滚后代、document 滚动元素里 scrollTop>0\n");
        sb.append("  // 的一律置 0（本来 0 的不动，不乱滚聊天区）；页签在视口外时\n");
        sb.append("  // 再 scrollIntoView 到顶部。返回滚前/滚后最大 scrollTop\n");
        sb.append("  function scrollPanelToTop(root, tabEl) {\n");
        sb.append("    var before = 0;\n");
        sb.append("    var after = 0;\n");
        sb.append("    var nodes = [];\n");
        sb.append("    function addNode(n) {\n");
        sb.append("      if (n && nodes.indexOf(n) < 0) nodes.push(n);\n");
        sb.append("    }\n");
        sb.append("    addNode(root);\n");
        sb.append("    var anc = root ? root.parentElement : null;\n");
        sb.append("    while (anc) { addNode(anc); anc = anc.parentElement; }\n");
        sb.append("    try {\n");
        sb.append("      var desc = root.querySelectorAll('*');\n");
        sb.append("      for (var i = 0; i < desc.length; i++) {\n");
        sb.append("        var d = desc[i];\n");
        sb.append("        if ((d.scrollTop || 0) > 0\n");
        sb.append("            || (d.scrollHeight || 0) > (d.clientHeight || 0)) addNode(d);\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    try { addNode(document.scrollingElement); } catch (e) {}\n");
        sb.append("    addNode(document.documentElement);\n");
        sb.append("    addNode(document.body);\n");
        sb.append("    for (var j = 0; j < nodes.length; j++) {\n");
        sb.append("      var st = nodes[j].scrollTop || 0;\n");
        sb.append("      if (st > before) before = st;\n");
        sb.append("    }\n");
        sb.append("    for (var k = 0; k < nodes.length; k++) {\n");
        sb.append("      try { if ((nodes[k].scrollTop || 0) > 0) nodes[k].scrollTop = 0; } catch (e) {}\n");
        sb.append("    }\n");
        sb.append("    if (tabEl && typeof tabEl.scrollIntoView === 'function') {\n");
        sb.append("      try {\n");
        sb.append("        var tr = tabEl.getBoundingClientRect();\n");
        sb.append("        var ih = window.innerHeight || 0;\n");
        sb.append("        if (tr && (tr.top < 0 || (ih && tr.top > ih))) {\n");
        sb.append("          tabEl.scrollIntoView({ block: 'start' });\n");
        sb.append("        }\n");
        sb.append("      } catch (e) {}\n");
        sb.append("    }\n");
        sb.append("    for (var m = 0; m < nodes.length; m++) {\n");
        sb.append("      var st2 = nodes[m].scrollTop || 0;\n");
        sb.append("      if (st2 > after) after = st2;\n");
        sb.append("    }\n");
        sb.append("    return { before: Math.round(before), after: Math.round(after) };\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 从最小命中向上爬到仍属面板的最外层容器（debug31）：祖先宽度\n");
        sb.append("  // 不显著变大、左缘不显著左移才继续爬；其中定位为弹层\n");
        sb.append("  // （fixed/absolute/inset-y-0/dialog）的记为外层候选。爬到全屏\n");
        sb.append("  // 包装层（宽超限或左缘大移）即停，取最后的外层候选 rect，\n");
        sb.append("  // 无候选退回最小命中本身\n");
        sb.append("  function panelOuter(innerEl, innerRect) {\n");
        sb.append("    var outerEl = innerEl;\n");
        sb.append("    var outerRect = innerRect;\n");
        sb.append("    var maxW = Math.max(innerRect.width * 1.6, innerRect.width + 120);\n");
        sb.append("    var cur = innerEl.parentElement;\n");
        sb.append("    var depth = 0;\n");
        sb.append("    while (cur && depth < 8) {\n");
        sb.append("      depth++;\n");
        sb.append("      var r = null;\n");
        sb.append("      try { r = cur.getBoundingClientRect(); } catch (e) {}\n");
        sb.append("      if (!r || r.width <= 0 || r.height <= 0) break;\n");
        sb.append("      if (r.width > maxW) break;\n");
        sb.append("      if (r.left < innerRect.left - 120) break;\n");
        sb.append("      if (r.width < innerRect.width - 2) break;\n");
        sb.append("      if (r.height < innerRect.height * 0.9) break;\n");
        sb.append("      var c = ' ' + cls(cur) + ' ';\n");
        sb.append("      var isDlg = false;\n");
        sb.append("      try { isDlg = cur.getAttribute('role') === 'dialog'; } catch (err) {}\n");
        sb.append("      if (isDlg || isOverlayPos(cur) || c.indexOf(' inset-y-0 ') >= 0) {\n");
        sb.append("        outerEl = cur;\n");
        sb.append("        outerRect = r;\n");
        sb.append("      }\n");
        sb.append("      cur = cur.parentElement;\n");
        sb.append("    }\n");
        sb.append("    return { el: outerEl, rect: outerRect };\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 状态屏面板检测（debug29，debug31 收紧+外层 rect+页签）：仅宽\n");
        sb.append("  // 布局（iw>=768）判定；可见弹层文本同时含「预定任务」+「审批」，\n");
        sb.append("  // 或 role=dialog 可见弹层含「预定任务」；先取面积最小命中定位\n");
        sb.append("  // 本体，再爬最外层容器取 rect 并在其中数页签；无命中返回 null\n");
        sb.append("  function panelInfo(iw) {\n");
        sb.append("    if (!iw || iw < 768) return null;\n");
        sb.append("    var cands;\n");
        sb.append("    try {\n");
        sb.append("      cands = document.querySelectorAll('[role=\"dialog\"], [data-state=\"open\"], [class*=\"fixed\"], [class*=\"absolute\"]');\n");
        sb.append("    } catch (e) { return null; }\n");
        sb.append("    var bestEl = null;\n");
        sb.append("    var best = null;\n");
        sb.append("    var bestArea = Infinity;\n");
        sb.append("    for (var i = 0; i < cands.length; i++) {\n");
        sb.append("      var e = cands[i];\n");
        sb.append("      if (!isVisibleEl(e)) continue;\n");
        sb.append("      var r = e.getBoundingClientRect();\n");
        sb.append("      if (!r || r.width < 120 || r.height < 120) continue;\n");
        sb.append("      var txt = norm(e.textContent);\n");
        sb.append("      if (txt.indexOf('预定任务') < 0) continue;\n");
        sb.append("      var isDlg = false;\n");
        sb.append("      try { isDlg = e.getAttribute('role') === 'dialog'; } catch (err) {}\n");
        sb.append("      if (!isDlg) {\n");
        sb.append("        if (txt.indexOf('审批') < 0) continue;\n");
        sb.append("        if (!isOverlayPos(e)) continue;\n");
        sb.append("      }\n");
        sb.append("      var area = r.width * r.height;\n");
        sb.append("      if (area < bestArea) { bestArea = area; best = r; bestEl = e; }\n");
        sb.append("    }\n");
        sb.append("    if (!bestEl) return null;\n");
        sb.append("    var outer = panelOuter(bestEl, best);\n");
        sb.append("    var tabs = findTabs(outer.el, outer.rect);\n");
        sb.append("    var or = outer.rect;\n");
        sb.append("    return { el: outer.el, l: Math.round(or.left), t: Math.round(or.top),\n");
        sb.append("      w: Math.round(or.width), h: Math.round(or.height),\n");
        sb.append("      tabs: tabs.n, tabL: tabs.l, tabT: tabs.t, tabW: tabs.w, tabH: tabs.h,\n");
        sb.append("      tabEl: tabs.el };\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  // 面板几何是否值得重发（debug32）：rect/tabRect 任一变化超过\n");
        sb.append("  // 4 CSS px 或页签数变化 → 重发供宿主二次取景；小抖动不发。\n");
        sb.append("  // 判定通过即更新基准，避免同一变化连发\n");
        sb.append("  function panelGeomChanged(panel) {\n");
        sb.append("    if (!panel) { lastPanelGeom = null; return false; }\n");
        sb.append("    var g = [panel.l, panel.t, panel.w, panel.h, panel.tabs,\n");
        sb.append("      panel.tabL, panel.tabT, panel.tabW, panel.tabH];\n");
        sb.append("    if (!lastPanelGeom) { lastPanelGeom = g; return false; }\n");
        sb.append("    var changed = g[4] !== lastPanelGeom[4];\n");
        sb.append("    for (var i = 0; i < g.length && !changed; i++) {\n");
        sb.append("      if (i === 4) continue;\n");
        sb.append("      if (Math.abs(g[i] - lastPanelGeom[i]) > 4) changed = true;\n");
        sb.append("    }\n");
        sb.append("    if (changed) lastPanelGeom = g;\n");
        sb.append("    return changed;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function tick() {\n");
        sb.append("    if (!running) return;\n");
        sb.append("    var id = threadId();\n");
        sb.append("    if (!id) { lastSig = ''; return; }\n");
        sb.append("    var taskText = findCapsuleText();\n");
        sb.append("    var working = false;\n");
        sb.append("    if (taskText) working = true;\n");
        sb.append("    else if (hasStopButton()) working = true;\n");
        sb.append("    var nc = nativeCardPresent();\n");
        sb.append("    var iw = window.innerWidth || 0;\n");
        sb.append("    var panel = panelInfo(iw);\n");
        sb.append("    var po = !!panel;\n");
        sb.append("    if (po && !wasPanelOpen) {\n");
        sb.append("      // 打开 tick 滚顶，并安排后续约 1s/2s 两 tick 重试（debug32：\n");
        sb.append("      // 头部迟到渲染/React 恢复滚动时打开瞬间滚一次太早）\n");
        sb.append("      panelScrollRetry = 2;\n");
        sb.append("      var sc = scrollPanelToTop(panel.el, panel.tabEl);\n");
        sb.append("      lastPanelScrollBefore = sc.before;\n");
        sb.append("      lastPanelScrollAfter = sc.after;\n");
        sb.append("    } else if (po && panelScrollRetry > 0) {\n");
        sb.append("      panelScrollRetry--;\n");
        sb.append("      var sc2 = scrollPanelToTop(panel.el, panel.tabEl);\n");
        sb.append("      lastPanelScrollBefore = sc2.before;\n");
        sb.append("      lastPanelScrollAfter = sc2.after;\n");
        sb.append("    }\n");
        sb.append("    if (!po) panelScrollRetry = 0;\n");
        sb.append("    wasPanelOpen = po;\n");
        sb.append("    var geomChanged = panelGeomChanged(panel);\n");
        sb.append("    var sig = (working ? '1' : '0') + '|' + (taskText || '') + '|' + (nc ? '1' : '0') + '|' + id + '|' + iw + '|' + (po ? '1' : '0');\n");
        sb.append("    var now = Date.now();\n");
        sb.append("    if (sig !== lastSig || geomChanged || now - lastSentAt >= HEARTBEAT_MS) {\n");
        sb.append("      lastSig = sig;\n");
        sb.append("      lastSentAt = now;\n");
        sb.append("      emit({ working: working, taskText: taskText, nativeCard: nc, iw: iw,\n");
        sb.append("        panelOpen: po,\n");
        sb.append("        panelRectL: panel ? panel.l : 0, panelRectT: panel ? panel.t : 0,\n");
        sb.append("        panelRectW: panel ? panel.w : 0, panelRectH: panel ? panel.h : 0,\n");
        sb.append("        panelTabs: panel ? panel.tabs : 0,\n");
        sb.append("        panelTabL: panel ? panel.tabL : 0, panelTabT: panel ? panel.tabT : 0,\n");
        sb.append("        panelTabW: panel ? panel.tabW : 0, panelTabH: panel ? panel.tabH : 0,\n");
        sb.append("        panelScrollBefore: lastPanelScrollBefore,\n");
        sb.append("        panelScrollAfter: lastPanelScrollAfter });\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function start() {\n");
        sb.append("    if (running) return;\n");
        sb.append("    running = true;\n");
        sb.append("    wasPanelOpen = false;\n");
        sb.append("    panelScrollRetry = 0;\n");
        sb.append("    lastPanelGeom = null;\n");
        sb.append("    lastSig = '';\n");
        sb.append("    lastSentAt = 0;\n");
        sb.append("    timer = setInterval(tick, TICK_MS);\n");
        sb.append("    tick();\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function stop() {\n");
        sb.append("    if (!running) return;\n");
        sb.append("    running = false;\n");
        sb.append("    if (timer) { clearInterval(timer); timer = null; }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  window.__museThreadActivity = {\n");
        sb.append("    version: VERSION,\n");
        sb.append("    start: start,\n");
        sb.append("    stop: stop,\n");
        sb.append("    isRunning: function () { return running; }\n");
        sb.append("  };\n");
        sb.append("})();\n");
        return sb.toString();
    }
}
