package com.meetdeck.controller

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.meetdeck.controller.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var hidManager: HidKeyboardManager
    private val logLines = ArrayDeque<String>(25)
    private var pendingBluetoothAction: (() -> Unit)? = null

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            appendLog("Android 12+ Bluetooth permissions granted.")
            val action = pendingBluetoothAction
            pendingBluetoothAction = null
            if (action != null) {
                ensureBluetoothEnabledAndRun(action)
            }
        } else {
            pendingBluetoothAction = null
            binding.statusText.text = "Status: Nearby Devices permission denied"
            appendLog("Permission denied. Enable Nearby Devices in App Info.")
        }
    }

    private val enableBluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            appendLog("Bluetooth enabled by user.")
            val action = pendingBluetoothAction
            pendingBluetoothAction = null
            action?.invoke()
        } else {
            pendingBluetoothAction = null
            appendLog("Bluetooth enable request declined.")
            binding.statusText.text = "Status: Bluetooth required"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        hidManager = HidKeyboardManager(this) { status, connectedDeviceName, canSendKey, logEntry ->
            binding.statusText.text = "Status: $status"
            binding.hostText.text = "Connected Host: ${connectedDeviceName ?: "None"}"
            binding.testKeyButton.isEnabled = canSendKey
            appendLog(logEntry)
        }

        binding.registerButton.setOnClickListener {
            ensureBluetoothAndRun { hidManager.registerKeyboard() }
        }

        binding.unregisterButton.setOnClickListener {
            hidManager.unregisterKeyboard()
        }

        binding.testKeyButton.setOnClickListener {
            hidManager.sendTestKeyA()
        }

        ensureBluetoothAndRun { hidManager.initialize() }
    }

    private fun ensureBluetoothAndRun(onReady: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val required = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )
            val missing = required.filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) {
                pendingBluetoothAction = onReady
                bluetoothPermissionLauncher.launch(missing.toTypedArray())
                return
            }
        }
        ensureBluetoothEnabledAndRun(onReady)
    }

    @SuppressLint("MissingPermission")
    private fun ensureBluetoothEnabledAndRun(onReady: () -> Unit) {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
        if (adapter == null) {
            binding.statusText.text = "Status: Bluetooth unsupported on device"
            appendLog("Device has no BluetoothAdapter.")
            return
        }
        if (!adapter.isEnabled) {
            pendingBluetoothAction = onReady
            val enableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            enableBluetoothLauncher.launch(enableIntent)
            return
        }
        onReady()
    }

    private fun appendLog(line: String) {
        if (logLines.size >= 25) {
            logLines.removeFirst()
        }
        logLines.addLast(line)
        binding.logText.text = "Logs:\n" + logLines.joinToString("\n")
    }

    override fun onDestroy() {
        hidManager.release()
        super.onDestroy()
    }
}
