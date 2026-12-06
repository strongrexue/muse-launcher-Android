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
 * 都只进 harvest 日志供识别元素，不用于跳转。悬浮卡的点击由宿主在
 * 当前旁聊页执行 {@link #buildCardTapScript()} 页内触发。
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
     * 悬浮卡点击的页内触发脚本（debug20，debug21 放宽为 v2）：用户点
     * 悬浮卡时宿主对**当前旁聊页**执行本脚本，复刻原装卡点击在页内
     * 打开审批面板的路径——
     * step1：先按原选择器在页面头部找头像/状态入口（header 内
     * [class*=status-avatar]、[class*=avatar]、img[alt*=avatar]）的
     * 可点击祖先并 click；找不到时兜底——全页 button/a/[role=button]
     * 中位于顶部（rect.top&lt;70、高 ≤72）且内含 img/svg 的元素取最靠右
     * 的一个 click（debug20 真机上原选择器在旁聊页零命中，日志全是
     * no-entry）；仍找不到时进倾倒模式：把顶部区域（rect.top&lt;90）
     * 的可点击元素逐个以 step=0 回传（最多 10 条，带 tag/class/文本/
     * aria-label/尺寸位置），供下一轮真机日志直接认出真正的面板入口；
     * step2：step1 成功才跑——轮询最多约 2 秒等面板出现，找文本为
     * 「审批」或 href/class 含 approvals 的页签/按钮并 click。
     * 每步结果经 MuseCharm 桥 onTapStep 回传（kind=tapStep），宿主在
     * DIAG 下打 `tap step` 日志——本轮以日志为验收依据。脚本只由用户
     * 点击手势触发，不随页面注入常驻。
     */
    public static String buildCardTapScript() {
        StringBuilder sb = new StringBuilder(2048);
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
        sb.append("  function clickableOf(el) {\n");
        sb.append("    var n = el, g = 0;\n");
        sb.append("    while (n && g++ < 8) {\n");
        sb.append("      if (n.tagName === 'A' || n.tagName === 'BUTTON'\n");
        sb.append("          || (n.getAttribute && n.getAttribute('role') === 'button')) return n;\n");
        sb.append("      n = n.parentElement;\n");
        sb.append("    }\n");
        sb.append("    return null;\n");
        sb.append("  }\n");
        sb.append("  function brief(e) {\n");
        sb.append("    return (e.tagName || '') + '|' + cls(e).slice(0, 80);\n");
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
        sb.append("  function allClickables() {\n");
        sb.append("    try { return document.querySelectorAll('a,button,[role=\"button\"]'); }\n");
        sb.append("    catch (e) { return []; }\n");
        sb.append("  }\n");
        sb.append("  function hasMedia(e) {\n");
        sb.append("    try { return !!e.querySelector('img,svg'); } catch (err) { return false; }\n");
        sb.append("  }\n");
        sb.append("  // step1：头部头像/状态入口（原选择器）\n");
        sb.append("  var scope = document.querySelector('header') || document.body;\n");
        sb.append("  var cands = [];\n");
        sb.append("  try {\n");
        sb.append("    cands = scope.querySelectorAll('[class*=\"status-avatar\"],[class*=\"avatar\"],img[alt*=\"avatar\"]');\n");
        sb.append("  } catch (e) {}\n");
        sb.append("  var target = null;\n");
        sb.append("  for (var i = 0; i < cands.length; i++) {\n");
        sb.append("    target = clickableOf(cands[i]);\n");
        sb.append("    if (target) break;\n");
        sb.append("  }\n");
        sb.append("  if (!target) {\n");
        sb.append("    // 兜底（debug21）：顶部带图/图标的可点击元素取最靠右的一个\n");
        sb.append("    var clicks = allClickables();\n");
        sb.append("    var bestLeft = -Infinity;\n");
        sb.append("    for (var f = 0; f < clicks.length; f++) {\n");
        sb.append("      var fe = clicks[f];\n");
        sb.append("      var fr = rectOf(fe);\n");
        sb.append("      if (!fr || fr.width <= 0 || fr.height <= 0) continue;\n");
        sb.append("      if (!(fr.top < 70) || fr.height > 72) continue;\n");
        sb.append("      if (!hasMedia(fe)) continue;\n");
        sb.append("      if (fr.left > bestLeft) { bestLeft = fr.left; target = fe; }\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("  if (!target) {\n");
        sb.append("    // 倾倒模式（debug21）：顶部可点击元素逐个 step=0 回传供认入口\n");
        sb.append("    var dump = allClickables();\n");
        sb.append("    var dumped = 0;\n");
        sb.append("    for (var d = 0; d < dump.length && dumped < 10; d++) {\n");
        sb.append("      var de = dump[d];\n");
        sb.append("      var dr = rectOf(de);\n");
        sb.append("      if (!dr || dr.width <= 0 || dr.height <= 0 || !(dr.top < 90)) continue;\n");
        sb.append("      var aria = '';\n");
        sb.append("      try { aria = de.getAttribute('aria-label') || ''; } catch (err) {}\n");
        sb.append("      report(0, false, (de.tagName || '') + '|' + cls(de).slice(0, 60)\n");
        sb.append("        + '|' + normText(de.textContent).slice(0, 16)\n");
        sb.append("        + '|' + normText(aria).slice(0, 24)\n");
        sb.append("        + '|' + Math.round(dr.width) + 'x' + Math.round(dr.height)\n");
        sb.append("        + '@' + Math.round(dr.left) + ',' + Math.round(dr.top));\n");
        sb.append("      dumped++;\n");
        sb.append("    }\n");
        sb.append("    report(1, false, 'no-entry');\n");
        sb.append("    report(2, false, 'skipped');\n");
        sb.append("    return;\n");
        sb.append("  }\n");
        sb.append("  try {\n");
        sb.append("    target.click();\n");
        sb.append("    report(1, true, briefRect(target));\n");
        sb.append("  } catch (e) {\n");
        sb.append("    report(1, false, briefRect(target));\n");
        sb.append("    report(2, false, 'skipped');\n");
        sb.append("    return;\n");
        sb.append("  }\n");
        sb.append("  // step2：轮询等面板，找「审批」/approvals 入口\n");
        sb.append("  var tries = 0;\n");
        sb.append("  var timer = setInterval(function () {\n");
        sb.append("    tries++;\n");
        sb.append("    var hit = null;\n");
        sb.append("    try {\n");
        sb.append("      var all = document.querySelectorAll('a,button,[role=\"tab\"],[role=\"button\"]');\n");
        sb.append("      for (var j = 0; j < all.length; j++) {\n");
        sb.append("        var e = all[j];\n");
        sb.append("        var t = (e.textContent || '').replace(/\\s+/g, ' ').trim();\n");
        sb.append("        var h = (e.getAttribute && e.getAttribute('href')) || '';\n");
        sb.append("        var c = cls(e);\n");
        sb.append("        if (t.indexOf('审批') < 0 && h.indexOf('approvals') < 0 && c.indexOf('approvals') < 0) continue;\n");
        sb.append("        var r = e.getBoundingClientRect();\n");
        sb.append("        if (r && r.width > 0 && r.height > 0) { hit = e; break; }\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    if (hit) {\n");
        sb.append("      clearInterval(timer);\n");
        sb.append("      try { hit.click(); } catch (e) {}\n");
        sb.append("      report(2, true, brief(hit));\n");
        sb.append("    } else if (tries >= 8) {\n");
        sb.append("      clearInterval(timer);\n");
        sb.append("      report(2, false, 'panel-timeout');\n");
        sb.append("    }\n");
        sb.append("  }, 250);\n");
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
