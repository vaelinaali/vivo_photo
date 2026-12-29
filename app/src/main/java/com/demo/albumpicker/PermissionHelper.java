package com.demo.albumpicker;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

/**
 * 相册读取权限封装（图片 + 视频）：
 * - Android 12 及以下：READ_EXTERNAL_STORAGE
 * - Android 13：READ_MEDIA_IMAGES + READ_MEDIA_VIDEO
 * - Android 14+：READ_MEDIA_IMAGES + READ_MEDIA_VIDEO + READ_MEDIA_VISUAL_USER_SELECTED
 *   （支持用户在弹窗里选“仅允许部分照片和视频”）
 */
public final class PermissionHelper {

    public static final int STATE_DENIED = 0;
    public static final int STATE_FULL = 1;
    public static final int STATE_PARTIAL = 2;

    private static final String READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES";
    private static final String READ_MEDIA_VIDEO = "android.permission.READ_MEDIA_VIDEO";
    private static final String READ_MEDIA_VISUAL_USER_SELECTED =
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED";

    private PermissionHelper() {
    }

    public static String[] permissions() {
        if (Build.VERSION.SDK_INT >= 34) {
            return new String[]{READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED};
        }
        if (Build.VERSION.SDK_INT >= 33) {
            return new String[]{READ_MEDIA_IMAGES, READ_MEDIA_VIDEO};
        }
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    public static int getState(Context context) {
        if (Build.VERSION.SDK_INT >= 33) {
            boolean images = granted(context, READ_MEDIA_IMAGES);
            boolean video = granted(context, READ_MEDIA_VIDEO);
            if (images && video) return STATE_FULL;
            boolean visualSelected = Build.VERSION.SDK_INT >= 34
                    && granted(context, READ_MEDIA_VISUAL_USER_SELECTED);
            if (visualSelected || images || video) return STATE_PARTIAL;
            return STATE_DENIED;
        }
        return granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
                ? STATE_FULL : STATE_DENIED;
    }

    public static String stateLabel(int state) {
        if (state == STATE_FULL) return "全部可见（照片和视频）";
        if (state == STATE_PARTIAL) return "部分可见（仅限你指定的照片/视频）";
        return "未授权";
    }

    private static boolean granted(Context context, String permission) {
        return ContextCompat.checkSelfPermission(context, permission)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static void openAppSettings(Activity activity) {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.getPackageName(), null));
            activity.startActivity(intent);
        } catch (Throwable t) {
            ToastUtil.show(activity, "无法打开系统设置：" + t.getMessage());
        }
    }
}