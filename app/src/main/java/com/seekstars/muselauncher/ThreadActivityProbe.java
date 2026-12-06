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
 * DIAG 日志里确认布局宽度真的到了 ~768、真卡是否随之出现。
 *
 * 判定口径：
 * - 任务胶囊：class 含 bg-fill-blur-thick 且 rounded-full、文本非空，
 *   且排除标题按钮（BUTTON 标签，TopDig pill2 实证标题按钮同为
 *   bg-fill-blur-thick+rounded-full）与输入框（含 textarea/contenteditable
 *   后代或自身可编辑）、位置须在视口上部 30% 内、尺寸 ≤360×64；
 * - 无胶囊时找「停止生成」类控件（button/[role=button] 的 aria-label
 *   或文本含 停止|Stop 且可见）→ working=true、taskText 为空；
 * - nativeCard：页面里存在 class 含 status-avatar 的元素（平台哪天自己
 *   渲染了卡，原生悬浮卡靠这条让位）。
 *
 * 回传纪律：状态签名（working|taskText|nativeCard|threadId|iw）变化才发，
 * 另加 15 秒心跳防丢；SPA 切到别的旁聊会因 threadId 入签名自动重发，
 * 宽布局开/关引起 innerWidth 变化也会因 iw 入签名立即重发。
 * 非真实旁聊页（主页、/thread/new 等）永不回传。脚本全程只读，不改
 * 页面 DOM/样式，与 TaskProbeHelper 同性质。
 *
 * 注入落点：MainActivity.onPageFinished 既有同步点，所有 muse.ai 页面
 * 都注入；脚本内部以 location.pathname 自检，非旁聊页仅保留 1 秒一次
 * 的路径检查（为 SPA 跳进旁聊时能接上），不做任何 DOM 扫描。
 */
public final class ThreadActivityProbe {

    public static final String SCRIPT_VERSION = "1.0-launcher";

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
        sb.append("  var VERSION = '1.0-launcher';\n");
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
        sb.append("    var sig = (working ? '1' : '0') + '|' + (taskText || '') + '|' + (nc ? '1' : '0') + '|' + id + '|' + iw;\n");
        sb.append("    var now = Date.now();\n");
        sb.append("    if (sig !== lastSig || now - lastSentAt >= HEARTBEAT_MS) {\n");
        sb.append("      lastSig = sig;\n");
        sb.append("      lastSentAt = now;\n");
        sb.append("      emit({ working: working, taskText: taskText, nativeCard: nc, iw: iw });\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function start() {\n");
        sb.append("    if (running) return;\n");
        sb.append("    running = true;\n");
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
