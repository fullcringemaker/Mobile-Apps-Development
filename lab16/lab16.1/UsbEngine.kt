package com.example.usbcommunicator

import androidx.core.content.ContextCompat
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.util.Log
import android.widget.Toast

class UsbEngine(
    private val context: Context,
    private val callback: IUsbCallback
) {
    private val componentName = "UsbEngine"
    private val serialEngine = SerialEngine(context, callback)
    private val accessoryEngine = AccessoryEngine(context, callback)
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_ACCESSORY_DETACHED -> {
                    Log.d(componentName, "Accessory detached.")
                    accessoryEngine.disconnect()
                    callback.onDeviceDisconnected()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> if (serialEngine.isConnected) {
                    Log.d(componentName, "Device detached.")
                    serialEngine.disconnect()
                    callback.onDeviceDisconnected()
                }
                "com.example.usbcommunicator.USB_PERMISSION" -> {
                    accessoryEngine.permissionResult()
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        Log.d(componentName, "USB Permission granted! Let's try to connect.")
                        onNewIntent(intent)
                    } else {
                        Log.d(componentName, "Permission denied!")
                        Toast.makeText(
                            context,
                            "Permission denied! Please give permission!",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction("com.example.usbcommunicator.USB_PERMISSION")
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun close() {
        context.unregisterReceiver(receiver)
        accessoryEngine.close()
        if (serialEngine.isConnected) serialEngine.disconnect()
    }

    fun onNewIntent(intent: Intent?) {
        Log.d(componentName, "Processing intent...")
        serialEngine.maybeConnect()
        accessoryEngine.maybeConnect()
    }

    val isConnected: Boolean
        get() = serialEngine.isConnected || accessoryEngine.isConnected

    fun write(data: ByteArray) {
        if (serialEngine.isConnected) {
            serialEngine.write(data)
        } else if (accessoryEngine.isConnected) {
            accessoryEngine.write(data)
        } else {
            Log.d(componentName, "Unable to write: not connected!")
            Toast.makeText(context, "Not connected!", Toast.LENGTH_SHORT).show()
        }
    }

    fun connectionStatus(): String {
        return if (serialEngine.isConnected) {
            "Connected to Serial"
        } else if (accessoryEngine.isConnected) {
            "Connected to Accessory"
        } else {
            "Disconnected"
        }
    }
}