package com.seekstars.muselauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.util.LruCache;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 旁聊原生悬浮状态卡（v1.5.20）：启动器自己的原生 View，挂在 WebView
 * 之上（mainContentArea 顶层，与 DIAG 浮动按钮同层），结构照 muse.ai
 * 主会话页原装卡：56×56 圆形动态头像 + 助手名 + 状态胶囊行。
 *
 * 为什么是原生层：旁聊页平台不渲染原装卡，用户否决了往页面注入复刻卡，
 * 选定启动器原生悬浮。素材仍是原装数据——视频/poster 来自
 * {@link CharmHarvestHelper} 在主会话页的只读采集（{@link CharmHarvestStore}
 * 按账号存储），状态由 {@link ThreadActivityProbe} 的活动信号驱动。
 *
 * 触摸（debug20 修正）：卡片**自身区域**可点击（原装卡可点、页内开
 * 审批面板，悬浮卡要能点）——根 View clickable 并经 setTapCallback
 * 回调宿主（宿主在当前页执行页内触发脚本）；子 View 仍全部不可点击、
 * onInterceptTouchEvent 返回 false。本 View 是 WRAP_CONTENT， bounds
 * 之外根本不属于本 View，事件照常落到 WebView，穿透不变。
 *
 * 层级（debug21）：位置与原装卡对齐（宿主 topMargin 6dp）后靠层级
 * 防遮挡——构造时设 elevation 24dp，且每次 showCard 都 bringToFront，
 * 保证不被 mainContentArea 内其他层盖住。
 *
 * 媒体回退链（宿主按此顺序组装 Model 后传入，本类负责逐级执行）：
 *   1. localPath 本地文件（blob 字节回传落盘；debug20 起含图片——
 *      按扩展名分流：图片走 ImageDecoder（动图 AnimatedImageDrawable
 *      播放，解码失败退 BitmapFactory 静态首帧），视频走 MediaPlayer）；
 *   2. videoUrls 逐个试播（MediaPlayer + TextureView，循环静音，
 *      onError 换下一个；blob: 地址已在宿主侧过滤掉，不会传进来）；
 *   3. posterUrl 远程图（poster/image 同一路，HttpURLConnection 异步
 *      加载 + 内存缓存）；
 *   4. fallbackBitmap（账号本地头像图，宿主从 AvatarStore 取）；
 *   5. 全失败 → 整卡隐藏，不留空壳。
 * 状态不变（mediaKey 相同）不重载媒体，只更新文案。切账号/切页面由
 * 宿主调用 hideCard()/showCard() 重绑；淡入淡出 150ms。
 */
public final class ThreadStatusCardView extends LinearLayout {

    /** 宿主组装的一次展示数据；mediaKey 相同视为同一媒体，不重载 */
    public static final class Model {
        public final String name;
        public final String statusText;
        /** blob 回传落盘的本地媒体文件绝对路径（视频或图片，无则为 null/空） */
        public final String localPath;
        public final List<String> videoUrls;
        public final String posterUrl;
        public final Bitmap fallbackBitmap;
        public final boolean darkMode;

        public Model(String name, String statusText, List<String> videoUrls,
                     String posterUrl, Bitmap fallbackBitmap, boolean darkMode,
                     String localPath) {
            this.name = name == null ? "" : name;
            this.statusText = statusText == null ? "" : statusText;
            this.videoUrls = videoUrls == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(videoUrls));
            this.posterUrl = posterUrl;
            this.fallbackBitmap = fallbackBitmap;
            this.darkMode = darkMode;
            this.localPath = localPath;
        }

        public Model(String name, String statusText, List<String> videoUrls,
                     String posterUrl, Bitmap fallbackBitmap, boolean darkMode) {
            this(name, statusText, videoUrls, posterUrl, fallbackBitmap, darkMode, null);
        }

