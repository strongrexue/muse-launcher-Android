package com.seekstars.muselauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.util.AtomicFile;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 每账号自定义聊天背景图的导入、缩放与原子保存（与 AvatarStore 同一套路，独立目录）。
 * 背景保留原始宽高比（不裁方），最长边压到 MAX_DIM，统一存 JPEG 控制体积。
 */
final class BackgroundStore {
    private static final int MAX_INPUT_BYTES = 16 * 1024 * 1024;
    private static final int MAX_DIM = 1920;
    private static final int JPEG_QUALITY = 82;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getAllocationByteCount();
        }
    };

    private BackgroundStore() {
    }

    static File file(Context c, long id) {
        return new File(new File(c.getFilesDir(), "backgrounds"), "bg_" + id + ".jpg");
    }

    static Bitmap load(Context c, long id) {
        File f = file(c, id);
        synchronized (CACHE) {
            Bitmap hit = CACHE.get(f.getAbsolutePath());
            if (hit != null && !hit.isRecycled()) return hit;
        }
        byte[] raw = savedBytes(c, id);
        Bitmap bmp = raw != null ? decodeBytes(raw, MAX_DIM) : null;
        if (bmp != null) {
            synchronized (CACHE) {
                CACHE.put(f.getAbsolutePath(), bmp);
            }
        }
        return bmp;
    }

    static byte[] savedBytes(Context c, long id) {
        try (InputStream in = new AtomicFile(file(c, id)).openRead()) {
            return readAll(in);
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    static void evict(long id) {
        synchronized (CACHE) {
            String suffix = File.separator + "bg_" + id + ".jpg";
            for (String key : CACHE.snapshot().keySet()) {
                if (key.endsWith(suffix)) CACHE.remove(key);
            }
        }
    }

    static void clear(Context c, long id) {
        synchronized (CACHE) {
            CACHE.remove(file(c, id).getAbsolutePath());
        }
        new AtomicFile(file(c, id)).delete();
    }

    /** 系统内存紧张或退到后台时清空位图缓存（磁盘文件保留，下次按需重新解码） */
    static void trimMemory() {
        synchronized (CACHE) {
            CACHE.evictAll();
        }
    }

    /** 只返回标准化 JPEG 草稿（等比缩放、不裁剪），不保存选择器 URI，不需要长期媒体权限。 */
    static byte[] readAndConvert(Context c, Uri uri) {
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            Bitmap bmp = decodeBytes(readAll(in), MAX_DIM);
            if (bmp == null) return null;
            try {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                return bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bytes)
                        ? bytes.toByteArray() : null;
            } finally {
                bmp.recycle();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 失败回滚旧文件；null/损坏的草稿在打开目标文件之前拒绝，写后读回校验防假成功。 */
    static boolean persist(Context c, long id, byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0 || jpeg.length > MAX_INPUT_BYTES) return false;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;
        AtomicFile atomic = new AtomicFile(file(c, id));
        FileOutputStream out = null;
        try {
            out = atomic.startWrite();
            out.write(jpeg);
            atomic.finishWrite(out);
            out = null;
            if (!java.util.Arrays.equals(jpeg, savedBytes(c, id))) return false;
            evict(id);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            if (out != null) atomic.failWrite(out);
        }
    }

    /** 解码并等比缩放（只缩不放），最长边不超过 maxDim；源位图内部回收，调用方负责回收返回值。 */
    private static Bitmap decodeBytes(byte[] raw, int maxDim) {
        if (raw == null || raw.length == 0) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            if ((long) bounds.outWidth * bounds.outHeight > 100_000_000L) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxDim);
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap src = BitmapFactory.decodeByteArray(raw, 0, raw.length, options);
            if (src == null) return null;
            int w = src.getWidth();
            int h = src.getHeight();
            int longest = Math.max(w, h);
            if (longest <= maxDim) return src;
            float scale = (float) maxDim / longest;
            int tw = Math.max(1, Math.round(w * scale));
            int th = Math.max(1, Math.round(h * scale));
            Bitmap out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
            new Canvas(out).drawBitmap(src, new Rect(0, 0, w, h),
                    new Rect(0, 0, tw, th), new Paint(Paint.FILTER_BITMAP_FLAG));
            src.recycle();
            return out;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int sampleSize(int width, int height, int maxDim) {
        int sample = 1;
        while (Math.max(width, height) / sample > maxDim * 2) sample *= 2;
        return sample;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted() || bytes.size() + n > MAX_INPUT_BYTES)
                throw new IOException("背景文件过大或导入已取消");
            bytes.write(buffer, 0, n);
        }
        return bytes.toByteArray();
    }
}
