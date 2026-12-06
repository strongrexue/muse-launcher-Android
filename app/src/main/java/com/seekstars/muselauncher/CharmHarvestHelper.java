package com.seekstars.muselauncher;

/**
 * 原装状态卡只读采集脚本生成器（v1.5.20 旁聊原生悬浮状态卡的数据来源）。
 *
 * 背景：muse.ai 主会话页顶部有平台原生的动态头像状态卡（class 含
 * group/status-avatar：56×56 圆形动态头像 VIDEO + 助手名 + 状态行），
 * 旁聊页平台不渲染此卡。用户选定方案：启动器用自己的原生 View 在旁聊页
 * 之上补一张同款卡，素材必须用原装卡的真实数据——本脚本负责在页面里
 * **只读观察**原生卡，把 {助手名, 状态文本, 视频地址, poster, 候选资源}
 * 经 MuseCharm 桥回传宿主（{@link CharmHarvestStore} 按账号落盘）。
 *
 * 红线：脚本只读 DOM（querySelector / textContent / currentSrc /
 * performance 资源表）+ MutationObserver 观察，绝不改页面 DOM/样式，
 * 与 TaskProbeHelper 同性质。视频地址为 blob: 或为空时，浏览器里播不了，
 * 此时从 performance.getEntriesByType('resource') 收集最近的 .mp4/.webm
 * 资源 URL（最多 5 条、时间倒序）作候选一并回传，宿主侧逐个试播。
 *
 * 注入落点：MainActivity.onPageFinished 的既有同步点（与 TaskProbe 并列），
 * 所有 muse.ai 页面都注入；没有原生卡的页面（旁聊等）扫不到目标就静默。
 * 快照去重：内容不变不重复回传；MutationObserver 节流 700ms 合并抖动。
 */
public final class CharmHarvestHelper {

    public static final String SCRIPT_VERSION = "1.0-launcher";

    private CharmHarvestHelper() {
    }

    public static String buildStartScript() {
        return getCoreScript()
            + "\n;(function(){try{if(window.__museCharmHarvest)window.__museCharmHarvest.start();}catch(e){}})();";
    }

    public static String buildStopScript() {
        return ";(function(){try{if(window.__museCharmHarvest)window.__museCharmHarvest.stop();}catch(e){}})();";
    }

    private static String getCoreScript() {
        StringBuilder sb = new StringBuilder(6144);
        sb.append("(function () {\n");
        sb.append("  'use strict';\n");
        sb.append("\n");
        sb.append("  var VERSION = '1.0-launcher';\n");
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
        sb.append("\n");
        sb.append("  var running = false;\n");
        sb.append("  var observer = null;\n");
        sb.append("  var debounceTimer = null;\n");
        sb.append("  var lastSent = '';\n");
        sb.append("  var lastDeepWalkAt = 0;\n");
        sb.append("\n");
        sb.append("  function norm(s) {\n");
        sb.append("    return (s || '').replace(/\\s+/g, ' ').trim();\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function cls(e) {\n");
        sb.append("    return (e && typeof e.className === 'string') ? e.className : '';\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function emit(payload) {\n");
        sb.append("    if (!running || !payload) return;\n");
        sb.append("    payload.__museCharm = true;\n");
        sb.append("    payload.kind = 'harvest';\n");
        sb.append("    payload.url = window.location ? window.location.href : '';\n");
        sb.append("    var raw = JSON.stringify(payload);\n");
        sb.append("    if (raw === lastSent) return;\n");
        sb.append("    lastSent = raw;\n");
        sb.append("    try {\n");
        sb.append("      if (window.MuseCharm && typeof window.MuseCharm.onHarvest === 'function') {\n");
        sb.append("        window.MuseCharm.onHarvest(raw);\n");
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
        sb.append("  function mediaOf(card) {\n");
        sb.append("    var all = walkAll(card, []);\n");
        sb.append("    var firstVideo = null, firstImg = null, charm = null;\n");
        sb.append("    for (var i = 0; i < all.length; i++) {\n");
        sb.append("      var e = all[i];\n");
        sb.append("      if (e.tagName !== 'VIDEO' && e.tagName !== 'IMG') continue;\n");
        sb.append("      if (!charm && cls(e).indexOf('hatch-muse-charm-media') >= 0) charm = e;\n");
        sb.append("      if (e.tagName === 'VIDEO' && !firstVideo) firstVideo = e;\n");
        sb.append("      if (e.tagName === 'IMG' && !firstImg) firstImg = e;\n");
        sb.append("    }\n");
        sb.append("    return charm || firstVideo || firstImg || null;\n");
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
        sb.append("  function resourceCandidates() {\n");
        sb.append("    var out = [];\n");
        sb.append("    try {\n");
        sb.append("      if (!window.performance || typeof window.performance.getEntriesByType !== 'function') return out;\n");
        sb.append("      var entries = window.performance.getEntriesByType('resource') || [];\n");
        sb.append("      var media = [];\n");
        sb.append("      for (var i = 0; i < entries.length; i++) {\n");
        sb.append("        var nm = (entries[i] && entries[i].name) || '';\n");
        sb.append("        if (/\\.(mp4|webm)(\\?|#|$)/i.test(nm)) media.push(nm);\n");
        sb.append("      }\n");
        sb.append("      for (var j = media.length - 1; j >= 0 && out.length < 5; j--) out.push(media[j]);\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    return out;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function scan() {\n");
        sb.append("    if (!running) return;\n");
        sb.append("    var card = findCard();\n");
        sb.append("    if (!card) return;\n");
        sb.append("    var media = mediaOf(card);\n");
        sb.append("    var texts = textsOf(card);\n");
        sb.append("    var src = '', poster = '';\n");
        sb.append("    if (media) {\n");
        sb.append("      try { src = media.currentSrc || media.src || media.getAttribute('src') || ''; } catch (e) {}\n");
        sb.append("      try { poster = media.poster || media.getAttribute('poster') || ''; } catch (e) {}\n");
        sb.append("    }\n");
        sb.append("    var candidates = [];\n");
        sb.append("    if (!src || src.indexOf('blob:') === 0) candidates = resourceCandidates();\n");
        sb.append("    emit({\n");
        sb.append("      name: texts.name,\n");
        sb.append("      statusText: texts.status,\n");
        sb.append("      videoSrc: src,\n");
        sb.append("      poster: poster,\n");
        sb.append("      candidates: candidates,\n");
        sb.append("      nativeCard: true\n");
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
        sb.append("    isRunning: function () { return running; }\n");
        sb.append("  };\n");
        sb.append("})();\n");
        return sb.toString();
    }
}
