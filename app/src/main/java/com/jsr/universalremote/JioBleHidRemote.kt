package com.jsr.universalremote

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.os.ParcelUuid
import java.util.UUID

/**
 * Experimental BLE HID-over-GATT peripheral for Jio JHSD200.
 * The STB must accept a generic HOGP host peripheral; this is not yet device-verified.
 */
class JioBleHidRemote(private val context: android.content.Context) {
    companion object {
        private val HID_SERVICE = UUID.fromString("00001812-0000-1000-8000-00805f9b34fb")
        private val HID_INFO = UUID.fromString("00002a4a-0000-1000-8000-00805f9b34fb")
        private val REPORT_MAP = UUID.fromString("00002a4b-0000-1000-8000-00805f9b34fb")
        private val CONTROL_POINT = UUID.fromString("00002a4c-0000-1000-8000-00805f9b34fb")
        private val REPORT = UUID.fromString("00002a4d-0000-1000-8000-00805f9b34fb")
        private val PROTOCOL_MODE = UUID.fromString("00002a4e-0000-1000-8000-00805f9b34fb")
        private val REPORT_REFERENCE = UUID.fromString("00002908-0000-1000-8000-00805f9b34fb")
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        // Two input reports: keyboard-like navigation keys and Consumer Control usages.
        private val reportMap = byteArrayOf(
            0x05.toByte(),0x01.toByte(), 0x09.toByte(),0x06.toByte(), 0xA.toByte()1.toByte(),0x01.toByte(), 0x8.toByte()5.toByte(),0x01.toByte(),
            0x05.toByte(),0x07.toByte(), 0x19.toByte(),0xE.toByte()0.toByte(), 0x29.toByte(),0xE.toByte()7.toByte(), 0x15.toByte(),0x00.toByte(), 0x25.toByte(),0x01.toByte(),
            0x75.toByte(),0x01.toByte(), 0x95.toByte(),0x0.toByte()8.toByte(), 0x8.toByte()1.toByte(),0x02.toByte(),
            0x75.toByte(),0x0.toByte()8.toByte(), 0x95.toByte(),0x01.toByte(), 0x8.toByte()1.toByte(),0x01.toByte(),
            0x05.toByte(),0x07.toByte(), 0x19.toByte(),0x00.toByte(), 0x29.toByte(),0x65.toByte(), 0x15.toByte(),0x00.toByte(), 0x25.toByte(),0x65.toByte(),
            0x75.toByte(),0x0.toByte()8.toByte(), 0x95.toByte(),0x06.toByte(), 0x8.toByte()1.toByte(),0x00.toByte(),
            0xC.toByte()0.toByte(),
            0x05.toByte(),0x0C.toByte(), 0x09.toByte(),0x01.toByte(), 0xA.toByte()1.toByte(),0x01.toByte(), 0x8.toByte()5.toByte(),0x02.toByte(),
            0x15.toByte(),0x00.toByte(), 0x26.toByte(),0xF.toByte()F.toByte(),0x03.toByte(), 0x19.toByte(),0x00.toByte(), 0x2A.toByte(),0xF.toByte()F.toByte(),0x03.toByte(),
            0x75.toByte(),0x10.toByte(), 0x95.toByte(),0x01.toByte(), 0x8.toByte()1.toByte(),0x00.toByte(), 0xC.toByte()0.toByte()
        )
    }

