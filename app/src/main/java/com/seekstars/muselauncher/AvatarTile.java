package com.seekstars.muselauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.icu.text.BreakIterator;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * 头像磁贴工厂。
 *
 * 文字头像：按实际字形宽度自动缩小字号（Paint.measureText），双字符不再换行/裁切，
 * CJK 与 Emoji 都按真实宽度计算；单行居中。
 * 图片头像：圆角 ImageView，CENTER_CROP 填满磁贴（与文字磁贴同圆角比例）。
 *
 * iOS 同款：文字头像不再是统一蓝底斜体 "m"——每个账号按 id 稳定取一对柔和
 * 渐变色；没设自定义头像时显示账号名的首字（历史默认的 "m" 也按未设置处理）。
 */
final class AvatarTile {

    /** 文本宽度预算（占磁贴边长比例），同时保证纵向不被裁切 */
    static final float WIDTH_BUDGET = 0.82f;
    /** 每账号固定柔和渐变（按账号 id 稳定取色），白字粗体 */
    private static final int[][] AVATAR_GRADIENTS = {
            {0xFF7C8CF8, 0xFFA78BFA},
            {0xFF38BDF8, 0xFF818CF8},
            {0xFF34D399, 0xFF22D3EE},
            {0xFFFBBF24, 0xFFFB7185},
            {0xFFF472B6, 0xFFA78BFA},
            {0xFF60A5FA, 0xFF34D399},
    };

    /** 缓存已算好的自适应字号，避免每次 renderAccounts 重复构建数十个 StaticLayout */
    private static final LruCache<String, Float> FIT_CACHE = new LruCache<>(64);

    private AvatarTile() {
    }

    static void trimMemory() {
        FIT_CACHE.evictAll();
    }

    /** 组合入口：图片头像优先，否则文字磁贴 */
    static View create(Context c, int sizePx, float maxTextSp, Account a) {
        Bitmap bmp = a != null && a.hasImage ? AvatarStore.load(c, a.id) : null;
        if (bmp != null) return image(c, sizePx, bmp);
        return text(c, sizePx, maxTextSp, displayText(a), gradientFor(a));
    }

    /**
     * 显示用头像文字：用户设过自定义头像（文字/Emoji）就用它；没设或还是历史默认
     * 的 "m" 时用账号名的首字，名字也没有才回退 "m"。
     */
    static String displayText(Account a) {
        String custom = a == null ? null : a.avatar;
        if (custom != null && !custom.trim().isEmpty() && !"m".equals(custom.trim())) {
            return normalize(custom);
        }
        String name = a == null ? null : a.name;
        if (name != null && !name.trim().isEmpty()) {
            return limit(name.trim(), 1);
        }
        return "m";
    }

    /** 按账号 id 稳定取渐变色，保证同一账号在各处颜色一致。 */
    static int[] gradientFor(Account a) {
        int idx = 0;
        if (a != null) {
            long h = a.id ^ (a.id >>> 32);
            idx = (int) ((h & 0x7FFFFFFFL) % AVATAR_GRADIENTS.length);
        }
        return AVATAR_GRADIENTS[idx];
    }

    static TextView text(Context c, int sizePx, float maxTextSp, String raw) {
        return text(c, sizePx, maxTextSp, raw, AVATAR_GRADIENTS[0]);
    }

    static TextView text(Context c, int sizePx, float maxTextSp, String raw, int[] colors) {
        TextView t = new TextView(c);
        String s = normalize(raw);
        t.setText(s);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                fitTextSizePx(c, s, maxTextSp, sizePx));
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, colors);
        bg.setCornerRadius(sizePx * 0.275f);
        t.setBackground(bg);
        t.setLayoutParams(new ViewGroup.LayoutParams(sizePx, sizePx));
        return t;
    }

    static ImageView image(Context c, int sizePx, Bitmap bmp) {
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setImageBitmap(bmp);
        // 与 bg_mtile（40dp 圆角 11dp）一致的比例裁圆角，并裁掉透明角
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setCornerRadius(sizePx * 0.275f);
        iv.setBackground(bg);
        iv.setClipToOutline(true);
        iv.setLayoutParams(new ViewGroup.LayoutParams(sizePx, sizePx));
        return iv;
    }

    /** 头像文本归一化：去掉首尾空白，按字形（grapheme）截到 2 个，空则回退 "m" */
    static String normalize(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return "m";
        s = limit(s, 2);
        return s.isEmpty() ? "m" : s;
    }

    /** 按字形截断（surrogate pair / 组合字符不劈半），比按 char 截断安全 */
    static String limit(String s, int max) {
        if (s == null || s.isEmpty()) return "";
        BreakIterator it = BreakIterator.getCharacterInstance();
        it.setText(s);
        int end = it.first();
        for (int i = 0; i < max; i++) {
            int next = it.next();
            if (next == BreakIterator.DONE) break;
            end = next;
        }
        return s.substring(0, end);
    }

    /** 使用最终像素字号测量宽高，包含系统字体缩放及 Emoji 的回退字体行高（二分查找 + 结果缓存）。 */
    private static float fitTextSizePx(Context c, String s, float maxTextSp, int sizePx) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        String cacheKey = s + "|" + sizePx + "|" + maxTextSp + "|" + dm.density + "|" + dm.scaledDensity;
        Float cached = FIT_CACHE.get(cacheKey);
        if (cached != null) return cached;

        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        float maxPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, maxTextSp, dm);
        float budget = sizePx * WIDTH_BUDGET;
        Rect bounds = new Rect();

        float best;
        if (maxPx <= 1f || fits(s, sizePx, maxPx, budget, p, bounds)) {
            best = Math.max(maxPx, 1f);
        } else {
            float lo = 1f;
            float hi = maxPx;
            while (hi - lo > 0.5f) {
                float mid = (lo + hi) * 0.5f;
                if (fits(s, sizePx, mid, budget, p, bounds)) {
                    lo = mid;
                } else {
                    hi = mid;
                }
            }
            best = Math.max(lo, 1f);
        }
        FIT_CACHE.put(cacheKey, best);
        return best;
    }

    private static boolean fits(String s, int sizePx, float px, float budget,
                                TextPaint p, Rect bounds) {
        p.setTextSize(px);
        p.getTextBounds(s, 0, s.length(), bounds);
        if (Math.max(p.measureText(s), bounds.width()) > budget) return false;
        StaticLayout layout = StaticLayout.Builder.obtain(s, 0, s.length(), p,
                        Math.max(1, sizePx))
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .setUseLineSpacingFromFallbacks(true)
                .build();
        return layout.getLineCount() == 1 && layout.getHeight() <= budget;
    }
}
