package com.demo.albumpicker;

import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.util.ArrayList;

/**
 * 全屏预览（图片 + 视频）：
 * - 图片页继续用 ImageView 展示；
 * - 视频页显示封面 + 播放按钮，点击后由 VideoView 播放，带系统 MediaController 进度条；
 *   离开当前页 / 退出页面时自动停止播放；
 * - 从选择器进入（EXTRA_SELECTABLE=true）时可取消选择并把结果回传给 PickerActivity；
 * - 从首页已选网格进入时为只读查看。
 */
public class PreviewActivity extends AppCompatActivity {

    public static final String EXTRA_URIS = "extra_uris";
    public static final String EXTRA_INDEX = "extra_index";
    public static final String EXTRA_SELECTABLE = "extra_selectable";

    private final ArrayList<String> uris = new ArrayList<>();
    private boolean selectable;
    private int current = 0;
    private ViewPager2 viewPager;
    private TextView tvIndex;
    private TextView tvToggle;
    private PageAdapter adapter;
    private int targetPx;
    private VideoVH playingHolder;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_preview);

        ArrayList<String> incoming = getIntent().getStringArrayListExtra(EXTRA_URIS);
        if (incoming != null) uris.addAll(incoming);
        int index = getIntent().getIntExtra(EXTRA_INDEX, 0);
        current = Math.max(0, Math.min(index, Math.max(0, uris.size() - 1)));
        selectable = getIntent().getBooleanExtra(EXTRA_SELECTABLE, false);

        targetPx = Math.max(Ui.screenWidth(this),
                getResources().getDisplayMetrics().heightPixels);

        viewPager = findViewById(R.id.viewPager);
        tvIndex = findViewById(R.id.tvIndex);
        tvToggle = findViewById(R.id.tvToggle);
        findViewById(R.id.btnBack).setOnClickListener(v -> handleBack());

        adapter = new PageAdapter();
        viewPager.setAdapter(adapter);
        viewPager.setCurrentItem(current, false);
        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                current = position;
                // 翻页时停止上一页的视频播放
                if (playingHolder != null) restorePlaybackUi(playingHolder);
                updateHeader();
            }
        });

        tvToggle.setVisibility(selectable ? View.VISIBLE : View.GONE);
        tvToggle.setOnClickListener(v -> {
            if (uris.isEmpty()) return;
            if (uris.size() <= 1) {
                uris.clear();
                sendResultAndFinish();
                return;
            }
            if (playingHolder != null) restorePlaybackUi(playingHolder);
            uris.remove(current);
            if (current >= uris.size()) current = uris.size() - 1;
            adapter.notifyDataSetChanged();
            viewPager.setCurrentItem(current, false);
            updateHeader();
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBack();
            }
        });

        updateHeader();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (playingHolder != null) restorePlaybackUi(playingHolder);
    }

    private void handleBack() {
        if (playingHolder != null) restorePlaybackUi(playingHolder);
        if (selectable) sendResultAndFinish();
        else finish();
    }

    private void sendResultAndFinish() {
        Intent data = new Intent();
        data.putStringArrayListExtra(EXTRA_URIS, new ArrayList<>(uris));
        setResult(RESULT_OK, data);
        finish();
    }

    private void updateHeader() {
        int total = Math.max(1, uris.size());
        tvIndex.setText((Math.min(current, total - 1) + 1) + "/" + total);
        if (selectable) tvToggle.setText(uris.size() <= 1 ? "取消选择并返回" : "取消选择");
    }

    // ---------------- 视频播放控制 ----------------

    private void startPlayback(VideoVH vh, Uri uri) {
        if (playingHolder != null && playingHolder != vh) restorePlaybackUi(playingHolder);
        playingHolder = vh;
        vh.poster.setVisibility(View.INVISIBLE);
        vh.play.setVisibility(View.GONE);

        MediaController controller = new MediaController(this);
        controller.setAnchorView(vh.videoView);
        vh.controller = controller;
        vh.videoView.setMediaController(controller);
        vh.videoView.setOnPreparedListener(mp -> {
            if (playingHolder != vh) return;
            mp.setLooping(false);
            vh.videoView.start();
            if (vh.controller != null) vh.controller.show(3000);
        });
        vh.videoView.setOnCompletionListener(mp -> restorePlaybackUi(vh));
        vh.videoView.setOnErrorListener((mp, what, extra) -> {
            ToastUtil.show(PreviewActivity.this, "无法播放该视频");
            restorePlaybackUi(vh);
            return true;
        });
        try {
            vh.videoView.setVideoURI(uri);
        } catch (Throwable t) {
            ToastUtil.show(this, "无法播放该视频：" + t.getMessage());
            restorePlaybackUi(vh);
        }
    }

    /** 停止播放并恢复封面 + 播放按钮 */
    private void restorePlaybackUi(VideoVH vh) {
        if (vh == null) return;
        if (playingHolder == vh) playingHolder = null;
        try {
            vh.videoView.stopPlayback();
        } catch (Throwable ignored) {
        }
        vh.controller = null;
        vh.poster.setVisibility(View.VISIBLE);
        vh.play.setVisibility(View.VISIBLE);
    }

    // ---------------- 适配器 ----------------

    private class PageAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private static final int TYPE_IMAGE = 0;
        private static final int TYPE_VIDEO = 1;

        @Override
        public int getItemViewType(int position) {
            return UriTypeCache.isVideo(PreviewActivity.this, uris.get(position))
                    ? TYPE_VIDEO : TYPE_IMAGE;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == TYPE_VIDEO) {
                View v = inflater.inflate(R.layout.item_preview_video, parent, false);
                return new VideoVH(v);
            }
            ImageView iv = new ImageView(parent.getContext());
            iv.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackgroundColor(Color.BLACK);
            return new ImageVH(iv);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (position < 0 || position >= uris.size()) return;
            String uriStr = uris.get(position);
            if (holder instanceof VideoVH) {
                bindVideo((VideoVH) holder, uriStr);
            } else {
                ImageLoader.get(holder.itemView.getContext())
                        .loadFull(Uri.parse(uriStr), targetPx, (ImageView) holder.itemView);
            }
        }

        private void bindVideo(VideoVH vh, String uriStr) {
            restorePlaybackUi(vh);
            Uri uri = Uri.parse(uriStr);
            ImageLoader.get(PreviewActivity.this)
                    .loadThumbnail(uri, true, targetPx, vh.poster);
            vh.poster.setVisibility(View.VISIBLE);
            vh.play.setVisibility(View.VISIBLE);
            View.OnClickListener click = v -> startPlayback(vh, uri);
            vh.play.setOnClickListener(click);
            vh.poster.setOnClickListener(click);
        }

        @Override
        public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
            super.onViewRecycled(holder);
            if (holder instanceof VideoVH) restorePlaybackUi((VideoVH) holder);
        }

        @Override
        public int getItemCount() {
            return uris.size();
        }
    }

    private static class ImageVH extends RecyclerView.ViewHolder {
        ImageVH(@NonNull View itemView) {
            super(itemView);
        }
    }

    private static class VideoVH extends RecyclerView.ViewHolder {
        final VideoView videoView;
        final ImageView poster;
        final ImageView play;
        MediaController controller;

        VideoVH(@NonNull View itemView) {
            super(itemView);
            videoView = itemView.findViewById(R.id.videoView);
            poster = itemView.findViewById(R.id.ivPoster);
            play = itemView.findViewById(R.id.ivPlay);
        }
    }
}