package com.demo.albumpicker;

import android.content.Context;

public final class Ui {
    private Ui() {
    }

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static int screenWidth(Context context) {
        return context.getResources().getDisplayMetrics().widthPixels;
    }

    /** 毫秒转 m:ss，例如 0:07、12:35 */
    public static String formatDuration(long durationMs) {
        long totalSec = Math.max(0, durationMs / 1000);
        long min = totalSec / 60;
        long sec = totalSec % 60;
        return min + ":" + (sec < 10 ? "0" : "") + sec;
    }
}