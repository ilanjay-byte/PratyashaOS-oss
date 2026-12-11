package com.agentos.app.health

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Debug-only Bluetooth LE probe for identifying what a fitness tracker exposes (AGENTOS_HEALTH_FITNESS_PLAN.md,
 * external-tracker integration). Read-only: scans and lists GATT services/characteristics; never writes to
 * a device.
 *
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.BLE_SCAN [--ei seconds 15]
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.BLE_GATT_DUMP --es address AA:BB:..
 *
 * Logs under tag BleProbe.
 */
@SuppressLint("MissingPermission")
class BleProbeReceiver : BroadcastReceiver() {
    companion object { private const val TAG = "BleProbe" }

    override fun onReceive(context: Context, intent: Intent) {
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) { Log.w(TAG, "Bluetooth is off"); return }
        when (intent.action) {
            "com.agentos.app.health.debug.BLE_SCAN" -> {
                val seconds = intent.getIntExtra("seconds", 15)
                Log.i(TAG, "bonded: " + adapter.bondedDevices.joinToString { "${it.name ?: "?"} ${it.address} type=${it.type}" })
                val seen = linkedMapOf<String, ScanResult>()
                val scanner = adapter.bluetoothLeScanner ?: run { Log.w(TAG, "no LE scanner"); return }
                val cb = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) { seen[result.device.address] = result }
                    override fun onScanFailed(errorCode: Int) { Log.w(TAG, "scan failed $errorCode") }
                }
                scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
                Handler(Looper.getMainLooper()).postDelayed({
                    runCatching { scanner.stopScan(cb) }
                    Log.i(TAG, "scan done: ${seen.size} device(s)")
                    for (r in seen.values.sortedByDescending { it.rssi }) {
                        val rec = r.scanRecord
                        val mfr = rec?.manufacturerSpecificData?.let { m -> (0 until m.size()).joinToString { i -> "0x%04X".format(m.keyAt(i)) + ":" + m.valueAt(i).joinToString("") { b -> "%02x".format(b) } } }
                        Log.i(TAG, "  ${r.rssi} dBm ${r.device.address} name=${rec?.deviceName ?: r.device.name} services=${rec?.serviceUuids} mfr=$mfr connectable=${r.isConnectable}")
                    }
                }, seconds * 1000L)
            }
            "com.agentos.app.health.debug.BLE_GATT_DUMP" -> {
                val address = intent.getStringExtra("address") ?: run { Log.w(TAG, "--es address required"); return }
                val device = adapter.getRemoteDevice(address)
                val listenSec = intent.getIntExtra("listen", 25)
                Log.i(TAG, "connecting to $address (${device.name}) bond=${device.bondState}")
                device.connectGatt(context.applicationContext, false, object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                        Log.i(TAG, "state=$newState status=$status")
                        if (newState == BluetoothProfile.STATE_CONNECTED) gatt.discoverServices()
                        else if (newState == BluetoothProfile.STATE_DISCONNECTED) gatt.close()
                    }

                    private val queue = ArrayDeque<() -> Unit>()
                    private fun next(gatt: BluetoothGatt) {
                        val op = queue.removeFirstOrNull()
                        if (op != null) op() else {
                            Log.i(TAG, "listening for notifications for ${listenSec}s…")
                            Handler(Looper.getMainLooper()).postDelayed({ gatt.disconnect() }, listenSec * 1000L)
                        }
                    }

                    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                        Log.i(TAG, "services (status=$status):")
                        for (svc in gatt.services) {
                            Log.i(TAG, "  service ${svc.uuid}")
                            for (ch in svc.characteristics) Log.i(TAG, "    char ${ch.uuid} props=${props(ch.properties)}")
                        }
                        // Read every readable characteristic, then subscribe to every notify/indicate one
                        // (enabling notifications only — no command is ever written to the device).
                        for (svc in gatt.services) for (ch in svc.characteristics) {
                            if (ch.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) queue += { gatt.readCharacteristic(ch) }
                        }
                        for (svc in gatt.services) for (ch in svc.characteristics) {
                            val notify = ch.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                            val cccd = ch.getDescriptor(java.util.UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
                            if (notify && cccd != null) queue += {
                                gatt.setCharacteristicNotification(ch, true)
                                val v = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) android.bluetooth.BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else android.bluetooth.BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                                if (android.os.Build.VERSION.SDK_INT >= 33) gatt.writeDescriptor(cccd, v) else { @Suppress("DEPRECATION") run { cccd.value = v; gatt.writeDescriptor(cccd) } }
                            }
                        }
                        next(gatt)
                    }

                    override fun onDescriptorWrite(gatt: BluetoothGatt, d: android.bluetooth.BluetoothGattDescriptor, status: Int) {
                        Log.i(TAG, "  subscribed ${d.characteristic.uuid} status=$status"); next(gatt)
                    }

                    @Deprecated("API < 33")
                    override fun onCharacteristicRead(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
                        @Suppress("DEPRECATION") val v = ch.value ?: ByteArray(0)
                        logRead(ch, v, status); next(gatt)
                    }

                    override fun onCharacteristicRead(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                        logRead(ch, value, status); next(gatt)
                    }

                    private fun logRead(ch: BluetoothGattCharacteristic, v: ByteArray, status: Int) =
                        Log.i(TAG, "  read ${ch.uuid} status=$status = \"${String(v).filter { it.code in 32..126 }}\" hex=${v.joinToString("") { "%02x".format(it) }}")

                    override fun onCharacteristicChanged(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
                        Log.i(TAG, "  NOTIFY ${ch.uuid} hex=${value.joinToString("") { "%02x".format(it) }}")
                    }

                    @Deprecated("API < 33")
                    override fun onCharacteristicChanged(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic) {
                        @Suppress("DEPRECATION") Log.i(TAG, "  NOTIFY ${ch.uuid} hex=${ch.value?.joinToString("") { "%02x".format(it) }}")
                    }
                }, BluetoothDevice.TRANSPORT_LE)
            }
        }
    }

    private fun props(p: Int) = buildList {
        if (p and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("R")
        if (p and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("W")
        if (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("Wn")
        if (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("N")
        if (p and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("I")
    }.joinToString("")
}
