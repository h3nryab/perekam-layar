package com.perekamlayar.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class RecordingsAdapter(
    private val onOpen: (Recording) -> Unit,
    private val onShare: (Recording) -> Unit,
    private val onDelete: (Recording) -> Unit,
) : RecyclerView.Adapter<RecordingsAdapter.VH>() {

    private var items: List<Recording> = emptyList()
    private val thumbCache = LruCache<Long, Bitmap>(40)
    private val executor = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val dateFormat = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.forLanguageTag("id-ID"))

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val thumb: ImageView = view.findViewById(R.id.thumb)
        val name: TextView = view.findViewById(R.id.txtName)
        val info: TextView = view.findViewById(R.id.txtInfo)
        val more: ImageButton = view.findViewById(R.id.btnMore)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submit(list: List<Recording>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_recording, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val r = items[position]
        holder.name.text = r.name
        holder.info.text = listOf(
            formatDuration(r.durationMs),
            formatSize(r.size),
            dateFormat.format(Date(r.dateAddedSec * 1000))
        ).joinToString("  •  ")

        holder.itemView.setOnClickListener { onOpen(r) }
        holder.more.setOnClickListener { v ->
            PopupMenu(v.context, v).apply {
                menu.add(0, 1, 0, R.string.share)
                menu.add(0, 2, 1, R.string.delete)
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> onShare(r)
                        2 -> onDelete(r)
                    }
                    true
                }
                show()
            }
        }

        holder.thumb.tag = r.id
        val cached = thumbCache.get(r.id)
        if (cached != null) {
            holder.thumb.setImageBitmap(cached)
        } else {
            holder.thumb.setImageResource(R.drawable.ic_movie)
            val ctx = holder.itemView.context.applicationContext
            executor.execute {
                val bmp = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ctx.contentResolver.loadThumbnail(r.uri, Size(320, 180), null)
                    } else {
                        @Suppress("DEPRECATION")
                        MediaStore.Video.Thumbnails.getThumbnail(
                            ctx.contentResolver, r.id, MediaStore.Video.Thumbnails.MINI_KIND, null
                        )
                    }
                } catch (e: Exception) {
                    null
                }
                if (bmp != null) {
                    thumbCache.put(r.id, bmp)
                    main.post { if (holder.thumb.tag == r.id) holder.thumb.setImageBitmap(bmp) }
                }
            }
        }
    }
}
