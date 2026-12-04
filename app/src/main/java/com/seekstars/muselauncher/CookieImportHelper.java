package com.seekstars.muselauncher;

import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;

import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * CK 粘贴登录：把浏览器里 Cookie-Editor 导出的 Cookie 写入指定账号的 WebView Profile，
 * 免去在应用内输账号密码登录。
 *
 * 支持三种导出格式：
 * - Header String：{@code k=v; k=v}（Cookie-Editor 选 Header String 最稳，推荐）；
 *   若粘进来的是单条 Set-Cookie（带 expires/path/domain 等属性段），属性会挂回前一条 Cookie。
 * - JSON 对象：{@code {"k":"v", ...}}
 * - JSON 数组：{@code [{"name":..,"value":..,"domain":..,"path":..,"expirationDate":..,"secure":..,"httpOnly":..}]}
 *
 * 写入路径（最终选择）：直接用 androidx.webkit 的 Profile CookieManager——
 * 项目 webkit 1.12.1 已支持 MULTI_PROFILE，{@code ProfileStore.getOrCreateProfile(name).getCookieManager()}
 * 就是该账号自己的 Cookie 存储，MainActivity 同步 theme Cookie、探测登录态用的也是这条路，
 * 因此不需要先切换到该账号、更不能用全局 CookieManager 单例（那会写进默认 Profile，串号）。
 * Profile API 强制主线程调用，本类所有入口都在主线程执行。
 *
 * 安全约束：解析结果只驻内存，唯一落点是该账号 Profile 的 Cookie 存储；
 * 不写任何明文文件、不打日志（日志里也不出现 Cookie 名以外的内容）。
 */
public final class CookieImportHelper {

    /** muse.ai 的登录会话 Cookie 名（与 MainActivity 的登录态探测标记一致） */
    public static final String SESSION_COOKIE_NAME = "hatch_sess";

    public static final String ERR_EMPTY = "empty";
    public static final String ERR_BAD_FORMAT = "bad_format";
    public static final String ERR_NO_SESSION = "no_session";
    public static final String ERR_PROFILE = "profile";
    public static final String ERR_VERIFY = "verify";

    private static final String DEFAULT_DOMAIN = ".muse.ai";
    private static final int MAX_INPUT_CHARS = 64 * 1024;
    private static final int MAX_COOKIES = 200;
    private static final long IMPORT_TIMEOUT_MS = 6000;

    public static final class ParsedCookie {
        public String name;
        public String value;
        /** 可空：空 = .muse.ai */
        public String domain;
        /** 可空：空 = / */
        public String path;
        /** 可空：空 = 会话 Cookie（无 Expires） */
        public Long expiresEpochSec;
        public boolean secure;
        public boolean httpOnly;
    }

    public static final class ParseResult {
        public final List<ParsedCookie> cookies = new ArrayList<>();
        /** null = 解析成功；否则为 ERR_* 之一 */
        public String error;
    }

    public interface ImportCallback {
        /**
         * @param imported setCookie 被 WebView 接受的条数
         * @param error    null = 成功且已回读确认 hatch_sess 存在；否则为 ERR_* 之一
         */
        void onDone(int imported, String error);
    }

    private CookieImportHelper() {
    }

    /** 与 MainActivity.profileName 保持一致：配置页要用同一命名取到该账号的 Profile */
    static String profileName(long accountId) {
        return "acct_" + accountId;
    }

    // ---------- 解析 ----------

    public static ParseResult parse(String raw) {
        ParseResult result = new ParseResult();
        if (raw == null) {
            result.error = ERR_EMPTY;
            return result;
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            result.error = ERR_EMPTY;
            return result;
        }
        if (text.length() > MAX_INPUT_CHARS) text = text.substring(0, MAX_INPUT_CHARS);
        // 从请求头整段复制时常带 "Cookie:" 前缀，去掉以免被当成一条 Cookie
        if (text.regionMatches(true, 0, "cookie:", 0, 7)) {
            text = text.substring(7).trim();
        }
        LinkedHashMap<String, ParsedCookie> byKey = new LinkedHashMap<>();
        try {
            if (text.startsWith("[")) {
                parseJsonArray(text, byKey);
            } else if (text.startsWith("{")) {
                parseJsonObject(text, byKey);
            } else {
                parseHeaderString(text, byKey);
            }
        } catch (Exception e) {
            result.error = ERR_BAD_FORMAT;
            return result;
        }
        result.cookies.addAll(byKey.values());
        if (result.cookies.isEmpty()) {
            result.error = ERR_BAD_FORMAT;
            return result;
        }
        for (ParsedCookie c : result.cookies) {
            if (SESSION_COOKIE_NAME.equals(c.name)) return result; // 成功
        }
        // 缺 hatch_sess 说明复制的不是 muse.ai 的完整 Cookie，写进去也登录不了，直接报错
        result.cookies.clear();
        result.error = ERR_NO_SESSION;
        return result;
    }

