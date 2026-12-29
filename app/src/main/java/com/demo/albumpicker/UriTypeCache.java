package com.demo.albumpicker;

import android.content.Context;
import android.net.Uri;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 通过 ContentResolver.getType 判断已选 URI 是图片还是视频（兼容系统选择器返回的 URI），带缓存 */
public final class UriTypeCache {

    private static final Map<String, Boolean> CACHE = new ConcurrentHashMap<>();

    private UriTypeCache() {
    }

    public static boolean isVideo(Context context, String uriString) {
        if (uriString == null) return false;
        Boolean cached = CACHE.get(uriString);
        if (cached != null) return cached;
        boolean video = false;
        try {
            String type = context.getContentResolver().getType(Uri.parse(uriString));
            video = type != null && type.startsWith("video/");
        } catch (Throwable ignored) {
        }
        CACHE.put(uriString, video);
        return video;
    }
}