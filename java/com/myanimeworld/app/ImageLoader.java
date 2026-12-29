package com.myanimeworld.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Asynchronous image loader with memory LRU + disk cache (cacheDir/img) and downsampling. */
public final class ImageLoader {
    private ImageLoader() {}

    private static LruCache<String, Bitmap> mem;
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, Request> REQUESTS = new HashMap<String, Request>();
    private static File dir;

    private static final class Request {
        final String url;
        final int want;
        final String key;
        final List<ImageView> targets = new ArrayList<ImageView>();

        Request(String url, int want, String key) {
            this.url = url;
            this.want = want;
            this.key = key;
        }
    }

    public static synchronized void init(Context c) {
        if (mem != null) return;
        Context app = c.getApplicationContext();
        dir = new File(app.getCacheDir(), "img");
        if (!dir.exists()) dir.mkdirs();
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024L / 10L);
        mem = new LruCache<String, Bitmap>(Math.max(4096, maxKb)) {
            @Override protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
    }

    public static synchronized void clearMemory() {
        if (mem != null) mem.evictAll();
    }

    private static String absUrl(String path) {
        if (path == null || path.trim().isEmpty()) return null;
        return Html.abs(path);
    }

    /** Load image into ImageView. targetW is the view width in pixels (used for downsampling). */
    public static void load(final ImageView iv, final String path, final int targetW) {
        if (iv == null) return;
        if (mem == null) init(iv.getContext());
        final String url = absUrl(path);
        if (url == null) {
            iv.setImageDrawable(null);
            iv.setTag(null);
            return;
        }
        final int want = Math.max(64, targetW);
        final String key = url + "@" + bucket(want);
        iv.setTag(key);
        Bitmap cached = getCached(key);
        if (cached != null && !cached.isRecycled()) {
            iv.setImageBitmap(cached);
            return;
        }
        iv.setImageDrawable(null);

        final Request request;
        final boolean start;
        synchronized (REQUESTS) {
            Request current = REQUESTS.get(key);
            start = current == null;
            if (current == null) {
                current = new Request(url, want, key);
                REQUESTS.put(key, current);
            }
            request = current;
            if (!request.targets.contains(iv)) request.targets.add(iv);
        }
        if (!start) return;
        POOL.execute(new Runnable() {
            @Override public void run() {
                final Bitmap bmp = fetch(request.url, request.want);
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        List<ImageView> targets;
                        synchronized (REQUESTS) {
                            REQUESTS.remove(request.key);
                            targets = new ArrayList<ImageView>(request.targets);
                            request.targets.clear();
                        }
                        if (bmp == null || bmp.isRecycled()) return;
                        putCached(request.key, bmp);
                        for (ImageView target : targets) {
                            if (request.key.equals(target.getTag())) target.setImageBitmap(bmp);
                        }
                    }
                });
            }
        });
    }

    private static Bitmap getCached(String key) {
        synchronized (ImageLoader.class) {
            return mem == null ? null : mem.get(key);
        }
    }

    private static void putCached(String key, Bitmap bitmap) {
        synchronized (ImageLoader.class) {
            if (mem != null && !bitmap.isRecycled()) mem.put(key, bitmap);
        }
    }

    private static int bucket(int px) {
        int b = 128;
        while (b < px && b < 2048) b *= 2;
        return b;
    }

    private static Bitmap fetch(String url, int want) {
        try {
            File file = new File(dir, Html.md5(url));
            if (file.exists() && file.length() > 0) {
                Bitmap cached = decodeFile(file, want);
                if (cached != null) return cached;
            }
            byte[] bytes = Http.getBytes(url, Http.BASE + "/", 8 * 1024 * 1024);
            if (bytes == null || bytes.length == 0) return null;
            writeAll(file, bytes);
            return decodeBytes(bytes, want);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap decodeFile(File file, int want) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options opts = options(bounds.outWidth, want);
        return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
    }

    private static Bitmap decodeBytes(byte[] bytes, int want) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options(bounds.outWidth, want));
    }

    private static BitmapFactory.Options options(int width, int want) {
        int sample = 1;
        while (sample < 1024 && width / (sample * 2) >= want) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return opts;
    }

    private static void writeAll(File file, byte[] bytes) {
        File tmp = new File(file.getAbsolutePath() + "." + Thread.currentThread().getId() + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            out.write(bytes);
            out.close();
            out = null;
            tmp.renameTo(file);
        } catch (Exception ignored) {
            if (out != null) try { out.close(); } catch (Exception ignored2) {}
        } finally {
            if (tmp.exists() && file.exists()) tmp.delete();
        }
    }
}
