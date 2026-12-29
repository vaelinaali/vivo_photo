package com.demo.albumpicker;

import java.util.ArrayList;
import java.util.List;

public class Album {
    /** null 表示「最近」（全部图片）这个虚拟相册 */
    public final String bucketId;
    public final String name;
    public final List<MediaItem> items = new ArrayList<>();
    public long latestDate;

    public Album(String bucketId, String name) {
        this.bucketId = bucketId;
        this.name = name;
    }

    public boolean isRecent() {
        return bucketId == null;
    }
}
