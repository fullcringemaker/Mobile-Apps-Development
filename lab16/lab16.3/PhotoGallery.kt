package com.example.usbcomm4

import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.AbsListView
import java.util.concurrent.Executors

class PhotoGallery(
    private val delete: (String) -> Unit
) : BaseAdapter() {
    private data class Photo(val id: String, val jpeg: ByteArray, val ratio: Float)
    private val photos = mutableListOf<Photo>()
    private val decoder = Executors.newSingleThreadExecutor()

    fun update(id: String?, jpeg: ByteArray?) {
        if (id == null) {
            photos.clear()
        } else if (jpeg == null) {
            photos.removeAll { it.id == id }
        } else {
            if (photos.any { it.id == id }) return
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return
            photos.add(Photo(id, jpeg, bounds.outHeight.toFloat() / bounds.outWidth))
        }
        notifyDataSetChanged()
    }

    override fun getCount() = photos.size
    override fun getItem(position: Int) = photos[position].id
    override fun getItemId(position: Int) = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val cell = convertView ?: LayoutInflater.from(parent.context)
            .inflate(R.layout.photo_item, parent, false)
        val photo = photos[position]
        val remove = cell.findViewById<View>(R.id.remove)
        val width = parent.measuredWidth - cell.paddingLeft - cell.paddingRight
        val height = (width * photo.ratio).toInt().coerceAtLeast(remove.layoutParams.height)
        cell.layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            height + cell.paddingBottom)
        val image = cell.findViewById<ImageView>(R.id.preview)
        if (image.tag != photo.id) {
            image.tag = photo.id
            image.setImageDrawable(null)
            remove.visibility = View.INVISIBLE
            decoder.execute {
                val bitmap = BitmapFactory.decodeByteArray(photo.jpeg, 0, photo.jpeg.size)
                image.post {
                    if (image.tag == photo.id && bitmap != null) {
                        image.setImageBitmap(bitmap)
                        remove.visibility = View.VISIBLE
                    }
                }
            }
        }
        remove.setOnClickListener { delete(photo.id) }
        return cell
    }

    fun close() {
        decoder.shutdownNow()
    }
}
