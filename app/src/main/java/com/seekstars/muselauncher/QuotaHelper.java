package com.seekstars.muselauncher;

import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 账号额度（周额度 / 永久额度）读取与解析。
 *
 * 数据来源调查结论（2026-12-06）：muse.ai 没有公开的用量 JSON 接口；
 * 用户自己的 muse2api 网关同样读不到接口，它的浏览器驱动是打开页面后
 * 依次点开底部 dock 的 Settings 菜单 → Settings 项 → 在设置对话框里读
 * 「Usage / 用量」一节的渲染文本（plan、周用量百分比、重置日、Additional
 * tokens 永久额度），读后按 Escape 关对话框，缓存 30 分钟。本类即该方案的
 * 页内移植：{@link #buildProbeScript()} 生成在账号 WebView 会话内执行的
 * 自动化脚本（点击 + 轮询对话框文本 + 关闭对话框），结果经 MuseQuota
 * JavascriptInterface 回传原始对话框文本，{@link #parseUsageText(String)}
 * 按与 muse2api 相同的规则（英 / 简中 / 繁中三语标签）解析。
 * 解析失败（found=false）时调用方保留旧缓存或显示占位，绝不编造数字。
 */
public final class QuotaHelper {

    /** 百分比未知时的哨兵值 */
    public static final double UNKNOWN = -1;

    private QuotaHelper() {
    }

    /** 一次额度快照；found 仅在读到周用量百分比时为 true（与 muse2api 口径一致） */
    public static final class Snapshot {
        public final String plan;
        public final double weeklyUsedPct;
        public final double extraUsedPct;
        public final String extraLeft;
        public final String resetsAt;
        public final boolean found;

        public Snapshot(String plan, double weeklyUsedPct, double extraUsedPct,
                        String extraLeft, String resetsAt, boolean found) {
            this.plan = plan;
            this.weeklyUsedPct = weeklyUsedPct;
            this.extraUsedPct = extraUsedPct;
            this.extraLeft = extraLeft;
            this.resetsAt = resetsAt;
            this.found = found;
        }

        public static Snapshot notFound() {
            return new Snapshot(null, UNKNOWN, UNKNOWN, null, null, false);
        }
    }

    /** 百分比钳制到 [0, 100]；未知值（负数 / NaN）原样返回供调用方判空 */
    public static double clampPct(double v) {
        if (Double.isNaN(v) || v < 0) return v;
        if (v > 100) return 100;
        return v;
    }

    // ---------- 用量文本解析（移植自 muse2api drivers/browser/dom.py） ----------

    private static final String[] USAGE_HEADINGS = {"usage", "用量", "使用量"};
    private static final String[] LANGUAGE_HEADINGS = {"language", "语言", "語言"};
    private static final Pattern PLAN =
            Pattern.compile("\\bplan\\b|計劃|计划|方案",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern RESET_EN =
            Pattern.compile("Weekly limit resets? on ([^\\n]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern RESET_ZH = Pattern.compile(
            "(?:每(?:週|周|星期)|週|周)(?:上限|限額|限额|額度|额度)"
                    + "(?:會|会|將|将)?(?:於|于|在)\\s*([^\\n]*?)\\s*(?:重設|重置)");
    private static final Pattern EXTRA_HEADING = Pattern.compile(
            "^(?:(?:Additional|Extra)\\s+tokens|(?:額外|额外)(?:的)?"
                    + "(?:符元|符記|代幣|代币|令牌|憑證|凭证|tokens))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PCT_USED = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*%\\s*(?:used|已用|已使用)", Pattern.CASE_INSENSITIVE);
    private static final Pattern USED_PCT = Pattern.compile(
            "已(?:使)?用\\s*(\\d+(?:\\.\\d+)?)\\s*%");
    private static final Pattern PAREN = Pattern.compile("\\(([^)]+)\\)");
    private static final Pattern TOKEN_LEFT = Pattern.compile(
            "\\b\\d+[A-Z]?\\s+(?:tokens?|令牌|憑證|代幣)(?:\\s+(?:left|remaining))?\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    /** 行内的「已用百分比」；超出 [0,100] 视为无效（与 muse2api _used_pct 一致） */
    private static Double usedPct(String line) {
        Matcher m = PCT_USED.matcher(line);
        if (!m.find()) {
            m = USED_PCT.matcher(line);
            if (!m.find()) return null;
        }
        try {
            double v = Double.parseDouble(m.group(1));
            return (v >= 0 && v <= 100) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 取 Usage 标题与 Language 标题之间的行（找不到 Usage 标题时从头开始） */
    private static List<String> usageSection(String text) {
        String normalized = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC);
        List<String> lines = new ArrayList<>();
        for (String raw : normalized.split("\\R")) {
            String ln = raw.trim();
            if (!ln.isEmpty()) lines.add(ln);
        }
        int start = 0;
        for (int i = 0; i < lines.size(); i++) {
            if (contains(USAGE_HEADINGS, lines.get(i).toLowerCase(Locale.ROOT))) {
                start = i + 1;
                break;
            }
        }
        List<String> section = new ArrayList<>(lines.subList(start, lines.size()));
        int end = section.size();
        for (int i = 0; i < section.size(); i++) {
            if (contains(LANGUAGE_HEADINGS, section.get(i).toLowerCase(Locale.ROOT))) {
                end = i;
                break;
            }
        }
        return new ArrayList<>(section.subList(0, end));
    }

    private static boolean contains(String[] arr, String v) {
        for (String s : arr) {
            if (s.equals(v)) return true;
        }
        return false;
    }

    /** 永久额度剩余描述：优先括号内文本（如 "2B tokens left"），否则整行代币余额 */
    private static String extraTokensLeft(List<String> lines) {
        for (String ln : lines) {
            Matcher m = PAREN.matcher(ln);
            if (m.find()) return m.group(1).trim();
            if (usedPct(ln) != null) continue;
            if (TOKEN_LEFT.matcher(ln).find()) return ln.trim();
        }
        return null;
    }

    /**
     * 解析设置对话框的 Usage 一节文本（英 / 简中 / 繁中）。
     * 周百分比取「Additional tokens」标题行之前的第一个已用百分比；
     * 永久百分比取该标题行起的第一个已用百分比（muse2api 只取剩余描述，
     * 这里按产品需求补取百分比，规则与周百分比同一套）。
     */
    public static Snapshot parseUsageText(String text) {
        List<String> lines = usageSection(text);
        String joined = String.join("\n", lines);

        String plan = null;
        for (String ln : lines) {
            if (PLAN.matcher(ln).find()) {
                plan = ln;
                break;
            }
        }
        String resetsAt = null;
        Matcher rm = RESET_EN.matcher(joined);
        if (rm.find()) {
            resetsAt = rm.group(1).trim();
        } else {
            rm = RESET_ZH.matcher(joined);
            if (rm.find()) resetsAt = rm.group(1).trim();
        }
        int extraAt = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            if (EXTRA_HEADING.matcher(lines.get(i)).find()) {
                extraAt = i;
                break;
            }
        }
        double weekly = UNKNOWN;
        for (int i = 0; i < extraAt; i++) {
            Double v = usedPct(lines.get(i));
            if (v != null) {
                weekly = v;
                break;
            }
        }
        double extra = UNKNOWN;
        for (int i = extraAt; i < lines.size(); i++) {
            Double v = usedPct(lines.get(i));
            if (v != null) {
                extra = v;
                break;
            }
        }
        String extraLeft = extraTokensLeft(lines.subList(extraAt, lines.size()));
        return new Snapshot(plan, weekly, extra, extraLeft, resetsAt, weekly != UNKNOWN);
    }

    /** 解析 MuseQuota 桥回传的 {"text": "..."} 载荷并继续解析用量文本 */
    public static Snapshot parseBridgePayload(String json) {
        if (json == null || json.isEmpty()) return Snapshot.notFound();
        try {
            JSONObject obj = new JSONObject(json);
            String text = obj.optString("text", "");
            if (text.isEmpty()) return Snapshot.notFound();
            return parseUsageText(text);
        } catch (Exception e) {
            return Snapshot.notFound();
        }
    }

    // ---------- 页内探针脚本 ----------

    /**
     * 在账号 WebView 的 muse.ai 页面内执行的额度探针：
     * Escape 清场 → 点 dock 的 Settings 入口（[data-testid="hatch-dock-more"]
     * 或 aria-label 为 Settings/设置/設定 的按钮）→ 点菜单里的 Settings 项 →
     * 轮询设置对话框文本直到出现已用百分比或超时 → 关闭对话框（Escape/关闭按钮，
     * 确认关掉后才回报）→ 经 window.MuseQuota.onQuotaResult 回传 {"text": ...}。
     * 全程带重入保护与 25 秒兜底回报，失败一律回空文本（调用方保留旧值）。
     */
    public static String buildProbeScript() {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("(function(){");
        sb.append("try{");
        sb.append("if(window.__museQuotaProbe&&window.__museQuotaProbe.running)return;");
        sb.append("window.__museQuotaProbe={running:true};");
        sb.append("var done=false;");
        sb.append("function report(text){");
        sb.append("if(done)return;done=true;");
        sb.append("try{window.__museQuotaProbe.running=false;}catch(e){}");
        sb.append("try{if(window.MuseQuota&&typeof window.MuseQuota.onQuotaResult==='function')");
        sb.append("window.MuseQuota.onQuotaResult(JSON.stringify({text:text||''}));}catch(e){}");
        sb.append("}");
        sb.append("setTimeout(function(){report('');},25000);");
        sb.append("var SETTINGS=['Settings','设置','設定'];");
        sb.append("function visible(e){return !!e&&e.getClientRects().length>0"
                + "&&getComputedStyle(e).visibility!=='hidden';}");
        sb.append("function clickEl(el){");
        sb.append("if(!el)return;");
        sb.append("try{");
        sb.append("var r=el.getBoundingClientRect();");
        sb.append("var o={bubbles:true,cancelable:true,view:window,"
                + "clientX:Math.round(r.x+r.width/2),clientY:Math.round(r.y+r.height/2)};");
        sb.append("try{el.dispatchEvent(new PointerEvent('pointerdown',o));}catch(e){}");
        sb.append("el.dispatchEvent(new MouseEvent('mousedown',o));");
        sb.append("try{el.dispatchEvent(new PointerEvent('pointerup',o));}catch(e){}");
        sb.append("el.dispatchEvent(new MouseEvent('mouseup',o));");
        sb.append("el.click();");
        sb.append("}catch(e){try{el.click();}catch(e2){}}");
        sb.append("}");
        sb.append("function esc(){");
        sb.append("try{");
        sb.append("var o={key:'Escape',code:'Escape',keyCode:27,which:27,bubbles:true,cancelable:true};");
        sb.append("document.dispatchEvent(new KeyboardEvent('keydown',o));");
        sb.append("document.dispatchEvent(new KeyboardEvent('keyup',o));");
        sb.append("}catch(e){}");
        sb.append("}");
        sb.append("function dialogEl(){");
        sb.append("var ds=document.querySelectorAll('[role=\"dialog\"],[aria-modal=\"true\"]');");
        sb.append("for(var i=0;i<ds.length;i++){if(visible(ds[i]))return ds[i];}");
        sb.append("return null;");
        sb.append("}");
        sb.append("function dialogText(){var d=dialogEl();return d?(d.innerText||''):'';}");
        sb.append("function finish(text){");
        sb.append("var tries=0;esc();");
        sb.append("(function check(){");
        sb.append("tries++;");
        sb.append("if(!dialogEl()){report(text);return;}");
        sb.append("if(tries>=6){report(text);return;}");
        sb.append("if(tries===2){");
        sb.append("var d=dialogEl();");
        sb.append("if(d){var bs=d.querySelectorAll('button,[role=\"button\"]');");
        sb.append("for(var j=0;j<bs.length;j++){");
        sb.append("var lbl=(bs[j].getAttribute('aria-label')||'').trim();");
        sb.append("if(/^(close|关闭|關閉)$/i.test(lbl)){clickEl(bs[j]);break;}");
        sb.append("}}}");
        sb.append("esc();");
        sb.append("setTimeout(check,300);");
        sb.append("})();");
        sb.append("}");
        sb.append("function findEntry(){");
        sb.append("var d=document.querySelector('[data-testid=\"hatch-dock-more\"]');");
        sb.append("if(d&&visible(d))return d;");
        sb.append("var bs=document.querySelectorAll('button,[role=\"button\"]');");
        sb.append("for(var i=0;i<bs.length;i++){");
        sb.append("if(visible(bs[i])&&SETTINGS.indexOf((bs[i].getAttribute('aria-label')||'').trim())>=0)");
        sb.append("return bs[i];}");
        sb.append("return null;");
        sb.append("}");
        sb.append("function exact(e){return SETTINGS.indexOf((e.textContent||'').trim())>=0;}");
        sb.append("function findMenuItem(){");
        sb.append("var i,k,e;");
        sb.append("var items=document.querySelectorAll('[role=\"menuitem\"]');");
        sb.append("for(i=0;i<items.length;i++){");
        sb.append("e=items[i];if(!visible(e))continue;");
        sb.append("if(exact(e))return e;");
        sb.append("var kids=e.querySelectorAll('span,div');");
        sb.append("for(k=0;k<kids.length;k++){if(exact(kids[k]))return e;}");
        sb.append("}");
        sb.append("var els=document.querySelectorAll('[role=\"menu\"] button,"
                + "[role=\"menu\"] span,[role=\"menu\"] div');");
        sb.append("for(i=0;i<els.length;i++){if(visible(els[i])&&exact(els[i]))return els[i];}");
        sb.append("return null;");
        sb.append("}");
        sb.append("function waitFor(fn,ms,then){");
        sb.append("var lim=Date.now()+ms;");
        sb.append("(function poll(){");
        sb.append("var v=null;try{v=fn();}catch(e){}");
        sb.append("if(v){then(v);return;}");
        sb.append("if(Date.now()>=lim){then(null);return;}");
        sb.append("setTimeout(poll,150);");
        sb.append("})();");
        sb.append("}");
        sb.append("esc();");
        sb.append("waitFor(findEntry,5000,function(entry){");
        sb.append("if(!entry){report('');return;}");
        sb.append("clickEl(entry);");
        sb.append("waitFor(findMenuItem,5000,function(item){");
        sb.append("if(!item){esc();report('');return;}");
        sb.append("clickEl(item);");
        sb.append("var lim=Date.now()+9000;");
        sb.append("(function pollDialog(){");
        sb.append("var t='';try{t=dialogText();}catch(e){}");
        sb.append("if(t&&/(\\d+(?:\\.\\d+)?\\s*%\\s*(used|已用|已使用))|(已(?:使)?用\\s*\\d+(?:\\.\\d+)?\\s*%)/.test(t))");
        sb.append("{finish(t);return;}");
        sb.append("if(Date.now()>=lim){finish(t);return;}");
        sb.append("setTimeout(pollDialog,250);");
        sb.append("})();");
        sb.append("});");
        sb.append("});");
        sb.append("}catch(e){");
        sb.append("try{if(window.MuseQuota)window.MuseQuota.onQuotaResult("
                + "JSON.stringify({text:''}));}catch(e2){}");
        sb.append("}");
        sb.append("})();");
        return sb.toString();
    }
}
