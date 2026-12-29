package com.demo.albumpicker;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import androidx.annotation.NonNull;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 轻量图片/视频缩略图加载器：
 * - 只通过 ContentResolver + content:// URI 读取，不触碰文件路径；
 * - 缩略图优先走 ContentResolver.loadThumbnail（系统媒体提供方生成，图片和视频都支持），
 *   失败后：图片降级为 openInputStream + ImageDecoder / BitmapFactory，
 *   视频降级为 MediaMetadataRetriever 取帧；
 * - 内存 LruCache + 固定线程池，无第三方图片库依赖。
 */
public final class ImageLoader {

    private static volatile ImageLoader sInstance;

    public static ImageLoader get(Context context) {
        if (sInstance == null) {
            synchronized (ImageLoader.class) {
                if (sInstance == null) {
                    sInstance = new ImageLoader(context.getApplicationContext());
                }
            }
        }
        return sInstance;
    }

    private final Context appContext;
    private final LruCache<String, Bitmap> thumbCache;
    private final LruCache<String, Bitmap> fullCache;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ImageLoader(Context context) {
        this.appContext = context;
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        int thumbKb = Math.max(8 * 1024, maxKb / 8);
        int fullKb = Math.max(8 * 1024, maxKb / 5);
        thumbCache = new LruCache<String, Bitmap>(thumbKb) {
            @Override
            protected int sizeOf(@NonNull String key, @NonNull Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
        fullCache = new LruCache<String, Bitmap>(fullKb) {
            @Override
            protected int sizeOf(@NonNull String key, @NonNull Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
    }

    /** 图片缩略图 */
    public void loadThumbnail(Uri uri, int sizePx, ImageView imageView) {
        loadThumbnail(uri, false, sizePx, imageView);
    }

    /** 图片/视频缩略图，video=true 时失败会走视频取帧 */
    public void loadThumbnail(Uri uri, boolean video, int sizePx, ImageView imageView) {
        load(uri, sizePx, true, video, imageView);
    }

    /** 全尺寸图片 */
    public void loadFull(Uri uri, int sizePx, ImageView imageView) {
        load(uri, sizePx, false, false, imageView);
    }

    private void load(final Uri uri, final int sizePx, final boolean thumbnail,
                      final boolean video, final ImageView imageView) {
        if (uri == null) return;
        final String key = (thumbnail ? "t:" : "f:") + (video ? "v:" : "i:")
                + uri + "@" + sizePx;
        imageView.setTag(R.id.tag_image_key, key);

        final LruCache<String, Bitmap> cache = thumbnail ? thumbCache : fullCache;
        Bitmap cached = cache.get(key);
        if (cached != null && !cached.isRecycled()) {
            imageView.setImageBitmap(cached);
            return;
        }
        imageView.setImageResource(R.drawable.ic_photo_placeholder);

        pool.execute(() -> {
            final Bitmap bitmap = decode(uri, sizePx, thumbnail, video);
            if (bitmap != null) cache.put(key, bitmap);
            mainHandler.post(() -> {
                Object tag = imageView.getTag(R.id.tag_image_key);
                if (key.equals(tag)) {
                    if (bitmap != null) imageView.setImageBitmap(bitmap);
                    else imageView.setImageResource(R.drawable.ic_photo_placeholder);
                }
            });
        });
    }

    private Bitmap decode(Uri uri, int targetPx, boolean thumbnail, boolean video) {
        // 1) 系统缩略图接口：图片和视频都支持，最快
        if (thumbnail && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && (video || "media".equals(uri.getAuthority()))) {
            try {
                Bitmap b = appContext.getContentResolver()
                        .loadThumbnail(uri, new Size(targetPx, targetPx), null);
                if (b != null) return b;
            } catch (Throwable ignored) {
                // 某些隐私空间/定制系统可能不支持，继续走兜底解码
            }
        }

        // 2) 视频：MediaMetadataRetriever 取一帧作为缩略图/封面
        if (video) {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(appContext, uri);
                Bitmap frame = retriever.getFrameAtTime();
                if (frame == null) frame = retriever.getFrameAtTime(0);
                if (frame == null) return null;
                int maxDim = Math.max(frame.getWidth(), frame.getHeight());
                if (maxDim > targetPx * 2) {
                    float scale = (float) targetPx / maxDim;
                    Bitmap scaled = Bitmap.createScaledBitmap(frame,
                            Math.max(1, Math.round(frame.getWidth() * scale)),
                            Math.max(1, Math.round(frame.getHeight() * scale)), true);
                    if (scaled != frame) frame = scaled;
                }
                return frame;
            } catch (Throwable t) {
                return null;
            } finally {
                try {
                    retriever.release();
                } catch (Throwable ignored) {
                }
            }
        }

        // 3) 图片：通过 ContentResolver 打开输入流解码
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ImageDecoder.Source source =
                        ImageDecoder.createSource(appContext.getContentResolver(), uri);
                return ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
                    int maxDim = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                    int sample = 1;
                    while (sample < 16 && maxDim / (sample * 2) >= targetPx) sample *= 2;
                    decoder.setTargetSampleSize(sample);
                });
            } else {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                try (InputStream in = appContext.getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(in, null, bounds);
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
                int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
                int sample = 1;
                while (sample < 16 && maxDim / (sample * 2) >= targetPx) sample *= 2;
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = sample;
                opts.inPreferredConfig = Bitmap.Config.RGB_565;
                try (InputStream in = appContext.getContentResolver().openInputStream(uri)) {
                    return BitmapFactory.decodeStream(in, null, opts);
                }
            }
        } catch (Throwable t) {
            return null;
        }
    }
}