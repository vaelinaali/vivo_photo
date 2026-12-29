package com.demo.albumpicker;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.MediaStore;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final int MAX_SELECT = 9;

    private RecyclerView rvSelected;
    private TextView tvEmptySelected;
    private TextView tvCount;
    private TextView btnReselect;
    private TextView btnClear;
    private View btnPick;
    private TextView tvDiag;
    private TextView tvDate;
    private TextView tvStatCount;
    private TextView tvStatTitle;
    private TextView tvStatSub;

    private SelectedAdapter selectedAdapter;
    private final ArrayList<String> selectedUris = new ArrayList<>();
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private int diagRequestSeq = 0;
    private boolean openPickerAfterGrant = false;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> {
                        int state = PermissionHelper.getState(this);
                        boolean shouldOpen = openPickerAfterGrant;
                        openPickerAfterGrant = false;
                        if (state == PermissionHelper.STATE_FULL
                                || state == PermissionHelper.STATE_PARTIAL) {
                            if (shouldOpen) {
                                openPicker();
                            } else {
                                refreshDiagnostics();
                            }
                        } else {
                            ToastUtil.show(this,
                                    "未授予相册权限，无法读取图片。可点击「打开本应用权限设置」开启");
                            refreshDiagnostics();
                        }
                    });

    private final ActivityResultLauncher<Intent> pickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() != RESULT_OK || result.getData() == null) {
                            return;
                        }
                        ArrayList<String> uris = result.getData()
                                .getStringArrayListExtra(PickerActivity.EXTRA_RESULT_URIS);
                        if (uris != null) {
                            selectedUris.clear();
                            selectedUris.addAll(uris);
                            renderSelected();
                        }
                    });

    private final ActivityResultLauncher<Intent> previewLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        // 只读预览，不改变已选列表
                    });

    private final ActivityResultLauncher<Intent> systemPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() != RESULT_OK || result.getData() == null) {
                            return;
                        }
                        Intent data = result.getData();
                        ArrayList<String> picked = new ArrayList<>();
                        ClipData clip = data.getClipData();
                        if (clip != null) {
                            for (int i = 0; i < clip.getItemCount(); i++) {
                                Uri uri = clip.getItemAt(i).getUri();
                                if (uri != null) picked.add(uri.toString());
                            }
                        } else if (data.getData() != null) {
                            picked.add(data.getData().toString());
                        }
                        if (picked.isEmpty()) return;

                        int added = 0;
                        boolean hitLimit = false;
                        for (String uri : picked) {
                            if (selectedUris.contains(uri)) continue;
                            if (selectedUris.size() >= MAX_SELECT) {
                                hitLimit = true;
                                break;
                            }
                            selectedUris.add(uri);
                            added++;
                        }
                        renderSelected();
                        String msg = "系统选择器返回 " + picked.size() + " 个，新增 " + added + " 个";
                        if (hitLimit) msg += "（已达上限 " + MAX_SELECT + " 个）";
                        ToastUtil.show(this, msg);
                        refreshDiagnostics();
                    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        rvSelected = findViewById(R.id.rvSelected);
        tvEmptySelected = findViewById(R.id.tvEmptySelected);
        tvCount = findViewById(R.id.tvCount);
        btnReselect = findViewById(R.id.btnReselect);
        btnClear = findViewById(R.id.btnClear);
        btnPick = findViewById(R.id.btnPick);
        tvDiag = findViewById(R.id.tvDiag);
        tvDate = findViewById(R.id.tvDate);
        tvStatCount = findViewById(R.id.tvStatCount);
        tvStatTitle = findViewById(R.id.tvStatTitle);
        tvStatSub = findViewById(R.id.tvStatSub);

        Calendar cal = Calendar.getInstance();
        String[] weeks = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
        tvDate.setText((cal.get(Calendar.MONTH) + 1) + "月" + cal.get(Calendar.DAY_OF_MONTH)
                + "日 " + weeks[cal.get(Calendar.DAY_OF_WEEK) - 1]);

        findViewById(R.id.btnRefreshDiag).setOnClickListener(v -> refreshDiagnostics());
        findViewById(R.id.btnOpenSettings).setOnClickListener(v ->
                PermissionHelper.openAppSettings(this));

        btnPick.setOnClickListener(v -> onPickClicked());
        btnReselect.setOnClickListener(v -> {
            if (!selectedUris.isEmpty()) openPicker();
        });
        btnClear.setOnClickListener(v -> {
            if (!selectedUris.isEmpty()) {
                selectedUris.clear();
                renderSelected();
            }
        });
        findViewById(R.id.btnSystemGallery).setOnClickListener(v -> launchSystemPicker(false));
        findViewById(R.id.btnSystemPhotoPicker).setOnClickListener(v -> launchSystemPicker(true));

        int cell = (Ui.screenWidth(this) - Ui.dp(this, 16 * 2 + 14 * 2)) / 3;
        selectedAdapter = new SelectedAdapter(cell, position -> {
            if (position < 0 || position >= selectedUris.size()) return;
            Intent intent = new Intent(this, PreviewActivity.class);
            intent.putStringArrayListExtra(PreviewActivity.EXTRA_URIS, new ArrayList<>(selectedUris));
            intent.putExtra(PreviewActivity.EXTRA_INDEX, position);
            intent.putExtra(PreviewActivity.EXTRA_SELECTABLE, false);
            previewLauncher.launch(intent);
        });
        rvSelected.setLayoutManager(new GridLayoutManager(this, 3));
        rvSelected.setAdapter(selectedAdapter);

        renderSelected();
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderSelected();
        refreshDiagnostics();
    }

    private void onPickClicked() {
        int state = PermissionHelper.getState(this);
        if (state == PermissionHelper.STATE_FULL || state == PermissionHelper.STATE_PARTIAL) {
            openPicker();
            return;
        }
        openPickerAfterGrant = true;
        permissionLauncher.launch(PermissionHelper.permissions());
    }

    private void openPicker() {
        Intent intent = new Intent(this, PickerActivity.class);
        intent.putStringArrayListExtra(PickerActivity.EXTRA_PRESELECT, new ArrayList<>(selectedUris));
        pickerLauncher.launch(intent);
    }

    private void launchSystemPicker(boolean photoPicker) {
        try {
            if (photoPicker && Build.VERSION.SDK_INT >= 33) {
                // Android 13+ 系统照片选择器（部分厂商在隐私空间内不可用，仅作对比测试）
                Intent intent = new Intent(MediaStore.ACTION_PICK_IMAGES);
                intent.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MAX_SELECT);
                systemPickerLauncher.launch(intent);
            } else {
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                systemPickerLauncher.launch(Intent.createChooser(intent, "选择图片或视频"));
            }
        } catch (Throwable t) {
            ToastUtil.show(this, "当前设备没有可用的系统选择器：" + t.getMessage());
        }
    }

    private void renderSelected() {
        int n = selectedUris.size();
        tvCount.setText(n + " 项");
        boolean empty = n == 0;
        tvEmptySelected.setVisibility(empty ? View.VISIBLE : View.GONE);
        rvSelected.setVisibility(empty ? View.GONE : View.VISIBLE);
        btnReselect.setEnabled(!empty);
        btnReselect.setAlpha(empty ? 0.4f : 1f);
        btnClear.setEnabled(!empty);
        btnClear.setAlpha(empty ? 0.4f : 1f);

        selectedAdapter.setUris(new ArrayList<>(selectedUris));
        if (!empty) {
            int rows = (n + 2) / 3;
            rvSelected.getLayoutParams().height = rows * selectedAdapter.cellSize;
            rvSelected.requestLayout();
        }
    }

    private void refreshDiagnostics() {
        final int seq = ++diagRequestSeq;
        final int state = PermissionHelper.getState(this);
        tvDiag.setText("正在读取媒体库…");
        ioExecutor.execute(() -> {
            MediaRepository.LoadResult res = MediaRepository.load(getApplicationContext());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || seq != diagRequestSeq) return;
                updateStats(res, state);
                tvDiag.setText(buildDiagText(res, state));
            });
        });
    }

    private void updateStats(MediaRepository.LoadResult res, int state) {
        if (state == PermissionHelper.STATE_DENIED) {
            tvStatCount.setText("—");
            tvStatTitle.setText("尚未授权读取相册");
            tvStatSub.setText("点「从相册选取」并在弹窗中允许");
            return;
        }
        tvStatCount.setText(String.valueOf(res.allItems.size()));
        tvStatTitle.setText(res.allItems.size() + " 项可选取");
        tvStatSub.setText(state == PermissionHelper.STATE_PARTIAL
                ? "仅显示你指定的照片/视频"
                : "图片 " + res.imageCount + " · 视频 " + res.videoCount);
    }

    private String buildDiagText(MediaRepository.LoadResult res, int state) {
        StringBuilder sb = new StringBuilder();
        sb.append("设备：").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                .append("，Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");

        int uid = Process.myUid();
        int userId = uid / 100000;
        sb.append("运行空间：userId=").append(userId)
                .append(userId == 0 ? "（主用户）" : "（非主用户，可能是隐私/分身空间）")
                .append("，uid=").append(uid).append("\n");

        sb.append("相册权限：").append(PermissionHelper.stateLabel(state)).append("\n");
        sb.append("读取结果：").append(res.allItems.size()).append(" 项（图片 ")
                .append(res.imageCount).append(" · 视频 ").append(res.videoCount).append("），")
                .append(res.albums.size()).append(" 个相册，耗时 ")
                .append(res.costMs).append(" ms\n");

        sb.append("存储卷：");
        for (int i = 0; i < res.volumeStats.size(); i++) {
            MediaRepository.VolumeStat vs = res.volumeStats.get(i);
            if (i > 0) sb.append("；");
            sb.append(vs.volume).append("=").append(vs.total()).append(" 项（图 ")
                    .append(vs.imageCount).append("·视频 ").append(vs.videoCount).append("）");
            if (vs.error != null) {
                sb.append(" [异常: ").append(vs.error).append("]");
            }
        }
        sb.append("\n说明：若 vivo 原子隐私系统采用独立用户隔离，移到隐私空间后 userId 会大于 0；")
                .append("此时这里显示的数量就是隐私空间媒体库的数量。");
        return sb.toString();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ioExecutor.shutdownNow();
    }
}
