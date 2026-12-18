package com.example.usbcomm4

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import android.widget.LinearLayout
import android.widget.ListView
import com.example.usbcomm4.databinding.PhotoHeaderBinding
import com.example.usbcomm4.databinding.PhotoFooterBinding
import com.example.usbcommunicator.IUsbCallback
import com.example.usbcommunicator.UsbEngine
import java.nio.charset.StandardCharsets

class MainActivity : AppCompatActivity() {
    private lateinit var list: ListView
    private lateinit var header: PhotoHeaderBinding
    private lateinit var footer: PhotoFooterBinding
    private lateinit var gallery: PhotoGallery
    private val mCallback: IUsbCallback = object : IUsbCallback {
        override fun onConnectionEstablished() {
            val tv = header.textView
            tv.text = usbEngine!!.connectionStatus()
            tv.setTextColor(Color.GREEN)
        }

        override fun onDeviceDisconnected() {
            onPhotoChanged(null, null)
            val tv = header.textView
            tv.text = usbEngine!!.connectionStatus()
            tv.setTextColor(Color.RED)
        }

        override fun onPhotoChanged(id: String?, jpeg: ByteArray?) {
            val wasEmpty = gallery.isEmpty
            gallery.update(id, jpeg)
            if (wasEmpty != gallery.isEmpty) updateSpacing()
        }

        override fun onDataReceived(data: ByteArray?, num: Int) {
            val tv = footer.textView2
            if (data == null) {
                Log.d("App", "Received empty data!")
                return
            }
            var text = String(data, 0, num, StandardCharsets.UTF_8)
            Log.d("App", "Received: $text")
            if (text.length > 10) {
                text = text.substring(0, 10) + "..."
            }
            tv.text = text
        }
    }
    private var usbEngine: UsbEngine? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        list = findViewById(R.id.photos)
        header = PhotoHeaderBinding.inflate(layoutInflater, list, false)
        footer = PhotoFooterBinding.inflate(layoutInflater, list, false)
        list.addHeaderView(header.root, null, false)
        list.addFooterView(footer.root, null, false)
        list.itemsCanFocus = true
        gallery = PhotoGallery { id ->
            usbEngine?.write("!$id\n".toByteArray())
        }
        list.adapter = gallery
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateSpacing() }
        usbEngine = UsbEngine(applicationContext, mCallback)
        header.button0.setOnClickListener { usbEngine!!.write("0".toByteArray()) }
        header.button1.setOnClickListener { usbEngine!!.write("1".toByteArray()) }
    }

    private fun updateSpacing() {
        val empty = gallery.isEmpty
        val buttons = header.buttons
        val height = if (empty) (list.height - footer.root.height).coerceAtLeast(0) else 0
        val margin = if (empty) ((list.height - buttons.height) / 2 -
            header.statusCard.bottom - header.statusCard.top).coerceAtLeast(0) else 0
        if (header.root.minimumHeight != height) header.root.minimumHeight = height
        val params = buttons.layoutParams as LinearLayout.LayoutParams
        if (params.topMargin != margin) {
            params.topMargin = margin
            buttons.layoutParams = params
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        usbEngine!!.onNewIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        usbEngine!!.onNewIntent(intent)
    }

    override fun onDestroy() {
        usbEngine?.close()
        gallery.close()
        super.onDestroy()
    }
}
