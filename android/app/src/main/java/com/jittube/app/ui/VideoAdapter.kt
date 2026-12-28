package com.jittube.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.transform.CircleCropTransformation
import com.jittube.app.data.Formatters
import com.jittube.app.data.VideoCard
import com.jittube.app.databinding.ItemRelatedBinding
import com.jittube.app.databinding.ItemVideoBinding

class VideoAdapter(
    private val compact: Boolean = false,
    private val onClick: (VideoCard) -> Unit
) : ListAdapter<VideoCard, RecyclerView.ViewHolder>(DiffCallback) {

    object DiffCallback : DiffUtil.ItemCallback<VideoCard>() {
        override fun areItemsTheSame(oldItem: VideoCard, newItem: VideoCard): Boolean =
            oldItem.url == newItem.url

        override fun areContentsTheSame(oldItem: VideoCard, newItem: VideoCard): Boolean =
            oldItem == newItem
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (compact) {
            CompactVH(ItemRelatedBinding.inflate(inflater, parent, false))
        } else {
            FullVH(ItemVideoBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = getItem(position)
        if (holder is FullVH) holder.bind(item)
        if (holder is CompactVH) holder.bind(item)
    }

    inner class FullVH(private val b: ItemVideoBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: VideoCard) {
            b.title.text = item.title
            b.subtitle.text = Formatters.videoSubtitle(item.uploader, item.views, item.publishedText, item.isLive)
            val dur = if (item.isLive) "LIVE" else Formatters.duration(item.durationSec)
            b.durationBadge.text = dur
            b.durationBadge.visibility = if (dur.isNotBlank()) View.VISIBLE else View.GONE
            if (item.thumbnailUrl.isNotBlank()) {
                b.thumb.load(item.thumbnailUrl) {
                    crossfade(120)
                    memoryCacheKey(item.thumbnailUrl)
                }
            } else {
                b.thumb.setImageDrawable(null)
            }
            if (item.avatarUrl.isNotBlank()) {
                b.avatar.load(item.avatarUrl) {
                    crossfade(120)
                    transformations(CircleCropTransformation())
                }
            } else {
                b.avatar.setImageDrawable(null)
            }
            b.root.setOnClickListener { onClick(item) }
        }
    }

    inner class CompactVH(private val b: ItemRelatedBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: VideoCard) {
            b.relTitle.text = item.title
            b.relSub.text = Formatters.videoSubtitle(item.uploader, item.views, item.publishedText, item.isLive)
            val dur = if (item.isLive) "LIVE" else Formatters.duration(item.durationSec)
            b.relDuration.text = dur
            b.relDuration.visibility = if (dur.isNotBlank()) View.VISIBLE else View.GONE
            if (item.thumbnailUrl.isNotBlank()) {
                b.relThumb.load(item.thumbnailUrl) {
                    crossfade(120)
                    memoryCacheKey(item.thumbnailUrl)
                }
            } else {
                b.relThumb.setImageDrawable(null)
            }
            b.root.setOnClickListener { onClick(item) }
        }
    }
}
