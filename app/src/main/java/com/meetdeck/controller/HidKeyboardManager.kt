package com.meetdeck.controller

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executor

@SuppressLint("MissingPermission")
class HidKeyboardManager(
    private val context: Context,
    private val onStateChanged: (status: String, connectedDeviceName: String?, canSendKey: Boolean, logEntry: String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private var hidDevice: BluetoothHidDevice? = null
    private var isRegistered = false
    private var connectedHost: BluetoothDevice? = null

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = proxy as BluetoothHidDevice
                postState(
                    status = "HID_DEVICE proxy connected (ready to register)",
                    connectedDeviceName = connectedHost?.name ?: connectedHost?.address,
                    canSendKey = false,
                    logEntry = "Profile proxy connected."
                )
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                isRegistered = false
                connectedHost = null
                hidDevice = null
                postState(
                    status = "HID_DEVICE proxy disconnected",
                    connectedDeviceName = null,
                    canSendKey = false,
                    logEntry = "Profile proxy disconnected."
                )
            }
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            isRegistered = registered
            if (!registered) {
                connectedHost = null
            } else if (pluggedDevice != null) {
                connectedHost = pluggedDevice
            }
            val hostLabel = connectedHost?.name ?: connectedHost?.address
            val canSend = isRegistered && connectedHost != null
            postState(
                status = if (registered) {
                    if (connectedHost != null) "Registered & Host Connected"
                    else "Registered — Pair/Connect Windows laptop"
                } else {
                    "Unregistered / Registration Failed"
                },
                connectedDeviceName = hostLabel,
                canSendKey = canSend,
                logEntry = "onAppStatusChanged: registered=$registered, plugged=${pluggedDevice?.address}"
            )
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedHost = device
                    postState(
                        status = "Registered & Host Connected",
                        connectedDeviceName = device?.name ?: device?.address,
                        canSendKey = isRegistered,
                        logEntry = "Host connected: ${device?.name ?: "Unknown"} (${device?.address})"
                    )
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    val disconnectedName = device?.name ?: device?.address
                    if (connectedHost?.address == device?.address) {
                        connectedHost = null
                    }
                    postState(
                        status = if (isRegistered) "Registered — Host Disconnected" else "Unregistered",
                        connectedDeviceName = connectedHost?.name ?: connectedHost?.address,
                        canSendKey = false,
                        logEntry = "Host disconnected: ${disconnectedName ?: "Unknown"}"
                    )
                }
                BluetoothProfile.STATE_CONNECTING -> {
                    postState(
                        status = "Connecting to host...",
                        connectedDeviceName = device?.name ?: device?.address,
                        canSendKey = false,
                        logEntry = "Host connecting: ${device?.address}"
                    )
                }
                BluetoothProfile.STATE_DISCONNECTING -> {
                    postState(
                        status = "Disconnecting from host...",
                        connectedDeviceName = device?.name ?: device?.address,
                        canSendKey = false,
                        logEntry = "Host disconnecting: ${device?.address}"
                    )
                }
            }
        }
    }

    fun initialize(): Boolean {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            postState(
                status = "Unsupported: No Bluetooth adapter",
                connectedDeviceName = null,
                canSendKey = false,
                logEntry = "BluetoothAdapter is null."
            )
            return false
        }
        if (!adapter.isEnabled) {
            postState(
                status = "Bluetooth is OFF",
                connectedDeviceName = null,
                canSendKey = false,
                logEntry = "Bluetooth adapter is disabled."
            )
            return false
        }
        val proxyRequested = adapter.getProfileProxy(context, profileListener, BluetoothProfile.HID_DEVICE)
        if (!proxyRequested) {
            postState(
                status = "Failed to request HID_DEVICE profile",
                connectedDeviceName = null,
                canSendKey = false,
                logEntry = "getProfileProxy(HID_DEVICE) returned false."
            )
            return false
        }
        postState(
            status = "Requesting HID_DEVICE profile...",
            connectedDeviceName = null,
            canSendKey = false,
            logEntry = "Requested HID_DEVICE profile proxy."
        )
        return true
    }

    fun registerKeyboard() {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            postState(
                status = "Cannot register: Bluetooth OFF",
                connectedDeviceName = null,
                canSendKey = false,
                logEntry = "Register aborted: Bluetooth disabled."
            )
            return
        }
        val proxy = hidDevice
        if (proxy == null) {
            postState(
                status = "Cannot register: HID proxy unavailable",
                connectedDeviceName = null,
                canSendKey = false,
                logEntry = "Register aborted: hidDevice proxy is null."
            )
            return
        }

        val sdpSettings = BluetoothHidDeviceAppSdpSettings(
            "MeetDeck Keyboard",
            "MeetDeck Android HID Keyboard",
            "MeetDeck",
            BluetoothHidDevice.SUBCLASS1_KEYBOARD,
            KEYBOARD_REPORT_DESCRIPTOR
        )

        val accepted = proxy.registerApp(sdpSettings, null, null, mainExecutor, hidCallback)
        if (!accepted) {
            isRegistered = false
            postState(
                status = "Registration rejected by Bluetooth stack",
                connectedDeviceName = null,
                canSendKey = false,
                logEntry = "registerApp() returned false."
            )
        } else {
            postState(
                status = "Registering HID keyboard descriptor...",
                connectedDeviceName = connectedHost?.name ?: connectedHost?.address,
                canSendKey = false,
                logEntry = "registerApp() accepted; waiting for onAppStatusChanged."
            )
        }
    }

    fun unregisterKeyboard() {
        val proxy = hidDevice
        if (proxy == null) {
            isRegistered = false
            connectedHost = null
            postState(
                status = "Unregistered (proxy null)",
                connectedDeviceName = null,
                canSendKey = false,
                logEntry = "unregisterKeyboard called with null proxy."
            )
            return
        }
        val ok = runCatching { proxy.unregisterApp() }.getOrDefault(false)
        isRegistered = false
        connectedHost = null
        postState(
            status = if (ok) "Unregistered" else "Unregister returned false (cleared local state)",
            connectedDeviceName = null,
            canSendKey = false,
            logEntry = "unregisterApp() result=$ok"
        )
    }

    fun sendTestKeyA(): Boolean {
        val proxy = hidDevice ?: run {
            postState(
                status = "Send failed: HID proxy null",
                connectedDeviceName = null,
                canSendKey = false,
                logEntry = "sendTestKeyA failed: proxy null."
            )
            return false
        }
        val host = connectedHost ?: run {
            postState(
                status = "Send failed: No connected host",
                connectedDeviceName = null,
                canSendKey = false,
                logEntry = "sendTestKeyA failed: connectedHost is null."
            )
            return false
        }

        val pressReport = byteArrayOf(0x00, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00, 0x00)
        val releaseReport = byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)

        val pressSent = proxy.sendReport(host, KEYBOARD_REPORT_ID, pressReport)
        mainHandler.postDelayed({
            val releaseSent = proxy.sendReport(host, KEYBOARD_REPORT_ID, releaseReport)
            postState(
                status = if (pressSent && releaseSent) "Sent key 'a' to host" else "Key report failed",
                connectedDeviceName = host.name ?: host.address,
                canSendKey = isRegistered && connectedHost != null,
                logEntry = "Key 'a' reports: press=$pressSent, release=$releaseSent"
            )
        }, 40L)

        return pressSent
    }

    fun release() {
        runCatching {
            if (isRegistered) {
                hidDevice?.unregisterApp()
            }
        }
        val proxy = hidDevice
        if (proxy != null) {
            runCatching {
                bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy)
            }
        }
        hidDevice = null
        connectedHost = null
        isRegistered = false
    }

    private fun postState(
        status: String,
        connectedDeviceName: String?,
        canSendKey: Boolean,
        logEntry: String
    ) {
        mainHandler.post {
            onStateChanged(status, connectedDeviceName, canSendKey, logEntry)
        }
    }

    companion object {
        private const val KEYBOARD_REPORT_ID = 1

        private val KEYBOARD_REPORT_DESCRIPTOR = byteArrayOf(
            0x05, 0x01,             // Usage Page (Generic Desktop)
            0x09, 0x06,             // Usage (Keyboard)
            0xA1.toByte(), 0x01,    // Collection (Application)
            0x85.toByte(), 0x01,    //   Report ID (1)
            0x05, 0x07,             //   Usage Page (Keyboard/Keypad)
            0x19, 0xE0.toByte(),    //   Usage Minimum (Left Control)
            0x29, 0xE7.toByte(),    //   Usage Maximum (Right GUI)
            0x15, 0x00,             //   Logical Minimum (0)
            0x25, 0x01,             //   Logical Maximum (1)
            0x75, 0x01,             //   Report Size (1)
            0x95.toByte(), 0x08,    //   Report Count (8)
            0x81.toByte(), 0x02,    //   Input (Data, Variable, Absolute) - Modifier byte
            0x95.toByte(), 0x01,    //   Report Count (1)
            0x75, 0x08,             //   Report Size (8)
            0x81.toByte(), 0x01,    //   Input (Constant) - Reserved byte
            0x95.toByte(), 0x05,    //   Report Count (5)
            0x75, 0x01,             //   Report Size (1)
            0x05, 0x08,             //   Usage Page (LEDs)
            0x19, 0x01,             //   Usage Minimum (Num Lock)
            0x29, 0x05,             //   Usage Maximum (Kana)
            0x91.toByte(), 0x02,    //   Output (Data, Variable, Absolute) - LED bits
            0x95.toByte(), 0x01,    //   Report Count (1)
            0x75, 0x03,             //   Report Size (3)
            0x91.toByte(), 0x01,    //   Output (Constant) - LED padding
            0x95.toByte(), 0x06,    //   Report Count (6)
            0x75, 0x08,             //   Report Size (8)
            0x15, 0x00,             //   Logical Minimum (0)
            0x25, 0x65,             //   Logical Maximum (101)
            0x05, 0x07,             //   Usage Page (Keyboard/Keypad)
            0x19, 0x00,             //   Usage Minimum (0)
            0x29, 0x65,             //   Usage Maximum (101)
            0x81.toByte(), 0x00,    //   Input (Data, Array) - 6 key codes
            0xC0.toByte()           // End Collection
        )
    }
}
