package com.demo.albumpicker;

import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 仿微信相册选择器：
 * - 4 列网格、点击右上角圆圈按顺序编号（最多 9 项，图片+视频合计）；
 * - 点击标题切换相册文件夹（「最近」+ 各 bucket 相册）；
 * - 底部「预览」「完成(N)」；
 * - 只读取当前进程所在空间的 MediaStore，不调用任何系统选择器。
 */
public class PickerActivity extends AppCompatActivity {

    public static final String EXTRA_PRESELECT = "extra_preselect";
    public static final String EXTRA_RESULT_URIS = "extra_result_uris";
    private static final int MAX_SELECT = 9;

    private final List<MediaItem> allItems = new ArrayList<>();
    private final List<Album> albums = new ArrayList<>();
    private final Map<String, MediaItem> itemByUri = new HashMap<>();
    private final Map<String, Integer> positionByUri = new HashMap<>();
    private final LinkedHashMap<String, MediaItem> selected = new LinkedHashMap<>();
    private final ArrayList<String> pendingPreselect = new ArrayList<>();

    /** null 表示「最近」（全部图片） */
    private Album currentAlbum;
    private MediaRepository.LoadResult lastResult;

    private RecyclerView gridView;
    private PhotoAdapter photoAdapter;
    private AlbumAdapter albumAdapter;
    private ProgressBar progress;
    private View emptyView;
    private TextView tvEmpty;
    private TextView tvTitle;
    private TextView tvInfo;
    private TextView tvPreview;
    private TextView tvDone;
    private View albumScrim;
    private View albumPanel;
    private boolean panelOpen = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private int cellSize;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> loadAlbums());

    private final ActivityResultLauncher<Intent> previewLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() != RESULT_OK || result.getData() == null) {
                            return;
                        }
                        ArrayList<String> uris = result.getData()
                                .getStringArrayListExtra(PreviewActivity.EXTRA_URIS);
                        if (uris == null) return;
                        LinkedHashMap<String, MediaItem> rebuilt = new LinkedHashMap<>();
                        for (String u : uris) {
                            MediaItem mi = itemByUri.get(u);
                            if (mi != null && rebuilt.size() < MAX_SELECT) rebuilt.put(u, mi);
                        }
                        selected.clear();
                        selected.putAll(rebuilt);
                        photoAdapter.notifyDataSetChanged();
                        updateBottomBar();
                        updateInfoBar();
                    });

    private final ActivityResultLauncher<Intent> systemPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() != RESULT_OK || result.getData() == null) {
                            return;
                        }
                        Intent data = result.getData();
                        ArrayList<String> picked = new ArrayList<>();
                        if (data.getClipData() != null) {
                            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                                Uri uri = data.getClipData().getItemAt(i).getUri();
                                if (uri != null) picked.add(uri.toString());
                            }
                        } else if (data.getData() != null) {
                            picked.add(data.getData().toString());
                        }
                        if (picked.isEmpty()) return;
                        Intent out = new Intent();
                        out.putStringArrayListExtra(EXTRA_RESULT_URIS, picked);
                        setResult(RESULT_OK, out);
                        finish();
                    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_picker);

        int gridPad = Ui.dp(this, 7);
        cellSize = (Ui.screenWidth(this) - gridPad * 2) / 4;

        ArrayList<String> preselect = getIntent().getStringArrayListExtra(EXTRA_PRESELECT);
        if (preselect != null) pendingPreselect.addAll(preselect);

        gridView = findViewById(R.id.gridView);
        progress = findViewById(R.id.progress);
        emptyView = findViewById(R.id.emptyView);
        tvEmpty = findViewById(R.id.tvEmpty);
        tvTitle = findViewById(R.id.tvTitle);
        tvInfo = findViewById(R.id.tvInfo);
        tvPreview = findViewById(R.id.tvPreview);
        tvDone = findViewById(R.id.tvDone);
        albumScrim = findViewById(R.id.albumScrim);
        albumPanel = findViewById(R.id.albumPanel);
        RecyclerView albumList = findViewById(R.id.albumList);

        photoAdapter = new PhotoAdapter();
        gridView.setLayoutManager(new GridLayoutManager(this, 4));
        gridView.setAdapter(photoAdapter);
        gridView.setHasFixedSize(true);
        gridView.setPadding(gridPad, gridPad, gridPad, gridPad);
        gridView.setClipToPadding(false);

        albumAdapter = new AlbumAdapter();
        albumList.setLayoutManager(new LinearLayoutManager(this));
        albumList.setAdapter(albumAdapter);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.tvCancel).setOnClickListener(v -> finish());
        findViewById(R.id.titleContainer).setOnClickListener(v -> toggleAlbumPanel());
        albumScrim.setOnClickListener(v -> closeAlbumPanel());
        tvInfo.setOnClickListener(v -> showDiagnosticsDialog());

        tvDone.setOnClickListener(v -> {
            if (selected.isEmpty()) return;
            Intent data = new Intent();
            data.putStringArrayListExtra(EXTRA_RESULT_URIS, new ArrayList<>(selected.keySet()));
            setResult(RESULT_OK, data);
            finish();
        });

        tvPreview.setOnClickListener(v -> {
            if (selected.isEmpty()) return;
            Intent intent = new Intent(this, PreviewActivity.class);
            intent.putStringArrayListExtra(PreviewActivity.EXTRA_URIS,
                    new ArrayList<>(selected.keySet()));
            intent.putExtra(PreviewActivity.EXTRA_INDEX, 0);
            intent.putExtra(PreviewActivity.EXTRA_SELECTABLE, true);
            previewLauncher.launch(intent);
        });

        findViewById(R.id.btnEmptyGrant).setOnClickListener(v -> requestPermissionAgain());
        findViewById(R.id.btnEmptySystem).setOnClickListener(v -> launchSystemGallery());
        findViewById(R.id.btnEmptySettings).setOnClickListener(v ->
                PermissionHelper.openAppSettings(this));

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (panelOpen) {
                    closeAlbumPanel();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        updateBottomBar();
        loadAlbums();
    }

    private void loadAlbums() {
        progress.setVisibility(View.VISIBLE);
        emptyView.setVisibility(View.GONE);
        gridView.setVisibility(View.INVISIBLE);
        ioExecutor.execute(() -> {
            MediaRepository.LoadResult res = MediaRepository.load(getApplicationContext());
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                bindResult(res);
            });
        });
    }

    private void bindResult(MediaRepository.LoadResult res) {
        lastResult = res;
        progress.setVisibility(View.GONE);

        allItems.clear();
        allItems.addAll(res.allItems);
        albums.clear();
        albums.addAll(res.albums);

        itemByUri.clear();
        for (MediaItem it : allItems) itemByUri.put(it.key(), it);

        // 当前相册在刷新后按 bucketId + 名称重新匹配
        if (currentAlbum != null) {
            Album match = null;
            for (Album a : albums) {
                if (a.bucketId.equals(currentAlbum.bucketId)
                        && a.name.equals(currentAlbum.name)) {
                    match = a;
                    break;
                }
            }
            currentAlbum = match;
        }

        // 恢复「重新选择」带入的预选
        if (!pendingPreselect.isEmpty()) {
            for (String u : pendingPreselect) {
                MediaItem mi = itemByUri.get(u);
                if (mi != null && !selected.containsKey(u) && selected.size() < MAX_SELECT) {
                    selected.put(u, mi);
                }
            }
            pendingPreselect.clear();
        }

        albumAdapter.setData(albums, allItems);
        showCurrentAlbum();
        updateInfoBar();
        updateBottomBar();
    }

    private void showCurrentAlbum() {
        List<MediaItem> items = currentAlbum == null ? allItems : currentAlbum.items;

        positionByUri.clear();
        for (int i = 0; i < items.size(); i++) {
            positionByUri.put(items.get(i).key(), i);
        }

        photoAdapter.setItems(items);
        tvTitle.setText(currentAlbum == null ? "最近" : currentAlbum.name);

        boolean isEmpty = items.isEmpty();
        gridView.setVisibility(isEmpty ? View.INVISIBLE : View.VISIBLE);
        emptyView.setVisibility(isEmpty ? View.VISIBLE : View.GONE);

        if (isEmpty) {
            int state = PermissionHelper.getState(this);
            if (state == PermissionHelper.STATE_DENIED) {
                tvEmpty.setText("未获得「照片和视频」权限，无法读取当前空间的相册\n点击下方按钮授权后重试");
            } else if (state == PermissionHelper.STATE_PARTIAL) {
                tvEmpty.setText("当前仅能读取你指定的照片和视频，可能不包含想选的\n可点击下方按钮重新选择允许访问的内容");
            } else {
                tvEmpty.setText("当前空间没有读取到图片或视频\n"
                        + "如果内容在 vivo 原子隐私系统内，请先把本应用移入原子隐私系统，再在隐私系统内打开；\n"
                        + "仍看不到时可尝试下方「授权 / 重新选择照片和视频」或调用系统相册");
            }
            findViewById(R.id.btnEmptyGrant).setVisibility(
                    state == PermissionHelper.STATE_FULL ? View.GONE : View.VISIBLE);
            findViewById(R.id.btnEmptySettings).setVisibility(View.VISIBLE);
        }
    }

    private void updateInfoBar() {
        int state = PermissionHelper.getState(this);
        List<MediaItem> items = currentAlbum == null ? allItems : currentAlbum.items;
        int img = 0;
        int vid = 0;
        for (MediaItem it : items) {
            if (it.isVideo) vid++;
            else img++;
        }
        String stateText;
        if (state == PermissionHelper.STATE_FULL) {
            stateText = "全部可见";
        } else if (state == PermissionHelper.STATE_PARTIAL) {
            stateText = "部分可见 · 点此管理";
        } else {
            stateText = "未授权 · 点此授权";
        }
        tvInfo.setText("共 " + items.size() + " 项 · 图 " + img + " · 视频 " + vid + " · " + stateText);
    }

    private void updateBottomBar() {
        boolean has = !selected.isEmpty();
        tvPreview.setEnabled(has);
        tvPreview.setAlpha(has ? 1f : 0.35f);
        tvDone.setEnabled(has);
        tvDone.setText(has ? "完成(" + selected.size() + ")" : "完成");
    }

    private void onPhotoClicked(MediaItem item) {
        String key = item.key();
        if (selected.containsKey(key)) {
            selected.remove(key);
        } else {
            if (selected.size() >= MAX_SELECT) {
                ToastUtil.show(this, "最多只能选择 " + MAX_SELECT + " 个（图片/视频）");
                return;
            }
            selected.put(key, item);
        }
        refreshBadges(key);
        updateBottomBar();
        updateInfoBar();
    }

    /** 只刷新受影响的位置：被点击项 + 当前仍被选中的项（取消靠前项后，后面项的序号会前移） */
    private void refreshBadges(String clickedKey) {
        Set<Integer> positions = new HashSet<>();
        Integer clickedPos = positionByUri.get(clickedKey);
        if (clickedPos != null) positions.add(clickedPos);
        for (String key : selected.keySet()) {
            Integer p = positionByUri.get(key);
            if (p != null) positions.add(p);
        }
        for (int p : positions) {
            photoAdapter.notifyItemChanged(p);
        }
    }

    private int selectedIndex(String key) {
        int i = 0;
        for (String k : selected.keySet()) {
            if (k.equals(key)) return i;
            i++;
        }
        return -1;
    }

    private void requestPermissionAgain() {
        permissionLauncher.launch(PermissionHelper.permissions());
    }

    private void launchSystemGallery() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            systemPickerLauncher.launch(Intent.createChooser(intent, "选择图片或视频"));
        } catch (Throwable t) {
            ToastUtil.show(this, "没有可用的系统相册：" + t.getMessage());
        }
    }

    private void showDiagnosticsDialog() {
        new AlertDialog.Builder(this)
                .setTitle("媒体库诊断")
                .setMessage(buildDiagMessage())
                .setPositiveButton("管理照片访问", (d, w) -> requestPermissionAgain())
                .setNeutralButton("系统设置", (d, w) -> PermissionHelper.openAppSettings(this))
                .setNegativeButton("关闭", null)
                .show();
    }

    private String buildDiagMessage() {
        int state = PermissionHelper.getState(this);
        StringBuilder sb = new StringBuilder();
        int uid = android.os.Process.myUid();
        int userId = uid / 100000;
        sb.append("设备：").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                .append("，Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("运行空间：userId=").append(userId)
                .append(userId == 0 ? "（主用户）" : "（非主用户）")
                .append("，uid=").append(uid).append("\n");
        sb.append("相册权限：").append(PermissionHelper.stateLabel(state)).append("\n");
        if (lastResult != null) {
            sb.append("读取结果：").append(lastResult.allItems.size()).append(" 项（图片 ")
                    .append(lastResult.imageCount).append(" · 视频 ")
                    .append(lastResult.videoCount).append("），")
                    .append(lastResult.albums.size()).append(" 个相册，耗时 ")
                    .append(lastResult.costMs).append(" ms\n");
            for (MediaRepository.VolumeStat vs : lastResult.volumeStats) {
                sb.append("  · ").append(vs.volume).append("：").append(vs.total())
                        .append(" 项（图 ").append(vs.imageCount).append(" · 视频 ")
                        .append(vs.videoCount).append("）");
                if (vs.error != null) sb.append("  [").append(vs.error).append("]");
                sb.append("\n");
            }
        }
        return sb.toString().trim();
    }

    // ---------------- 相册切换面板 ----------------

    private void toggleAlbumPanel() {
        if (panelOpen) closeAlbumPanel();
        else openAlbumPanel();
    }

    private void openAlbumPanel() {
        if (panelOpen) return;
        panelOpen = true;
        albumAdapter.notifyDataSetChanged();
        int panelWidth = Math.min(Ui.dp(this, 300), (int) (Ui.screenWidth(this) * 0.82f));
        albumPanel.getLayoutParams().width = panelWidth;
        albumPanel.setVisibility(View.VISIBLE);
        albumPanel.setTranslationX(-panelWidth);
        albumScrim.setVisibility(View.VISIBLE);
        albumScrim.setAlpha(0f);
        albumPanel.animate().translationX(0f).setDuration(220).start();
        albumScrim.animate().alpha(1f).setDuration(220).start();
    }

    private void closeAlbumPanel() {
        if (!panelOpen) return;
        panelOpen = false;
        int panelWidth = albumPanel.getWidth() > 0
                ? albumPanel.getWidth() : Ui.dp(this, 300);
        albumPanel.animate().translationX(-panelWidth).setDuration(180)
                .withEndAction(() -> albumPanel.setVisibility(View.INVISIBLE)).start();
        albumScrim.animate().alpha(0f).setDuration(180)
                .withEndAction(() -> albumScrim.setVisibility(View.GONE)).start();
    }

    private void onAlbumSelected(int position) {
        if (position == 0) {
            currentAlbum = null;
        } else if (position - 1 < albums.size()) {
            currentAlbum = albums.get(position - 1);
        }
        showCurrentAlbum();
        updateInfoBar();
        closeAlbumPanel();
        gridView.scrollToPosition(0);
    }

    // ---------------- 适配器 ----------------

    private class PhotoAdapter extends RecyclerView.Adapter<PhotoVH> {
        private List<MediaItem> items = new ArrayList<>();

        void setItems(List<MediaItem> newItems) {
            items = newItems;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public PhotoVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_photo, parent, false);
            v.setLayoutParams(new RecyclerView.LayoutParams(cellSize, cellSize));
            View container = v.findViewById(R.id.container);
            container.setClipToOutline(true);
            return new PhotoVH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull PhotoVH holder, int position) {
            MediaItem item = items.get(position);
            ImageLoader.get(holder.itemView.getContext())
                    .loadThumbnail(item.uri, item.isVideo, cellSize, holder.photo);

            if (item.isVideo) {
                holder.videoInfo.setVisibility(View.VISIBLE);
                holder.videoInfo.setText("▶ " + Ui.formatDuration(item.durationMs));
            } else {
                holder.videoInfo.setVisibility(View.GONE);
            }

            int index = selectedIndex(item.key());
            if (index >= 0) {
                holder.badge.setBackgroundResource(R.drawable.bg_badge_selected);
                holder.badge.setText(String.valueOf(index + 1));
                holder.badge.setTextColor(Color.WHITE);
                holder.dim.setVisibility(View.VISIBLE);
            } else {
                holder.badge.setBackgroundResource(R.drawable.bg_badge_unselected);
                holder.badge.setText("");
                holder.dim.setVisibility(View.GONE);
            }

            holder.itemView.setOnClickListener(v -> {
                int pos = holder.getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION || pos >= items.size()) return;
                onPhotoClicked(items.get(pos));
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    private static class PhotoVH extends RecyclerView.ViewHolder {
        final ImageView photo;
        final View dim;
        final TextView badge;
        final TextView videoInfo;

        PhotoVH(@NonNull View itemView) {
            super(itemView);
            photo = itemView.findViewById(R.id.photo);
            dim = itemView.findViewById(R.id.dim);
            badge = itemView.findViewById(R.id.badge);
            videoInfo = itemView.findViewById(R.id.tvVideoInfo);
        }
    }

    private class AlbumAdapter extends RecyclerView.Adapter<AlbumVH> {
        private List<Album> list = new ArrayList<>();
        private List<MediaItem> recentItems = new ArrayList<>();

        void setData(List<Album> albumsData, List<MediaItem> all) {
            list = albumsData;
            recentItems = all;
            notifyDataSetChanged();
        }

        @Override
        public int getItemCount() {
            return 1 + list.size();
        }

        @NonNull
        @Override
        public AlbumVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_album, parent, false);
            return new AlbumVH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull AlbumVH holder, int position) {
            final Album album;
            final boolean isCurrent;
            if (position == 0) {
                album = new Album(null, "最近");
                album.items.addAll(recentItems);
                isCurrent = currentAlbum == null;
            } else {
                album = list.get(position - 1);
                isCurrent = currentAlbum != null
                        && currentAlbum.bucketId.equals(album.bucketId)
                        && currentAlbum.name.equals(album.name);
            }

            holder.name.setText(album.name);
            holder.count.setText(album.items.size() + " 项");
            holder.itemView.setSelected(isCurrent);
            holder.check.setVisibility(isCurrent ? View.VISIBLE : View.GONE);
            holder.cover.setClipToOutline(true);
            if (!album.items.isEmpty()) {
                MediaItem coverItem = album.items.get(0);
                int coverPx = Ui.dp(holder.itemView.getContext(), 56);
                ImageLoader.get(holder.itemView.getContext())
                        .loadThumbnail(coverItem.uri, coverItem.isVideo, coverPx, holder.cover);
                holder.coverVideo.setVisibility(coverItem.isVideo ? View.VISIBLE : View.GONE);
            } else {
                holder.cover.setImageResource(R.drawable.ic_photo_placeholder);
                holder.coverVideo.setVisibility(View.GONE);
            }
            holder.itemView.setOnClickListener(v -> {
                int pos = holder.getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) onAlbumSelected(pos);
            });
        }
    }

    private static class AlbumVH extends RecyclerView.ViewHolder {
        final ImageView cover;
        final TextView name;
        final TextView count;
        final ImageView check;
        final TextView coverVideo;

        AlbumVH(@NonNull View itemView) {
            super(itemView);
            cover = itemView.findViewById(R.id.ivCover);
            name = itemView.findViewById(R.id.tvName);
            count = itemView.findViewById(R.id.tvCount);
            check = itemView.findViewById(R.id.ivCheck);
            coverVideo = itemView.findViewById(R.id.tvCoverVideo);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ioExecutor.shutdownNow();
    }
}