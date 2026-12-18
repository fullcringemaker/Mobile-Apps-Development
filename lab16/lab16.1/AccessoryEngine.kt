package com.example.usbcommunicator

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors

class AccessoryEngine(private val mContext: Context, private val mCallback: IUsbCallback) {
    private val usbManager = mContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val componentName = "AccessoryEngine"
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor()
    private var pd: ParcelFileDescriptor? = null
    private var outputStream: FileOutputStream? = null
    private var permissionPending = false
    val isConnected: Boolean get() = pd != null

    private fun readAccessory(session: ParcelFileDescriptor) {
        val input = FileInputStream(session.fileDescriptor)
        val buf = ByteArray(16384)
        try {
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                if (read == 0) continue
                val data = buf.copyOf(read)
                main.post {
                    if (pd === session) mCallback.onDataReceived(data, data.size)
                }
            }
        } catch (exc: IOException) {
            Log.d(componentName, "run:" + exc.message)
        } finally {
            finishSession(session)
        }
    }

    private fun finishSession(session: ParcelFileDescriptor) {
        main.post {
            // A previous reader may finish after the cable has been reconnected.
            if (pd === session) {
                disconnect()
                mCallback.onDeviceDisconnected()
            }
        }
    }

    fun disconnect() {
        permissionPending = false
        val session = pd ?: return
        pd = null
        outputStream = null
        try {
            // Both streams share the file descriptor owned by this session.
            session.close()
        } catch (exc: IOException) {
            Log.d(componentName, "Disconnect: unable to close ParcelFD")
        }
    }

    fun close() {
        disconnect()
        writer.shutdownNow()
    }

    fun write(data: ByteArray) {
        val session = pd ?: return
        val output = outputStream ?: return
        writer.execute {
            try {
                output.write(data)
                Log.d(componentName, "Data written" + data.contentToString())
            } catch (exc: IOException) {
                Log.d(componentName, "Could not write: " + exc.message)
                finishSession(session)
            }
        }
    }

    fun permissionResult() {
        permissionPending = false
    }

    fun maybeConnect() {
        if (isConnected) return
        val accessory = usbManager.accessoryList?.firstOrNull() ?: return
        if (!usbManager.hasPermission(accessory)) {
            if (permissionPending) return
            val pi = PendingIntent.getBroadcast(
                mContext,
                0,
                Intent("com.example.usbcommunicator.USB_PERMISSION").setPackage(mContext.packageName),
                PendingIntent.FLAG_MUTABLE
            )
            permissionPending = true
            usbManager.requestPermission(accessory, pi)
            return
        }
        val session = try {
            usbManager.openAccessory(accessory)
        } catch (exc: SecurityException) {
            Log.e(componentName, "Unable to open accessory!", exc)
            return
        } ?: return
        pd = session
        outputStream = FileOutputStream(session.fileDescriptor)
        mCallback.onConnectionEstablished()
        Thread({ readAccessory(session) }, "Reader Thread").start()
        Log.d(componentName, "Connection established.")
    }
}
