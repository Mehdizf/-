package com.aquaponics.motortimer

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.UUID

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TARGET_DEVICE_NAME = "MyDevice"
        private val SERVICE_UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private val CHAR_UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private lateinit var tvStatus: TextView
    private lateinit var tvLog: TextView
    private lateinit var etOffHours: EditText
    private lateinit var etRunSeconds: EditText
    private lateinit var btnConnect: Button

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothGatt: BluetoothGatt? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    private var isScanning = false
    private val handler = Handler(Looper.getMainLooper())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms.values.all { it }) {
            startBleScan()
        } else {
            Toast.makeText(this, "مجوز بلوتوث برای اتصال ضروری است", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvLog = findViewById(R.id.tvLog)
        etOffHours = findViewById(R.id.etOffHours)
        etRunSeconds = findViewById(R.id.etRunSeconds)
        btnConnect = findViewById(R.id.btnConnect)

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = btManager.adapter

        btnConnect.setOnClickListener {
            if (bluetoothGatt != null) {
                disconnectBle()
            } else {
                checkPermissionsAndScan()
            }
        }

        findViewById<Button>(R.id.btnSend).setOnClickListener {
            val hours = etOffHours.text.toString().trim()
            val seconds = etRunSeconds.text.toString().trim()
            if (hours.isEmpty() || seconds.isEmpty()) {
                Toast.makeText(this, "هر دو فیلد زمان را وارد کنید", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            sendCommand("SET:$hours:$seconds\n")
        }

        findViewById<Button>(R.id.btnRunNow).setOnClickListener {
            sendCommand("RUN\n")
        }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            sendCommand("STOP\n")
        }
    }

    private fun checkPermissionsAndScan() {
        val requiredPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        val missing = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) {
            startBleScan()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleScan() {
        val scanner = bluetoothAdapter?.bluetoothLeScanner
        if (scanner == null || bluetoothAdapter?.isEnabled != true) {
            Toast.makeText(this, "لطفاً بلوتوث گوشی را روشن کنید", Toast.LENGTH_SHORT).show()
            return
        }

        if (isScanning) return
        isScanning = true
        updateStatus("در حال جستجوی $TARGET_DEVICE_NAME...", Color.parseColor("#F57C00"))

        scanner.startScan(scanCallback)
        handler.postDelayed({
            if (isScanning) {
                scanner.stopScan(scanCallback)
                isScanning = false
                if (bluetoothGatt == null) {
                    updateStatus("دستگاه $TARGET_DEVICE_NAME پیدا نشد", Color.RED)
                }
            }
        }, 10000)
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            if (device.name == TARGET_DEVICE_NAME) {
                bluetoothAdapter?.bluetoothLeScanner?.stopScan(this)
                isScanning = false
                updateStatus("در حال اتصال به $TARGET_DEVICE_NAME...", Color.BLUE)
                bluetoothGatt = device.connectGatt(this@MainActivity, false, gattCallback)
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                runOnUiThread {
                    updateStatus("متصل به $TARGET_DEVICE_NAME", Color.parseColor("#2E7D32"))
                    btnConnect.text = "قطع اتصال"
                }
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                runOnUiThread {
                    updateStatus("وضعیت: قطع", Color.RED)
                    btnConnect.text = "اتصال به $TARGET_DEVICE_NAME"
                }
                bluetoothGatt?.close()
                bluetoothGatt = null
                txCharacteristic = null
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val service = gatt.getService(SERVICE_UUID)
            txCharacteristic = service?.getCharacteristic(CHAR_UUID)
            txCharacteristic?.let { characteristic ->
                gatt.setCharacteristicNotification(characteristic, true)
                val descriptor = characteristic.getDescriptor(CCCD_UUID)
                descriptor?.let {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(it, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        it.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(it)
                    }
                }
                appendLog("سرویس BLE آماده ارسال فرمان است.")
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            val data = characteristic.value?.toString(Charsets.UTF_8) ?: return
            appendLog("<< $data")
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            val data = value.toString(Charsets.UTF_8)
            appendLog("<< $data")
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendCommand(cmd: String) {
        val gatt = bluetoothGatt
        val char = txCharacteristic
        if (gatt == null || char == null) {
            Toast.makeText(this, "ابتدا به ماژول متصل شوید", Toast.LENGTH_SHORT).show()
            return
        }

        val bytes = cmd.toByteArray(Charsets.UTF_8)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(char, bytes, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
        } else {
            @Suppress("DEPRECATION")
            char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            @Suppress("DEPRECATION")
            char.value = bytes
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(char)
        }
        appendLog(">> ${cmd.trim()}")
    }

    @SuppressLint("MissingPermission")
    private fun disconnectBle() {
        bluetoothGatt?.disconnect()
    }

    private fun updateStatus(text: String, color: Int) {
        runOnUiThread {
            tvStatus.text = text
            tvStatus.setTextColor(color)
        }
    }

    private fun appendLog(msg: String) {
        runOnUiThread {
            tvLog.append("${msg.trim()}\n")
        }
    }

    @SuppressLint("MissingPermission")
    override fun onDestroy() {
        super.onDestroy()
        bluetoothGatt?.close()
    }
}