        String mediaKey() {
            StringBuilder sb = new StringBuilder();
            sb.append(localPath == null ? "" : localPath).append('\n');
            for (String u : videoUrls) sb.append(u).append('\n');
            sb.append('|').append(posterUrl == null ? "" : posterUrl);
            sb.append('|').append(fallbackBitmap == null
                    ? "0" : String.valueOf(System.identityHashCode(fallbackBitmap)));
            return sb.toString();
        }
    }

    private static final int MEDIA_DP = 56;
    private static final long FADE_MS = 150;
    private static final int POSTER_MAX_BYTES = 4 * 1024 * 1024;

    private static final ExecutorService POSTER_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "CharmPoster");
        t.setDaemon(true);
        return t;
    });
    private static final LruCache<String, Bitmap> POSTER_CACHE = new LruCache<String, Bitmap>(2 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private final FrameLayout mediaWrap;
    private final TextureView textureView;
    private final ImageView imageView;
    private final TextView nameText;
    private final TextView statusPill;
    private final GradientDrawable pillBg;

    private Model model;
    private String currentMediaKey;
    private int generation;
    private MediaPlayer player;
    private Surface surface;
    private boolean surfaceReady;
    /** 正在播放的本地动图（gif/webp），换媒体/隐藏时须 stop */
    private AnimatedImageDrawable animated;
    /** 卡片点击回调（宿主注入；null 时点击无动作） */
    private Runnable tapCallback;
    /** 本轮试播序列：localPath（若有）在首，其后 videoUrls */
    private List<String> sources = Collections.emptyList();
    private int tryIndex;
    private boolean stillShown;

    /** 注入卡片点击回调（宿主在回调里对当前页执行页内审批面板触发脚本） */
    public void setTapCallback(Runnable r) {
        this.tapCallback = r;
    }

    public ThreadStatusCardView(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        // 仅自身区域消费触摸：根 View 可点击，子 View 全部不可点击，
        // 触摸在子 View 上冒泡到根 View 触发点击；bounds 之外与本 View 无关
        setClickable(true);
        setFocusable(false);
        setOnClickListener(v -> {
            if (tapCallback != null) tapCallback.run();
        });
        setVisibility(GONE);

        float density = context.getResources().getDisplayMetrics().density;
        // debug21：抬高层级防遮挡（与 showCard 里的 bringToFront 双保险）
        setElevation(24f * density);
        int mediaPx = Math.round(MEDIA_DP * density);

        mediaWrap = new FrameLayout(context);
        mediaWrap.setLayoutParams(new LayoutParams(mediaPx, mediaPx));
        mediaWrap.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        mediaWrap.setClipToOutline(true);
        mediaWrap.setClickable(false);

        textureView = new TextureView(context);
        textureView.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        textureView.setClickable(false);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                surface = new Surface(st);
                surfaceReady = true;
                if (model != null && getVisibility() == VISIBLE && player == null && !stillShown) {
                    tryNextVideo(generation);
                }
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                releasePlayer();
                surfaceReady = false;
                if (surface != null) {
                    surface.release();
                    surface = null;
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {
            }
        });
        mediaWrap.addView(textureView);

        imageView = new ImageView(context);
        imageView.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        imageView.setClickable(false);
        imageView.setVisibility(GONE);
        mediaWrap.addView(imageView);
        addView(mediaWrap);

        nameText = new TextView(context);
        nameText.setTextSize(13);
        nameText.setSingleLine(true);
        nameText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nameText.setMaxWidth(Math.round(220 * density));
        nameText.setClickable(false);
        LayoutParams nameLp = new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        nameLp.topMargin = Math.round(4 * density);
        nameText.setLayoutParams(nameLp);
        addView(nameText);

        pillBg = new GradientDrawable();
        pillBg.setCornerRadius(999f);
        statusPill = new TextView(context);
        statusPill.setTextSize(11);
        statusPill.setSingleLine(true);
        statusPill.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusPill.setMaxWidth(Math.round(260 * density));
        statusPill.setBackground(pillBg);
        int padH = Math.round(8 * density);
        int padV = Math.round(3 * density);
        statusPill.setPadding(padH, padV, padH, padV);
        statusPill.setClickable(false);
        LayoutParams pillLp = new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        pillLp.topMargin = Math.round(3 * density);
        statusPill.setLayoutParams(pillLp);
        addView(statusPill);
    }

    @Override
    public boolean onInterceptTouchEvent(android.view.MotionEvent event) {
        return false; // 不拦截：子 View 不消费时事件自然冒泡到根 View 的点击处理
    }

    /** 展示/刷新卡片：文案每次都更新；媒体仅在 mediaKey 变化时重载 */
    public void showCard(Model m) {
        if (m == null) {
            hideCard();
            return;
        }
        model = m;
        bringToFront(); // debug21：每次展示都回到宿主容器最上层，防被其他层遮挡
        applyTexts(m);
        String key = m.mediaKey();
        if (!key.equals(currentMediaKey)) {
            currentMediaKey = key;
            generation++;
            stillShown = false;
            startVideoChain(generation);
        }
        if (getVisibility() != VISIBLE) {
            setAlpha(0f);
            setVisibility(VISIBLE);
            animate().alpha(1f).setDuration(FADE_MS).start();
        }
    }

    public void hideCard() {
        generation++;
        currentMediaKey = null;
        model = null;
        releasePlayer();
        stopAnimated();
        if (getVisibility() == VISIBLE) {
            final int gen = generation;
            animate().alpha(0f).setDuration(FADE_MS).withEndAction(() -> {
                if (gen == generation) {
                    setVisibility(GONE);
                    setAlpha(1f);
                }
            }).start();
        }
    }

    /** 宿主销毁/页面回收时释放播放器（异步回调靠 generation 失效） */
    public void release() {
        generation++;
        releasePlayer();
        stopAnimated();
        if (surface != null) {
            surface.release();
            surface = null;
        }
        surfaceReady = false;
    }

    private void applyTexts(Model m) {
        nameText.setText(m.name);
        statusPill.setText(m.statusText.isEmpty() ? "" : ("⚡ " + m.statusText));
        if (m.darkMode) {
            nameText.setTextColor(0xFFFFFFFF);
            nameText.setShadowLayer(2f, 0f, 1f, 0x80000000);
            // debug20：胶囊背景提到接近实心——卡下移到任务胶囊下方后压在
            // 消息内容上，半透明会与正文叠印成重影看不清
            pillBg.setColor(0xF22A2D34);
            statusPill.setTextColor(0xFFFFFFFF);
        } else {
            nameText.setTextColor(0xFF20242E);
            nameText.setShadowLayer(2f, 0f, 1f, 0x40FFFFFF);
            pillBg.setColor(0xF2FFFFFF);
            statusPill.setTextColor(0xFF20242E);
        }
    }

    // ---------- 视频链 ----------

    private void startVideoChain(int gen) {
        releasePlayer();
        stopAnimated();
        String lp = model != null ? model.localPath : null;
        if (lp != null && !lp.isEmpty() && CharmBlobAssembler.isImagePath(lp)) {
            sources = Collections.emptyList(); // 防 Surface 就绪回调误入视频链
            tryIndex = 0;
            loadLocalImage(gen, lp); // 本地图片（动图/静态图）走解码路径，不进 MediaPlayer
            return;
        }
        imageView.setVisibility(GONE);
        textureView.setVisibility(VISIBLE);
        List<String> seq = new ArrayList<>();
        if (lp != null && !lp.isEmpty()) {
            seq.add(lp);
        }
        if (model != null) seq.addAll(model.videoUrls);
        sources = seq;
        tryIndex = 0;
        tryNextVideo(gen);
    }

    // ---------- 本地图片（debug20：空闲态动图落盘后的显示路径） ----------

    private void stopAnimated() {
        if (animated != null) {
            try {
                animated.stop();
            } catch (Exception ignored) {
            }
            animated = null;
        }
    }

    /**
     * 本地图片文件解码显示：ImageDecoder 解码（minSdk 29 恒可用）——
     * gif/动态 webp 得到 AnimatedImageDrawable 直接开播；静态图得到
     * BitmapDrawable 照常显示；解码抛错时退 BitmapFactory 静态首帧；
     * 再失败则继续走远程视频链（不带 localPath）。
     */
    private void loadLocalImage(int gen, String path) {
        imageView.setVisibility(GONE);
        textureView.setVisibility(GONE);
        POSTER_EXEC.execute(() -> {
            Drawable decoded = null;
            try {
                decoded = ImageDecoder.decodeDrawable(ImageDecoder.createSource(new File(path)));
            } catch (Exception ignored) {
                decoded = null;
            }
            Bitmap staticBmp = null;
            if (decoded == null) {
                try {
                    staticBmp = BitmapFactory.decodeFile(path);
                } catch (Exception ignored) {
                    staticBmp = null;
                }
            }
            final Drawable d = decoded;
            final Bitmap bmp = staticBmp;
            post(() -> {
                if (gen != generation || model == null) {
                    if (d instanceof AnimatedImageDrawable) {
                        try {
                            ((AnimatedImageDrawable) d).stop();
                        } catch (Exception ignored) {
                        }
                    }
                    return;
                }
                if (d != null) {
                    stillShown = true;
                    imageView.setImageDrawable(d);
                    imageView.setVisibility(VISIBLE);
                    textureView.setVisibility(GONE);
                    if (d instanceof AnimatedImageDrawable) {
                        animated = (AnimatedImageDrawable) d;
                        animated.start();
                    }
                } else if (bmp != null) {
                    applyStill(gen, bmp);
                } else {
                    // 本地图彻底解码失败 → 继续远程视频链
                    sources = model.videoUrls;
                    tryIndex = 0;
                    textureView.setVisibility(VISIBLE);
                    tryNextVideo(gen);
                }
            });
        });
    }

    private void tryNextVideo(int gen) {
        if (gen != generation || model == null) return;
        if (tryIndex >= sources.size()) {
            showStillFallback(gen);
            return;
        }
        if (!surfaceReady || surface == null) return; // 等 onSurfaceTextureAvailable 续上
        String url = sources.get(tryIndex++);
        MediaPlayer mp = new MediaPlayer();
        player = mp;
        try {
            mp.setSurface(surface);
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            mp.setOnPreparedListener(p -> {
                if (gen == generation && p == player) {
                    try {
                        p.start();
                    } catch (Exception ignored) {
                    }
                }
            });
            mp.setOnErrorListener((p, what, extra) -> {
                if (gen == generation) {
                    releasePlayer();
                    tryNextVideo(gen);
                }
                return true;
            });
            mp.setDataSource(url);
            mp.prepareAsync();
        } catch (Exception e) {
            releasePlayer();
            tryNextVideo(gen);
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try {
                player.setOnPreparedListener(null);
                player.setOnErrorListener(null);
                player.stop();
            } catch (Exception ignored) {
            }
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
    }

    // ---------- 静帧回退（poster → 本地头像 → 隐藏） ----------

    private void showStillFallback(int gen) {
        if (gen != generation || model == null) return;
        releasePlayer();
        String poster = model.posterUrl;
        if (poster != null && !poster.isEmpty()) {
            Bitmap hit = POSTER_CACHE.get(poster);
            if (hit != null && !hit.isRecycled()) {
                applyStill(gen, hit);
                return;
            }
            POSTER_EXEC.execute(() -> {
                Bitmap bmp = fetchPoster(poster);
                if (bmp != null) POSTER_CACHE.put(poster, bmp);
                post(() -> {
                    if (gen != generation) return;
                    if (bmp != null) applyStill(gen, bmp);
                    else applyLocalFallback(gen);
                });
            });
            return;
        }
        applyLocalFallback(gen);
    }

    private void applyStill(int gen, Bitmap bmp) {
        if (gen != generation || bmp == null) return;
        stopAnimated();
        stillShown = true;
        imageView.setImageBitmap(bmp);
        imageView.setVisibility(VISIBLE);
        textureView.setVisibility(GONE);
    }

    private void applyLocalFallback(int gen) {
        if (gen != generation || model == null) return;
        Bitmap local = model.fallbackBitmap;
        if (local != null && !local.isRecycled()) {
            applyStill(gen, local);
        } else {
            hideCard(); // 全链失败：不留空壳
        }
    }

    private static Bitmap fetchPoster(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MuseLauncher");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (bytes.size() + n > POSTER_MAX_BYTES) return null;
                    bytes.write(buf, 0, n);
                }
            }
            byte[] raw = bytes.toByteArray();
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 256) sample *= 2;
            opts.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