    private val manager = context.getSystemService(BluetoothManager::class.java)
    private var server: BluetoothGattServer? = null
    private var advertising = false
    private var connected: BluetoothDevice? = null
    private var reportCharacteristic: BluetoothGattCharacteristic? = null
    private var consumerCharacteristic: BluetoothGattCharacteristic? = null
    var onStatus: ((String) -> Unit)? = null

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            advertising = true
            onStatus?.invoke("BLE HID remote is advertising as JIO BLE Remote. Put Jio STB remote-pairing mode on.")
        }
        override fun onStartFailure(errorCode: Int) {
            onStatus?.invoke("BLE advertising failed (code $errorCode). Phone may not support peripheral mode.")
            stop()
        }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connected = device
                onStatus?.invoke("Jio STB connected to BLE HID. Try the remote buttons.")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connected = null
                onStatus?.invoke("STB disconnected. BLE remote remains available for pairing.")
            }
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic) {
            val value = when (characteristic.uuid) {
                HID_INFO -> byteArrayOf(0x11, 0x01, 0x00, 0x02)
                REPORT_MAP -> reportMap
                PROTOCOL_MODE -> byteArrayOf(0x01)
                REPORT -> byteArrayOf(0,0,0,0,0,0,0,0,0)
                else -> byteArrayOf(0)
            }
            if (offset > value.size) server?.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
            else server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value.copyOfRange(offset, value.size))
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor) {
            val value = if (descriptor.uuid == REPORT_REFERENCE) byteArrayOf(1, 1) else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
        }

        override fun onDescriptorWriteRequest(device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor, preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray) {
            descriptor.value = value
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
        }

        override fun onCharacteristicWriteRequest(device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic, preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray) {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
        }
    }

    fun start(): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_ADVERTISE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            onStatus?.invoke("Bluetooth advertise permission is required.")
            return false
        }
        val adapter = manager?.adapter ?: return false
        if (!adapter.isEnabled) {
            onStatus?.invoke("Turn on Bluetooth, then start the Jio BLE remote.")
            return false
        }
        val advertiser = adapter.bluetoothLeAdvertiser
        if (advertiser == null) {
            onStatus?.invoke("This phone does not support BLE peripheral advertising.")
            return false
        }
        stop()
        server = manager.openGattServer(context, callback) ?: return false
        val service = BluetoothGattService(HID_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        fun characteristic(uuid: UUID, properties: Int, permissions: Int) =
            BluetoothGattCharacteristic(uuid, properties, permissions)
        service.addCharacteristic(characteristic(HID_INFO, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ))
        service.addCharacteristic(characteristic(REPORT_MAP, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ))
        service.addCharacteristic(characteristic(CONTROL_POINT, BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, BluetoothGattCharacteristic.PERMISSION_WRITE))
        service.addCharacteristic(characteristic(PROTOCOL_MODE, BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE))
        reportCharacteristic = characteristic(REPORT, BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY, BluetoothGattCharacteristic.PERMISSION_READ)
        reportCharacteristic?.addDescriptor(BluetoothGattDescriptor(REPORT_REFERENCE, BluetoothGattDescriptor.PERMISSION_READ))
        reportCharacteristic?.addDescriptor(BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
        val report = reportCharacteristic ?: return false
        service.addCharacteristic(report)
        return if (server?.addService(service) == true) {
            val settings = AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setConnectable(true).setTimeout(0).setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM).build()
            val data = AdvertiseData.Builder().addServiceUuid(ParcelUuid(HID_SERVICE)).setIncludeDeviceName(true).build()
            adapter.name = "JIO BLE Remote"
            advertiser.startAdvertising(settings, data, advertiseCallback)
            true
        } else {
            onStatus?.invoke("Could not register HID service.")
            false
        }
    }

    fun sendKey(key: String) {
        val device = connected ?: run { onStatus?.invoke("Jio STB is not connected to the BLE remote yet."); return }
        val report = when (key) {
            "Up" -> byteArrayOf(0,0,0x52,0,0,0,0,0,0)
            "Down" -> byteArrayOf(0,0,0x51,0,0,0,0,0,0)
            "Right" -> byteArrayOf(0,0,0x4F,0,0,0,0,0,0)
            "Left" -> byteArrayOf(0,0,0x50,0,0,0,0,0,0)
            "OK" -> byteArrayOf(0,0,0x28,0,0,0,0,0,0)
            "Back" -> byteArrayOf(0,0,0x29,0,0,0,0,0,0)
            "Home" -> byteArrayOf(0,0,0x4A,0,0,0,0,0,0)
            "Vol+" -> byteArrayOf(0,0,0,0,0,0,0,0,0)
            "Vol-" -> byteArrayOf(0,0,0,0,0,0,0,0,0)
            else -> byteArrayOf(0,0,0,0,0,0,0,0,0)
        }
        val c = reportCharacteristic ?: return
        c.value = report
        server?.notifyCharacteristicChanged(device, c, false)
        c.value = ByteArray(report.size)
        server?.notifyCharacteristicChanged(device, c, false)
        onStatus?.invoke("Sent $key HID key event.")
    }

    fun stop() {
        try { manager?.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) } catch (_: Exception) {}
        try { server?.close() } catch (_: Exception) {}
        server = null
        advertising = false
        connected = null
    }
}