    private static void put(LinkedHashMap<String, ParsedCookie> out, ParsedCookie c) {
        String key = c.name + "|" + (c.domain == null ? "" : c.domain)
                + "|" + (c.path == null ? "" : c.path);
        out.put(key, c); // 同名同域同路径以后到者为准
    }

    private static boolean isValidCookieName(String name) {
        if (name == null || name.isEmpty() || name.length() > 128) return false;
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch <= ' ' || ch == '=' || ch == ';' || ch == ',' || ch == '"') return false;
        }
        return true;
    }

    /** Header String；兼容单条 Set-Cookie（属性段挂回前一条 Cookie，不单独成条） */
    private static void parseHeaderString(String text, LinkedHashMap<String, ParsedCookie> out) {
        ParsedCookie last = null;
        for (String part : text.split(";")) {
            String seg = part.trim();
            if (seg.isEmpty()) continue;
            int eq = seg.indexOf('=');
            String name = eq >= 0 ? seg.substring(0, eq).trim() : seg;
            String value = eq >= 0 ? seg.substring(eq + 1).trim() : "";
            String lower = name.toLowerCase(Locale.US);
            if (eq < 0 && (lower.equals("secure") || lower.equals("httponly"))) {
                if (last != null) {
                    if (lower.equals("secure")) last.secure = true;
                    else last.httpOnly = true;
                }
                continue;
            }
            if (last != null && isAttributeName(lower)) {
                applyAttribute(last, lower, value);
                continue;
            }
            if (eq < 0 || !isValidCookieName(name)) {
                last = null;
                continue;
            }
            if (out.size() >= MAX_COOKIES) break;
            ParsedCookie c = new ParsedCookie();
            c.name = name;
            c.value = value;
            put(out, c);
            last = c;
        }
    }

    private static boolean isAttributeName(String lower) {
        return lower.equals("expires") || lower.equals("path") || lower.equals("domain")
                || lower.equals("max-age") || lower.equals("samesite");
    }

    private static void applyAttribute(ParsedCookie c, String lower, String value) {
        switch (lower) {
            case "expires": {
                Long exp = parseExpires(value);
                if (exp != null) c.expiresEpochSec = exp;
                break;
            }
            case "max-age": {
                if (c.expiresEpochSec == null) {
                    try {
                        long seconds = Long.parseLong(value);
                        c.expiresEpochSec = System.currentTimeMillis() / 1000L + seconds;
                    } catch (Exception ignored) {
                    }
                }
                break;
            }
            case "path":
                if (value.startsWith("/")) c.path = value;
                break;
            case "domain":
                if (!value.isEmpty()) c.domain = value;
                break;
            default:
                break; // samesite 等属性不透传，避免与 WebView 默认策略冲突
        }
    }

    private static void parseJsonObject(String text, LinkedHashMap<String, ParsedCookie> out)
            throws Exception {
        JSONObject obj = new JSONObject(text);
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String name = keys.next();
            if (!isValidCookieName(name)) continue;
            Object v = obj.opt(name);
            if (v == null || v == JSONObject.NULL) continue;
            ParsedCookie c = new ParsedCookie();
            c.name = name;
            c.value = String.valueOf(v);
            put(out, c);
            if (out.size() >= MAX_COOKIES) break;
        }
    }

    private static void parseJsonArray(String text, LinkedHashMap<String, ParsedCookie> out)
            throws Exception {
        JSONArray arr = new JSONArray(text);
        for (int i = 0; i < arr.length() && out.size() < MAX_COOKIES; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String name = o.optString("name", "");
            if (!isValidCookieName(name)) continue;
            ParsedCookie c = new ParsedCookie();
            c.name = name;
            c.value = o.optString("value", "");
            String domain = o.optString("domain", "");
            if (!domain.isEmpty()) c.domain = domain;
            String path = o.optString("path", "");
            if (path.startsWith("/")) c.path = path;
            if (o.has("expirationDate") && !o.isNull("expirationDate")) {
                double exp = o.optDouble("expirationDate", -1);
                if (exp > 0) c.expiresEpochSec = (long) exp;
            }
            c.secure = o.optBoolean("secure", false);
            c.httpOnly = o.optBoolean("httpOnly", false);
            put(out, c);
        }
    }

    // ---------- 写入 Profile ----------

    /**
     * 把解析好的 Cookie 逐条写入该账号 Profile 的 CookieManager，flush 后回读
     * https://muse.ai/ 的 Cookie 头确认 hatch_sess 已在，才算成功。
     * 必须在主线程调用（ProfileStore 约束）。
     */
    public static void importIntoProfile(long accountId, List<ParsedCookie> cookies,
                                         final ImportCallback cb) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            cb.onDone(0, ERR_PROFILE);
            return;
        }
        final CookieManager cm;
        try {
            ProfileStore store = ProfileStore.getInstance();
            Profile profile = store.getProfile(profileName(accountId));
            if (profile == null) {
                // 账号还没打开过、Profile 尚未创建：直接建出来再写，不必先切号打开
                profile = store.getOrCreateProfile(profileName(accountId));
            }
            cm = profile.getCookieManager();
        } catch (Exception e) {
            cb.onDone(0, ERR_PROFILE);
            return;
        }
        cm.setAcceptCookie(true);
        final AtomicBoolean done = new AtomicBoolean(false);
        final AtomicInteger accepted = new AtomicInteger(0);
        final AtomicInteger pending = new AtomicInteger(cookies.size());
        final Runnable finish = () -> {
            if (!done.compareAndSet(false, true)) return;
            try {
                cm.flush();
            } catch (Exception ignored) {
            }
            String all = null;
            try {
                all = cm.getCookie("https://muse.ai/");
            } catch (Exception ignored) {
            }
            boolean sess = all != null && all.contains(SESSION_COOKIE_NAME + "=");
            cb.onDone(accepted.get(), sess ? null : ERR_VERIFY);
        };
        if (cookies.isEmpty()) {
            finish.run();
            return;
        }
        // 个别老 WebView 不回调 setCookie 的 ValueCallback，超时后按已写结果回读确认兜底
        new Handler(Looper.getMainLooper()).postDelayed(finish, IMPORT_TIMEOUT_MS);
        for (final ParsedCookie c : cookies) {
            try {
                cm.setCookie(urlFor(c), buildSetCookieHeader(c), success -> {
                    if (Boolean.TRUE.equals(success)) accepted.incrementAndGet();
                    if (pending.decrementAndGet() == 0) finish.run();
                });
            } catch (Exception e) {
                if (pending.decrementAndGet() == 0) finish.run();
            }
        }
    }

    /** 组 Set-Cookie 头：domain/path/expires/secure/httpOnly 按源数据，缺省域名 .muse.ai、路径 / */
    static String buildSetCookieHeader(ParsedCookie c) {
        StringBuilder sb = new StringBuilder();
        sb.append(c.name).append('=').append(c.value == null ? "" : c.value);
        sb.append("; Domain=").append(c.domain != null && !c.domain.isEmpty()
                ? c.domain : DEFAULT_DOMAIN);
        sb.append("; Path=").append(c.path != null && c.path.startsWith("/") ? c.path : "/");
        if (c.expiresEpochSec != null && c.expiresEpochSec > 0) {
            sb.append("; Expires=").append(formatHttpDate(c.expiresEpochSec));
        }
        // muse.ai 全站 HTTPS：会话 Cookie 即使源数据没标 Secure 也补上，
        // 避免明文请求把会话带出去（与 ThemeCookieHelper 写 theme Cookie 的做法一致）
        if (c.secure || SESSION_COOKIE_NAME.equals(c.name)) sb.append("; Secure");
        if (c.httpOnly) sb.append("; HttpOnly");
        return sb.toString();
    }

    /** setCookie 的 URL 必须与 Cookie 的 Domain 匹配，按每条 Cookie 自己的域名生成 */
    private static String urlFor(ParsedCookie c) {
        String host = "muse.ai";
        if (c.domain != null) {
            String d = c.domain.trim();
            while (d.startsWith(".")) d = d.substring(1);
            if (d.matches("[A-Za-z0-9.-]+") && d.contains(".")) host = d;
        }
        return "https://" + host + "/";
    }

    private static String formatHttpDate(long epochSec) {
        SimpleDateFormat f = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("GMT"));
        return f.format(new Date(epochSec * 1000L));
    }

    private static Long parseExpires(String value) {
        String[] patterns = {
                "EEE, dd MMM yyyy HH:mm:ss 'GMT'",
                "EEE, dd-MMM-yyyy HH:mm:ss 'GMT'",
                "EEE, dd MMM yy HH:mm:ss 'GMT'",
        };
        for (String p : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(p, Locale.US);
                f.setTimeZone(TimeZone.getTimeZone("GMT"));
                f.setLenient(false);
                Date d = f.parse(value);
                if (d != null) return d.getTime() / 1000L;
            } catch (Exception ignored) {
            }
        }
        return null;
    }
}
