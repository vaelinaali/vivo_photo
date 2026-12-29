package com.demo.albumpicker;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 直接查询当前运行空间自己的 MediaStore（图片 + 视频）：
 * - 在原子隐私系统内运行时，读到的是隐私空间的媒体库；
 * - 只使用 _ID 生成 content:// URI，不读取 _data 文件路径（隐私空间里文件路径通常不可用/被隔离）。
 */
public final class MediaRepository {

    private MediaRepository() {
    }

    public static class VolumeStat {
        public String volume;
        public int imageCount;
        public int videoCount;
        public String error;

        public int total() {
            return imageCount + videoCount;
        }
    }

    public static class LoadResult {
        public final List<MediaItem> allItems = new ArrayList<>();
        public final List<Album> albums = new ArrayList<>();
        public final List<VolumeStat> volumeStats = new ArrayList<>();
        public int imageCount;
        public int videoCount;
        public long costMs;
    }

    private static final String[] IMAGE_PROJECTION = new String[]{
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE
    };

    private static final String[] VIDEO_PROJECTION = new String[]{
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.BUCKET_ID,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION
    };

    public static LoadResult load(Context context) {
        LoadResult result = new LoadResult();
        long start = SystemClock.elapsedRealtime();
        ContentResolver resolver = context.getContentResolver();

        // 枚举全部外部存储卷（主存储、SD 卡；在隐私/分身空间中主卷映射到该空间自己的媒体库）
        List<String> volumes = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                volumes.addAll(MediaStore.getExternalVolumeNames(context));
            } catch (Throwable t) {
                volumes.add(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            }
            volumes.remove(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            volumes.add(0, MediaStore.VOLUME_EXTERNAL_PRIMARY);
        } else {
            volumes.add("external");
        }

        LinkedHashMap<String, MediaItem> dedup = new LinkedHashMap<>();
        for (String volume : volumes) {
            VolumeStat stat = new VolumeStat();
            stat.volume = volume;
            result.volumeStats.add(stat);

            Uri imageCollection = Build.VERSION.SDK_INT >= 29
                    ? MediaStore.Images.Media.getContentUri(volume)
                    : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            queryVolume(resolver, imageCollection, volume, false, stat, dedup);

            Uri videoCollection = Build.VERSION.SDK_INT >= 29
                    ? MediaStore.Video.Media.getContentUri(volume)
                    : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            queryVolume(resolver, videoCollection, volume, true, stat, dedup);
        }

        for (MediaItem it : dedup.values()) {
            if (it.isVideo) result.videoCount++;
            else result.imageCount++;
        }

        result.allItems.addAll(dedup.values());
        Collections.sort(result.allItems, (a, b) -> Long.compare(b.dateAdded, a.dateAdded));

        // 按「存储卷 + 目录」聚合为相册文件夹（同一目录下的图片和视频在同一个相册里）
        LinkedHashMap<String, Album> albumMap = new LinkedHashMap<>();
        for (MediaItem item : result.allItems) {
            String key = item.volume + "/" + item.bucketId + "/" + item.bucketName;
            Album album = albumMap.get(key);
            if (album == null) {
                album = new Album(item.bucketId, item.bucketName);
                albumMap.put(key, album);
            }
            album.items.add(item);
            if (item.dateAdded > album.latestDate) album.latestDate = item.dateAdded;
        }
        result.albums.addAll(albumMap.values());
        Collections.sort(result.albums, (a, b) -> Long.compare(b.latestDate, a.latestDate));
        result.costMs = SystemClock.elapsedRealtime() - start;
        return result;
    }

    private static void queryVolume(ContentResolver resolver, Uri collection, String volume,
                                    boolean video, VolumeStat stat,
                                    LinkedHashMap<String, MediaItem> dedup) {
        String sizeCol = video ? MediaStore.Video.Media.SIZE : MediaStore.Images.Media.SIZE;
        String dateCol = video ? MediaStore.Video.Media.DATE_ADDED : MediaStore.Images.Media.DATE_ADDED;
        String selection = sizeCol + " > 0";
        String sortOrder = dateCol + " DESC";
        String[] projection = video ? VIDEO_PROJECTION : IMAGE_PROJECTION;

        Cursor cursor = null;
        try {
            cursor = resolver.query(collection, projection, selection, null, sortOrder);
            if (cursor == null) {
                // 个别定制系统不支持 selection，退回无条件查询
                cursor = resolver.query(collection, projection, null, null, sortOrder);
            }
            if (cursor == null) {
                appendError(stat, (video ? "视频" : "图片") + " query 返回 null");
                return;
            }
            while (cursor.moveToNext()) {
                long id = cursor.getLong(0);
                String name = cursor.getString(1);
                String bucketId = cursor.getString(2);
                String bucketName = cursor.getString(3);
                long dateAdded = cursor.getLong(4);
                long size = cursor.getLong(5);
                long duration = video ? cursor.getLong(6) : 0;
                if (size <= 0) continue;

                Uri uri = ContentUris.withAppendedId(collection, id);
                String key = uri.toString();
                if (dedup.containsKey(key)) continue;

                String bName = (bucketName == null || bucketName.trim().isEmpty())
                        ? "未命名相册" : bucketName.trim();
                String bId = bucketId == null ? "unknown" : bucketId;
                MediaItem item = new MediaItem(uri, id, bId, bName,
                        name == null ? "" : name, dateAdded, size, volume, video, duration);
                dedup.put(key, item);
                if (video) stat.videoCount++;
                else stat.imageCount++;
            }
        } catch (Throwable t) {
            appendError(stat, (video ? "视频" : "图片") + " " + t.getClass().getSimpleName()
                    + ": " + t.getMessage());
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static void appendError(VolumeStat stat, String error) {
        if (stat.error == null) stat.error = error;
        else stat.error = stat.error + "；" + error;
    }
}