package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
* 侧边栏「待确认请求」检测器：周期性对每个已加载账号的 WebView 执行检测脚本，
* 找出 muse.ai 对话里等待主人确认的组件（选项按钮组 / 审批确认卡片），
* 抽取问题文本与选项文本，供侧边栏徽标 + 浮层呈现；浮层点选项时再执行点击脚本，
* 在对应账号的 WebView 里点掉页面上的同一个按钮，全程不切换当前账号窗口。
*
* 检测脚本里的 DOM 特征分两层：
* 1) 审批卡片选择器（APPROVAL_CARD_SEL）：沿用 TaskProbeHelper 已在用的 muse.ai 卡片特征
* （role=group + aria-label 含「批准请求/审批请求/needs review」等），可信度较高；
* 2) 通用选项簇启发式（findOptionClusters）：muse.ai 选项组件的确切 DOM 无法在本地核验，
* 只能按结构特征推断——同一紧凑容器内 ≥2 个可见、带短文本、互不相同的按钮，
* 排除页眉/导航/输入区常驻按钮。属于启发式，可能漏检（选项被包在 iframe 且跨源时）或
* 误检（对话里出现结构相似的按钮组时）；所有阈值与词表集中在脚本顶部常量，便于按真实页面调整。
* 同源 iframe（选项组件可能是 srcdoc widget）会递归检测，跨源 iframe 无法穿透、自动跳过。
*
* 本类不依赖 Android UI（仅 org.json），解析/匹配逻辑可单元测试。
*/
public final class PendingRequestDetector {

public static final String SCRIPT_VERSION = "1.0-launcher";

/** 侧边栏轮询间隔：应用在前台时约 5 秒一轮 */
public static final long POLL_INTERVAL_MS = 5000L;

/** 单账号最多呈现的待确认请求数（与脚本内 MAX_REQUESTS 一致） */
public static final int MAX_REQUESTS = 5;

public static final String KIND_APPROVAL = "approval";
public static final String KIND_OPTIONS = "options";

/** 点击脚本返回值：已点击 */
public static final String CLICK_OK = "ok";
/** 点击脚本返回值：页面已变化，索引/文本对不上，需重新检测 */
public static final String CLICK_STALE = "stale";

/** 一个待确认请求：问题文本 + 与页面按钮一一对应的选项文本 */
public static final class PendingRequest {
public final String question;
public final List<String> options;
public final String kind;

public PendingRequest(String question, List<String> options, String kind) {
this.question = question == null? "": question;
this.options = Collections.unmodifiableList(new ArrayList<>(options));
this.kind = KIND_APPROVAL.equals(kind)? KIND_APPROVAL: KIND_OPTIONS;
}

@Override
public boolean equals(Object o) {
if (this == o) return true;
if (!(o instanceof PendingRequest)) return false;
PendingRequest other = (PendingRequest) o;
return question.equals(other.question)
&& options.equals(other.options)
&& kind.equals(other.kind);
}

@Override
public int hashCode() {
int h = question.hashCode();
h = 31 * h + options.hashCode();
h = 31 * h + kind.hashCode();
return h;
}

@Override
public String toString() {
return kind + "|" + question + "|" + options;
}
}

private PendingRequestDetector() {
}

// ---------- 脚本构建 ----------

private static String cachedDetectScript;

/** 检测脚本：返回 JSON 字符串 {"requests":[{question, options[], kind}]} */
public static String buildDetectScript() {
if (cachedDetectScript == null) {
cachedDetectScript = "(function(){\n" + getCoreBody()
+ "\nreturn slim(detectAll());\n})();";
}
return cachedDetectScript;
}

/**
* 点击脚本：在目标 WebView 内重新检测，按 requestIndex 定位请求，
* 优先按选项文本匹配（与 {@link #findOptionIndex} 同口径），文本对不上才退回 optionIndex，
* 命中后点击页面上的真实按钮。返回 "ok" / "stale" / "error"。
*/
public static String buildClickScript(int requestIndex, int optionIndex, String optionText) {
return "(function(){\n" + getCoreBody()
+ "\nreturn clickPending(" + requestIndex + ", " + optionIndex + ", "
+ JSONObject.quote(optionText == null? "": optionText) + ");\n})();";
}

// ---------- 结果解析 / 匹配（可单测） ----------

/** 文本归一化：与脚本内 norm() 同口径（折叠空白 + 去首尾） */
public static String normalizeText(String s) {
if (s == null) return "";
return s.replaceAll("\\s+", " ").trim();
}

/**
* 在请求的选项里按文本找下标：先精确（归一化后）匹配，再不分大小写匹配；
* 都找不到返回 -1。与点击脚本内的匹配口径一致。
*/
public static int findOptionIndex(PendingRequest req, String optionText) {
if (req == null || optionText == null) return -1;
String want = normalizeText(optionText);
if (want.isEmpty()) return -1;
for (int i = 0; i < req.options.size(); i++) {
if (normalizeText(req.options.get(i)).equals(want)) return i;
}
String wantLower = want.toLowerCase(Locale.ROOT);
for (int i = 0; i < req.options.size(); i++) {
if (normalizeText(req.options.get(i)).toLowerCase(Locale.ROOT).equals(wantLower)) {
return i;
}
}
return -1;
}

/**
* 解析 evaluateJavascript 的回调值。回调值是脚本返回字符串的 JSON 编码
* （带引号转义），先解一层再按 {"requests":[...]} 解析；也兼容直接传入裸 JSON。
* 任何异常/空值都返回空列表，绝不抛错影响主流程。解析时按（问题+选项）去重并截断。
*/
public static List<PendingRequest> parseResult(String rawValue) {
List<PendingRequest> out = new ArrayList<>();
String json = unwrapEvaluateValue(rawValue);
if (json == null || json.isEmpty()) return out;
try {
JSONObject root = new JSONObject(json);
JSONArray arr = root.optJSONArray("requests");
if (arr == null) return out;
Set<String> seen = new HashSet<>();
for (int i = 0; i < arr.length() && out.size() < MAX_REQUESTS; i++) {
JSONObject o = arr.optJSONObject(i);
if (o == null) continue;
String question = normalizeText(o.optString("question", ""));
JSONArray opts = o.optJSONArray("options");
if (opts == null) continue;
List<String> options = new ArrayList<>();
for (int j = 0; j < opts.length(); j++) {
String t = normalizeText(opts.optString(j, ""));
if (!t.isEmpty()) options.add(t);
}
if (options.isEmpty()) continue;
String kind = o.optString("kind", KIND_OPTIONS);
String key = question + "\n" + String.join("\n", options);
if (!seen.add(key)) continue;
out.add(new PendingRequest(question, options, kind));
}
} catch (Exception ignored) {
// 检测结果解析失败按「无待确认」处理，下一轮轮询会重试
}
return out;
}

/** 解开 evaluateJavascript 回调值的外层 JSON 字符串编码；"null"/空返回 null */
static String unwrapEvaluateValue(String raw) {
if (raw == null) return null;
String v = raw.trim();
if (v.isEmpty() || v.equals("null")) return null;
if (v.startsWith("\"")) {
try {
return new JSONArray("[" + v + "]").getString(0);
} catch (Exception e) {
return null;
}
}
return v;
}

// ---------- 检测/点击脚本核心（检测与点击共用，保证索引口径一致） ----------

private static String getCoreBody() {
StringBuilder sb = new StringBuilder(8192);
sb.append(" 'use strict';\n");
sb.append("\n");
sb.append(" // ===== 可配置常量：选择器/词表/阈值均为启发式，集中于此便于按 muse.ai 真实 DOM 调整 =====\n");
sb.append(" // 审批/确认卡片：沿用 TaskProbeHelper 已在用的 muse.ai 卡片特征\n");
sb.append(" var APPROVAL_CARD_SEL = '[role=\"group\"][aria-label*=\"批准请求\"],[role=\"group\"][aria-label*=\"审批请求\"],[role=\"group\"][aria-label*=\"权限请求\"],[role=\"group\"][aria-label*=\"approval request\" i],[role=\"group\"][aria-label*=\"permission request\" i],section[aria-label=\"需要审核\"],section[aria-label*=\"needs review\" i]';\n");
sb.append(" var CONTROL_SEL = 'button, [role=\"button\"], [role=\"option\"], input[type=\"button\"], input[type=\"submit\"]';\n");
sb.append(" var EXCLUDE_ANCESTOR_SEL = 'header, nav, aside, footer, [role=\"navigation\"], [role=\"banner\"], [role=\"toolbar\"]';\n");
sb.append(" // 聊天区常驻按钮不算待确认选项（精确匹配归一化文本）\n");
sb.append(" var EXCLUDE_TEXTS = ['发送', '停止', '停止生成', '取消生成', '复制', '编辑', '删除', '分享', '重试', '重新生成', '新建对话', '设置', '附件', '上传附件', 'send', 'stop', 'stop generating', 'copy', 'edit', 'delete', 'share', 'retry', 'regenerate', 'new chat', 'settings', 'attach'];\n");
sb.append(" var MIN_OPTIONS = 2;\n");
sb.append(" var MAX_OPTIONS = 8;\n");
sb.append(" var MAX_REQUESTS = ").append(MAX_REQUESTS).append(";\n");
sb.append(" var MAX_OPTION_TEXT = 80;\n");
sb.append(" var MAX_QUESTION_TEXT = 300;\n");
sb.append("\n");
sb.append(" function norm(s) { return (s || '').replace(/\\s+/g, ' ').trim();}\n");
sb.append(" function clip(s) { s = norm(s); return s.length > MAX_QUESTION_TEXT? s.slice(s.length - MAX_QUESTION_TEXT): s;}\n");
sb.append(" function textOf(el) {\n");
sb.append(" if (!el) return '';\n");
sb.append(" if (el.tagName === 'INPUT') return norm(el.value);\n");
sb.append(" return norm(el.textContent || '');\n");
sb.append("}\n");
sb.append("\n");
sb.append(" function isShown(el) {\n");
sb.append(" if (!el ||!el.isConnected) return false;\n");
sb.append(" if (el.disabled || el.getAttribute('aria-disabled') === 'true') return false;\n");
sb.append(" var doc = el.ownerDocument || document;\n");
sb.append(" var win = doc.defaultView || window;\n");
sb.append(" var node = el;\n");
sb.append(" while (node && node.nodeType === 1) {\n");
sb.append(" var cs = null;\n");
sb.append(" try { cs = win.getComputedStyle(node);} catch (e) { cs = null;}\n");
sb.append(" if (cs && (cs.display === 'none' || cs.visibility === 'hidden' || cs.visibility === 'collapse')) return false;\n");
sb.append(" node = node.parentElement;\n");
sb.append("}\n");
sb.append(" // 后台账号 WebView 处于 hidden 态、无布局矩形：与 AutoApproveHelper 一致，跳过矩形检查\n");
sb.append(" if (doc.visibilityState === 'hidden') return true;\n");
sb.append(" if (!el.getClientRects) return false;\n");
sb.append(" var r = el.getBoundingClientRect();\n");
sb.append(" return!!(r && r.width > 0 && r.height > 0 && el.getClientRects().length);\n");
sb.append("}\n");
sb.append("\n");
sb.append(" function isExcludedText(t) {\n");
sb.append(" var lt = (t || '').toLowerCase();\n");
sb.append(" for (var i = 0; i < EXCLUDE_TEXTS.length; i++) { if (lt === EXCLUDE_TEXTS[i]) return true;}\n");
sb.append(" return false;\n");
sb.append("}\n");
sb.append("\n");
sb.append(" function inExcludedArea(el) {\n");
sb.append(" try { return!!(el.closest && el.closest(EXCLUDE_ANCESTOR_SEL));} catch (e) { return false;}\n");
sb.append("}\n");
sb.append("\n");
sb.append(" function usableButton(el) {\n");
sb.append(" if (!isShown(el) || inExcludedArea(el)) return false;\n");
sb.append(" var t = textOf(el);\n");
sb.append(" if (!t || t.length > MAX_OPTION_TEXT) return false;\n");
sb.append(" if (isExcludedText(t)) return false;\n");
sb.append(" return true;\n");
sb.append("}\n");
sb.append("\n");
sb.append(" // 问题文本：优先容器 aria-label，否则向上逐层找最近的前置兄弟文本块（取尾段，问题通常紧贴选项上方）\n");
sb.append(" function questionFor(container) {\n");
sb.append(" var al = container.getAttribute? norm(container.getAttribute('aria-label') || ''): '';\n");
sb.append(" if (al.length >= 2) return clip(al);\n");
sb.append(" var node = container;\n");
sb.append(" for (var d = 0; d < 5 && node; d++) {\n");
sb.append(" var sib = node.previousElementSibling;\n");
sb.append(" while (sib) {\n");
sb.append(" if (!(sib.querySelector && sib.querySelector(CONTROL_SEL))) {\n");
sb.append(" var t = norm(sib.textContent || '');\n");
sb.append(" if (t.length >= 2) return clip(t);\n");
sb.append("}\n");
sb.append(" sib = sib.previousElementSibling;\n");
sb.append("}\n");
sb.append(" node = node.parentElement;\n");
sb.append("}\n");
sb.append(" return '';\n");
sb.append("}\n");
sb.append("\n");
sb.append(" // 顶层文档 + 全部同源 iframe（选项组件可能是内嵌 widget）；跨源 iframe 自动跳过\n");
sb.append(" function collectDocs() {\n");
sb.append(" var docs = [document];\n");
sb.append(" var walk = function (doc) {\n");
sb.append(" var frames = doc.querySelectorAll('iframe, frame');\n");
sb.append(" for (var i = 0; i < frames.length; i++) {\n");
sb.append(" try {\n");
sb.append(" var d = frames[i].contentDocument;\n");
sb.append(" if (d) { docs.push(d); walk(d);}\n");
sb.append("} catch (e) {}\n");
sb.append("}\n");
sb.append("};\n");
sb.append(" walk(document);\n");
sb.append(" return docs;\n");
sb.append("}\n");
sb.append("\n");
sb.append(" function findApprovalRequests(doc, used, out) {\n");
sb.append(" var cards = doc.querySelectorAll(APPROVAL_CARD_SEL);\n");
sb.append(" for (var i = 0; i < cards.length; i++) {\n");
sb.append(" var card = cards[i];\n");
sb.append(" if (!isShown(card)) continue;\n");
sb.append(" var btns = [];\n");
sb.append(" var list = card.querySelectorAll(CONTROL_SEL);\n");
sb.append(" for (var j = 0; j < list.length; j++) {\n");
sb.append(" if (usableButton(list[j])) btns.push(list[j]);\n");
sb.append("}\n");
sb.append(" if (!btns.length) continue;\n");
sb.append(" var q = norm(card.getAttribute('aria-label') || '');\n");
sb.append(" if (!q) {\n");
sb.append(" q = norm(card.textContent || '');\n");
sb.append(" for (var k = 0; k < btns.length; k++) { q = q.split(textOf(btns[k])).join(' ');}\n");
sb.append(" q = clip(q);\n");
sb.append("}\n");
sb.append(" for (var m = 0; m < btns.length; m++) used.add(btns[m]);\n");
sb.append(" out.push({ question: q, options: btns.map(textOf), kind: 'approval', els: btns});\n");
sb.append("}\n");
sb.append("}\n");
sb.append("\n");
sb.append(" // 通用选项簇：按父级/祖父级容器分组，完整簇（2-8 个互不相同短文本按钮）才算\n");
sb.append(" function findOptionClusters(doc, used, out) {\n");
sb.append(" var all = doc.querySelectorAll(CONTROL_SEL);\n");
sb.append(" var byContainer = new Map();\n");
sb.append(" var groupList = [];\n");
sb.append(" function addTo(container, btn, depth) {\n");
sb.append(" var g = byContainer.get(container);\n");
sb.append(" if (!g) { g = { container: container, btns: [], depth: depth}; byContainer.set(container, g); groupList.push(g);}\n");
sb.append(" if (g.btns.indexOf(btn) === -1) g.btns.push(btn);\n");
sb.append("}\n");
sb.append(" for (var i = 0; i < all.length; i++) {\n");
sb.append(" var b = all[i];\n");
sb.append(" if (!usableButton(b) || used.has(b)) continue;\n");
sb.append(" if (b.parentElement) addTo(b.parentElement, b, 1);\n");
sb.append(" if (b.parentElement && b.parentElement.parentElement) addTo(b.parentElement.parentElement, b, 2);\n");
sb.append("}\n");
sb.append(" // 小簇优先（避免把两个相邻问题误并成一簇），同大小时深层（更紧凑）优先\n");
sb.append(" groupList.sort(function (x, y) { return (x.btns.length - y.btns.length) || (y.depth - x.depth);});\n");
sb.append(" var claimed = new Set();\n");
sb.append(" for (var gi = 0; gi < groupList.length; gi++) {\n");
sb.append(" var grp = groupList[gi];\n");
sb.append(" var partial = false;\n");
sb.append(" for (var p = 0; p < grp.btns.length; p++) { if (claimed.has(grp.btns[p]) || used.has(grp.btns[p])) { partial = true; break;}}\n");
sb.append(" if (partial) continue;\n");
sb.append(" if (grp.btns.length < MIN_OPTIONS || grp.btns.length > MAX_OPTIONS) continue;\n");
sb.append(" var texts = grp.btns.map(textOf);\n");
sb.append(" if (new Set(texts).size!== texts.length) continue;\n");
sb.append(" for (var c = 0; c < grp.btns.length; c++) claimed.add(grp.btns[c]);\n");
sb.append(" out.push({ question: questionFor(grp.container), options: texts, kind: 'options', els: grp.btns});\n");
sb.append("}\n");
sb.append("}\n");
sb.append("\n");
sb.append(" function detectAll() {\n");
sb.append(" var out = [];\n");
sb.append(" var seen = {};\n");
sb.append(" var docs = collectDocs();\n");
sb.append(" for (var di = 0; di < docs.length; di++) {\n");
sb.append(" var used = new Set();\n");
sb.append(" var items = [];\n");
sb.append(" findApprovalRequests(docs[di], used, items);\n");
sb.append(" findOptionClusters(docs[di], used, items);\n");
sb.append(" for (var k = 0; k < items.length; k++) {\n");
sb.append(" var key = items[k].question + '\\n' + items[k].options.join('\\n');\n");
sb.append(" if (seen[key]) continue;\n");
sb.append(" seen[key] = true;\n");
sb.append(" out.push(items[k]);\n");
sb.append(" if (out.length >= MAX_REQUESTS) return out;\n");
sb.append("}\n");
sb.append("}\n");
sb.append(" return out;\n");
sb.append("}\n");
sb.append("\n");
sb.append(" function slim(list) {\n");
sb.append(" var arr = [];\n");
sb.append(" for (var i = 0; i < list.length; i++) arr.push({ question: list[i].question, options: list[i].options, kind: list[i].kind});\n");
sb.append(" return JSON.stringify({ requests: arr});\n");
sb.append("}\n");
sb.append("\n");
sb.append(" // 与检测共用同一份 detectAll 结果，保证浮层索引与页面元素严格对应\n");
sb.append(" function clickPending(reqIdx, optIdx, optText) {\n");
sb.append(" var list = detectAll();\n");
sb.append(" if (reqIdx < 0 || reqIdx >= list.length) return 'stale';\n");
sb.append(" var item = list[reqIdx];\n");
sb.append(" var target = -1;\n");
sb.append(" var want = norm(optText || '').toLowerCase();\n");
sb.append(" if (want) {\n");
sb.append(" for (var i = 0; i < item.options.length; i++) {\n");
sb.append(" if (norm(item.options[i]).toLowerCase() === want) { target = i; break;}\n");
sb.append("}\n");
sb.append("}\n");
sb.append(" if (target < 0) target = optIdx;\n");
sb.append(" if (target < 0 || target >= item.els.length) return 'stale';\n");
sb.append(" var el = item.els[target];\n");
sb.append(" if (!el ||!el.isConnected) return 'stale';\n");
sb.append(" try { el.scrollIntoView({ block: 'center'});} catch (e) {}\n");
sb.append(" try { el.click(); return 'ok';} catch (e2) { return 'error';}\n");
sb.append("}\n");
return sb.toString();
}
}
