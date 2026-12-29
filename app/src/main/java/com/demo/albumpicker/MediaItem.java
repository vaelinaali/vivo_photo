package com.demo.albumpicker;

import android.net.Uri;

public class MediaItem {
    public final Uri uri;
    public final long id;
    public final String bucketId;
    public final String bucketName;
    public final String displayName;
    public final long dateAdded;
    public final long size;
    public final String volume;
    /** true = 视频，false = 图片 */
    public final boolean isVideo;
    /** 视频时长（毫秒），图片为 0 */
    public final long durationMs;

    public MediaItem(Uri uri, long id, String bucketId, String bucketName,
                     String displayName, long dateAdded, long size, String volume,
                     boolean isVideo, long durationMs) {
        this.uri = uri;
        this.id = id;
        this.bucketId = bucketId;
        this.bucketName = bucketName;
        this.displayName = displayName;
        this.dateAdded = dateAdded;
        this.size = size;
        this.volume = volume;
        this.isVideo = isVideo;
        this.durationMs = durationMs;
    }

    public String key() {
        return uri.toString();
    }
}