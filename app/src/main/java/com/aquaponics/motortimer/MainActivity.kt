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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TARGET_DEVICE_NAME = "MyDevice"
        private const val PREFS_NAME = "AquaponicsTimerPrefs"
        private val SERVICE_UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private val CHAR_UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private lateinit var tvStatus: TextView
    private lateinit var tvMotorState: TextView
    private lateinit var tvLog: TextView
    private lateinit var tvSaveConfirm: TextView
    private lateinit var cardSaveConfirm: MaterialCardView
    private lateinit var btnConnect: MaterialButton

    private lateinit var switchTestMode: MaterialSwitch
    private lateinit var layoutNormalOff: LinearLayout
    private lateinit var layoutTestOff: LinearLayout
    private lateinit var etOffHours: TextInputEditText
    private lateinit var tvTestOffSeconds: TextView
    private lateinit var etRunSeconds: TextInputEditText

    private lateinit var rotarySpeedKnob: RotaryKnobView
    private lateinit var tvSpeedLabel: TextView

    private var testOffSeconds: Int = 10
    private var lastSentSummary: String = ""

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
        tvMotorState = findViewById(R.id.tvMotorState)
        tvLog = findViewById(R.id.tvLog)
        tvSaveConfirm = findViewById(R.id.tvSaveConfirm)
        cardSaveConfirm = findViewById(R.id.cardSaveConfirm)
        btnConnect = findViewById(R.id.btnConnect)

        switchTestMode = findViewById(R.id.switchTestMode)
        layoutNormalOff = findViewById(R.id.layoutNormalOff)
        layoutTestOff = findViewById(R.id.layoutTestOff)
        etOffHours = findViewById(R.id.etOffHours)
        tvTestOffSeconds = findViewById(R.id.tvTestOffSeconds)
        etRunSeconds = findViewById(R.id.etRunSeconds)

        rotarySpeedKnob = findViewById(R.id.rotarySpeedKnob)
        tvSpeedLabel = findViewById(R.id.tvSpeedLabel)

        loadSavedSettings()

        rotarySpeedKnob.onProgressChanged = { pct ->
            updateSpeedLabel(pct)
        }

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = btManager.adapter

        switchTestMode.setOnCheckedChangeListener { _, isChecked ->
            updateModeVisibility(isChecked)
        }

        findViewById<MaterialButton>(R.id.btnMinus5).setOnClickListener {
            testOffSeconds = if (testOffSeconds > 5) testOffSeconds - 5 else 0
            updateTestSecondsLabel()
        }

        findViewById<MaterialButton>(R.id.btnPlus5).setOnClickListener {
            testOffSeconds += 5
            updateTestSecondsLabel()
        }

        btnConnect.setOnClickListener {
            if (bluetoothGatt != null) {
                disconnectBle()
            } else {
                checkPermissionsAndScan()
            }
        }

        findViewById<MaterialButton>(R.id.btnSend).setOnClickListener {
            val runSecStr = etRunSeconds.text?.toString()?.trim() ?: ""
            val runSec = runSecStr.toIntOrNull()
            if (runSec == null || runSec <= 0) {
                Toast.makeText(this, "زمان کارکرد موتور را به ثانیه وارد کنید", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val isTest = switchTestMode.isChecked
            val speedPct = rotarySpeedKnob.progress
            val pwmVal = ((speedPct / 100f) * 255f).roundToInt().coerceIn(0, 255)

            val hoursToSend: String
            val summaryText: String

            if (isTest) {
                val equivHours = testOffSeconds / 3600.0
                hoursToSend = String.format(Locale.US, "%.6f", equivHours)
                summaryText = "حالت آزمون: $testOffSeconds ثانیه خاموشی / $runSec ثانیه کارکرد / سرعت $speedPct%"
            } else {
                val offHoursStr = etOffHours.text?.toString()?.trim() ?: ""
                val offHoursVal = offHoursStr.toDoubleOrNull()
                if (offHoursVal == null || offHoursVal < 0) {
                    Toast.makeText(this, "زمان خاموشی را به ساعت وارد کنید", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                hoursToSend = offHoursStr
                summaryText = "حالت عادی: $offHoursStr ساعت خاموشی / $runSec ثانیه کارکرد / سرعت $speedPct%"
            }

            saveSettingsLocally(
                isTestMode = isTest,
                offHours = etOffHours.text?.toString()?.trim() ?: "1",
                testOffSec = testOffSeconds,
                runSec = runSec,
                speedPct = speedPct,
                summary = summaryText
            )

            lastSentSummary = summaryText
            sendCommand("SET:$hoursToSend:$runSec:$pwmVal\n")
        }

        findViewById<MaterialButton>(R.id.btnRunNow).setOnClickListener {
            val speedPct = rotarySpeedKnob.progress
            val pwmVal = ((speedPct / 100f) * 255f).roundToInt().coerceIn(0, 255)
            sendCommand("SPEED:$pwmVal\n")
            handler.postDelayed({
                sendCommand("RUN\n")
            }, 150)
        }

        findViewById<MaterialButton>(R.id.btnStop).setOnClickListener {
            sendCommand("STOP\n")
        }
    }

    private fun updateSpeedLabel(pct: Int) {
        val pwm = ((pct / 100f) * 255f).roundToInt().coerceIn(0, 255)
        tvSpeedLabel.text = "$pct٪ (PWM: $pwm از 255)"
    }

    private fun updateModeVisibility(isTest: Boolean) {
        if (isTest) {
            layoutNormalOff.visibility = android.view.View.GONE
            layoutTestOff.visibility = android.view.View.VISIBLE
        } else {
            layoutNormalOff.visibility = android.view.View.VISIBLE
            layoutTestOff.visibility = android.view.View.GONE
        }
    }

    private fun updateTestSecondsLabel() {
        tvTestOffSeconds.text = "$testOffSeconds ثانیه"
    }

    private fun saveSettingsLocally(
        isTestMode: Boolean,
        offHours: String,
        testOffSec: Int,
        runSec: Int,
        speedPct: Int,
        summary: String
    ) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val timeStamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        prefs.edit()
            .putBoolean("isTestMode", isTestMode)
            .putString("offHours", offHours)
            .putInt("testOffSec", testOffSec)
            .putInt("runSec", runSec)
            .putInt("speedPct", speedPct)
            .putString("lastSummary", summary)
            .putString("lastSavedTime", timeStamp)
            .apply()

        showSaveBanner("✓ ذخیره در گوشی انجام شد ($timeStamp) — در انتظار تایید آردوینو...", false)
    }

    private fun loadSavedSettings() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isTest = prefs.getBoolean("isTestMode", false)
        val offHours = prefs.getString("offHours", "1") ?: "1"
        testOffSeconds = prefs.getInt("testOffSec", 10)
        val runSec = prefs.getInt("runSec", 30)
        val speedPct = prefs.getInt("speedPct", 80)
        val lastSummary = prefs.getString("lastSummary", "") ?: ""
        val lastTime = prefs.getString("lastSavedTime", "") ?: ""

        switchTestMode.isChecked = isTest
        updateModeVisibility(isTest)
        etOffHours.setText(offHours)
        updateTestSecondsLabel()
        etRunSeconds.setText(runSec.toString())
        rotarySpeedKnob.progress = speedPct
        updateSpeedLabel(speedPct)

        if (lastSummary.isNotEmpty()) {
            showSaveBanner("آخرین تنظیمات ذخیره‌شده ($lastTime):\n$lastSummary", true)
        }
    }

    private fun showSaveBanner(message: String, confirmed: Boolean) {
        runOnUiThread {
            tvSaveConfirm.text = message
            if (confirmed) {
                cardSaveConfirm.setCardBackgroundColor(Color.parseColor("#F2E8F5E9"))
                cardSaveConfirm.strokeColor = Color.parseColor("#66BB6A")
                tvSaveConfirm.setTextColor(Color.parseColor("#1B5E20"))
            } else {
                cardSaveConfirm.setCardBackgroundColor(Color.parseColor("#F2FFF8E1"))
                cardSaveConfirm.strokeColor = Color.parseColor("#FFCA28")
                tvSaveConfirm.setTextColor(Color.parseColor("#E65100"))
            }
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
        updateStatus("در حال جستجو...", Color.parseColor("#FFE082"))

        scanner.startScan(scanCallback)
        handler.postDelayed({
            if (isScanning) {
                scanner.stopScan(scanCallback)
                isScanning = false
                if (bluetoothGatt == null) {
                    updateStatus("پیدا نشد", Color.parseColor("#FFCDD2"))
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
                updateStatus("در حال اتصال...", Color.parseColor("#B3E5FC"))
                bluetoothGatt = device.connectGatt(this@MainActivity, false, gattCallback)
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                runOnUiThread {
                    updateStatus("متصل به $TARGET_DEVICE_NAME", Color.parseColor("#A5D6A7"))
                    btnConnect.text = "قطع اتصال"
                }
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                runOnUiThread {
                    updateStatus("قطع", Color.parseColor("#FFCDD2"))
                    btnConnect.text = "اتصال"
                    tvMotorState.text = "نامشخص"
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
                appendLog("سرویس BLE متصل شد.")
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            val data = characteristic.value?.toString(Charsets.UTF_8) ?: return
            handleIncomingData(data)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            val data = value.toString(Charsets.UTF_8)
            handleIncomingData(data)
        }
    }

    private fun handleIncomingData(raw: String) {
        val msg = raw.trim()
        appendLog("<< $msg")

        runOnUiThread {
            when {
                msg.startsWith("OK:SET") || msg.startsWith("OK:SPEED") -> {
                    val timeStamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                    val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    prefs.edit()
                        .putBoolean("arduinoConfirmed", true)
                        .putString("lastSavedTime", timeStamp)
                        .apply()

                    showSaveBanner(
                        "✓ تایید نهایی ذخیره در حافظه آردوینو و گوشی ($timeStamp)\n$lastSentSummary",
                        true
                    )

                    AlertDialog.Builder(this)
                        .setTitle("تایید ذخیره تغییرات")
                        .setMessage("تنظیمات جدید (زمان‌بندی و سرعت موتور) با موفقیت در حافظه آردوینو و گوشی ذخیره شد.\n\n$lastSentSummary")
                        .setPositiveButton("باشه", null)
                        .show()
                }
                msg.contains("MOTOR_ON") -> {
                    tvMotorState.text = "در حال کار (روشن)"
                    tvMotorState.setTextColor(Color.parseColor("#A5D6A7"))
                }
                msg.contains("MOTOR_OFF") -> {
                    tvMotorState.text = "در انتظار (خاموش)"
                    tvMotorState.setTextColor(Color.parseColor("#FFE082"))
                }
                msg.contains("STOPPED") -> {
                    tvMotorState.text = "متوقف شده"
                    tvMotorState.setTextColor(Color.parseColor("#FFCDD2"))
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendCommand(cmd: String) {
        val gatt = bluetoothGatt
        val char = txCharacteristic
        if (gatt == null || char == null) {
            Toast.makeText(this, "ابتدا به MyDevice متصل شوید", Toast.LENGTH_SHORT).show()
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
