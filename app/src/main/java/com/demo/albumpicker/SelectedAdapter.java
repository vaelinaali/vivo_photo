package com.demo.albumpicker;

import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public class SelectedAdapter extends RecyclerView.Adapter<SelectedAdapter.VH> {

    public interface OnItemClick {
        void onClick(int position);
    }

    public final int cellSize;
    private final List<String> uris = new ArrayList<>();
    private final OnItemClick clickListener;

    public SelectedAdapter(int cellSize, OnItemClick clickListener) {
        this.cellSize = cellSize;
        this.clickListener = clickListener;
    }

    public void setUris(List<String> newUris) {
        uris.clear();
        uris.addAll(newUris);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_selected_photo, parent, false);
        v.setLayoutParams(new RecyclerView.LayoutParams(cellSize, cellSize));
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        String uriStr = uris.get(position);
        boolean video = UriTypeCache.isVideo(holder.itemView.getContext(), uriStr);
        holder.photo.setClipToOutline(true);
        ImageLoader.get(holder.itemView.getContext())
                .loadThumbnail(Uri.parse(uriStr), video, cellSize, holder.photo);
        holder.playIcon.setVisibility(video ? View.VISIBLE : View.GONE);
        holder.badge.setText(String.valueOf(position + 1));
        holder.itemView.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION && clickListener != null) {
                clickListener.onClick(pos);
            }
        });
    }

    @Override
    public int getItemCount() {
        return uris.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final ImageView photo;
        final ImageView playIcon;
        final TextView badge;

        VH(@NonNull View itemView) {
            super(itemView);
            photo = itemView.findViewById(R.id.ivPhoto);
            playIcon = itemView.findViewById(R.id.ivPlay);
            badge = itemView.findViewById(R.id.tvBadge);
        }
    }
}