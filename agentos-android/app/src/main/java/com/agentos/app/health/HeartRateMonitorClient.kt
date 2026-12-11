package com.agentos.app.health

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import com.agentos.core.health.HeartRateMeasurement
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

private const val TAG = "HeartRateMonitorClient"

/**
 * Goal 2 — talks to any heart-rate monitor implementing the Bluetooth SIG Heart Rate Service
 * (0x180D): chest straps (Polar, Coospo, Magene, Garmin HRM), and many watches/bands in "HR
 * broadcast" mode. Open standard, plain android.bluetooth APIs — no vendor SDK, no companion app.
 * Byte parsing lives in core ([HeartRateMeasurement.parse]) and is unit-tested there.
 *
 * Every public call assumes the caller already checked BLUETOOTH_SCAN/BLUETOOTH_CONNECT (API 31+)
 * via executeGuarded, hence the MissingPermission suppressions.
 */
class HeartRateMonitorClient(private val appContext: Context) {
    data class Found(val address: String, val name: String, val rssi: Int)

    private val adapter get() = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    fun isBluetoothOn(): Boolean = adapter?.isEnabled == true

    /** Scans for advertising Heart Rate Service devices for [durationMs]; strongest signal first. */
    @SuppressLint("MissingPermission")
    suspend fun scan(durationMs: Long = 8_000): List<Found> {
        val scanner = adapter?.bluetoothLeScanner ?: return emptyList()
        val found = linkedMapOf<String, Found>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                val name = result.scanRecord?.deviceName ?: device.name ?: "Heart-rate monitor"
                found[device.address] = Found(device.address, name, result.rssi)
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "scan failed: $errorCode")
            }
        }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_UUID)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(listOf(filter), settings, callback)
        try {
            delay(durationMs)
        } finally {
            runCatching { scanner.stopScan(callback) }
        }
        return found.values.sortedByDescending { it.rssi }
    }

    /** A live measurement stream from [address]; disconnects when the collector stops. */
    @SuppressLint("MissingPermission")
    fun stream(address: String): Flow<HeartRateMeasurement> = callbackFlow {
        val device: BluetoothDevice = adapter?.getRemoteDevice(address) ?: run {
            close(IllegalStateException("Bluetooth unavailable")); return@callbackFlow
        }
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                Log.i(TAG, "connection state=$newState status=$status")
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> gatt.discoverServices()
                    BluetoothProfile.STATE_DISCONNECTED -> close()
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val characteristic = gatt.getService(SERVICE_UUID)?.getCharacteristic(MEASUREMENT_UUID) ?: run {
                    close(IllegalStateException("Device has no Heart Rate Measurement characteristic")); return
                }
                gatt.setCharacteristicNotification(characteristic, true)
                val cccd = characteristic.getDescriptor(CCCD_UUID) ?: return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
            }

            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                if (characteristic.uuid == MEASUREMENT_UUID) HeartRateMeasurement.parse(value)?.let { trySend(it) }
            }

            @Deprecated("API < 33 delivery path")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: return
                if (characteristic.uuid == MEASUREMENT_UUID) HeartRateMeasurement.parse(value)?.let { trySend(it) }
            }
        }
        val gatt = device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
        awaitClose {
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    /** Connects just long enough to get one real reading — proves the pairing works. */
    suspend fun readOnce(address: String, timeoutMs: Long = 15_000): HeartRateMeasurement? =
        withTimeoutOrNull(timeoutMs) { runCatching { stream(address).first { it.bpm > 0 } }.getOrNull() }

    companion object {
        private fun uuid16(short: Int): UUID = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(short))
        val SERVICE_UUID: UUID = uuid16(HeartRateMeasurement.SERVICE_UUID_16)
        val MEASUREMENT_UUID: UUID = uuid16(HeartRateMeasurement.MEASUREMENT_UUID_16)
        val CCCD_UUID: UUID = uuid16(0x2902)
    }
}
