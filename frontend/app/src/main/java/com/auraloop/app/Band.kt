package com.auraloop.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.mcube.ms.sdk.MSSDK
import com.mcube.ms.sdk.definitions.MSDefinition
import com.mcube.ms.sdk.interfaces.MSCallbacks

/** All use of the wristband SDK is here. Firmware update, reset and WeRun are never called. */
@SuppressLint("MissingPermission")
class Band(private val context: Context, private val listener: Listener) : MSCallbacks {

    interface Listener {
        fun onStatus(text: String)
        fun onFound(device: BluetoothDevice)
        /** state is null unless the band reported one in the last 10 seconds. */
        fun onHr(hr: Int, state: Int?)
    }

    private val main = Handler(Looper.getMainLooper())
    private var sdk: MSSDK? = null
    private var activityState: Int? = null
    private var activityStateAt = 0L
    private var receiverRegistered = false

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            val bond = intent?.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
            if (bond == BluetoothDevice.BOND_BONDED) {
                say("Paired. Setting up the band...")
                safely { it.bleModule.startConnectionFlow() }
            }
        }
    }

    private fun say(text: String) {
        main.post { listener.onStatus(text) }
    }

    private fun safely(action: (MSSDK) -> Unit) {
        try {
            val current = sdk ?: MSSDK(context.applicationContext).also {
                it.setMSCallbacks(this)
                it.setDebugEnable(true)
                sdk = it
            }
            action(current)
        } catch (e: Throwable) {
            say("SDK error: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    fun scan() {
        if (!receiverRegistered) {
            // A system broadcast, so no export flag is needed.
            context.applicationContext.registerReceiver(
                bondReceiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
            receiverRegistered = true
        }
        safely {
            val started = it.bleModule.scan(12L)
            say(if (started) "Scanning for 12 seconds..." else
                "Scan did not start. Check Bluetooth, Location and app permissions.")
        }
    }

    fun connect(device: BluetoothDevice) {
        say("Connecting to ${device.name ?: device.address}...")
        safely {
            it.bleModule.stopScan()
            it.bleModule.connect(device)
        }
    }

    fun disconnect() {
        if (sdk != null) safely { it.bleModule.disconnect() }
    }

    fun measure(on: Boolean) {
        safely {
            val sent = it.userModule.setHeartRateTest(
                if (on) MSDefinition.HEART_RATE_TEST_START else MSDefinition.HEART_RATE_TEST_STOP)
            say(if (sent) (if (on) "Heart rate test started" else "Heart rate test stopped")
                else "The band did not accept the heart rate command")
        }
    }

    /** Asks the band for its battery level; the answer arrives in onBatteryRead. */
    fun readBattery() {
        if (sdk != null) safely { it.firmwareModule.readBatteryLevel() }
    }

    fun release() {
        if (sdk != null) safely {
            it.userModule.setHeartRateTest(MSDefinition.HEART_RATE_TEST_STOP)
            it.bleModule.disconnect()
        }
        if (receiverRegistered) {
            context.applicationContext.unregisterReceiver(bondReceiver)
            receiverRegistered = false
        }
    }

    // ---------- SDK callbacks ----------
    override fun onConnectionStateChanged(state: Int) =
        say(if (state == 2) "Connected" else "Disconnected (state $state)")

    override fun onServicesDiscovered(status: Int, werun: Boolean) =
        say(if (status == 0) "Services found. Reading firmware..." else "Service error $status")

    override fun onDeviceScanned(device: BluetoothDevice?) {
        if (device != null) main.post { listener.onFound(device) }
    }

    override fun onFirmwareVersionRead(version: String?, pair: Boolean, hrBp: Boolean, oxygen: Boolean) {
        say("Firmware $version, pairing needed: $pair")
        main.post {
            safely {
                if (pair && !it.bleModule.bondState) {
                    say("Accept the pairing request on the phone")
                    it.bleModule.connectedDevice?.createBond()
                } else {
                    it.bleModule.startConnectionFlow()
                }
            }
        }
    }

    override fun onHeartRateChanged(hr: Int) {
        val recent = SystemClock.elapsedRealtime() - activityStateAt < 10_000
        val state = if (recent) activityState else null
        main.post { listener.onHr(hr, state) }
    }

    override fun onStateAndStepsChanged(state: Int, steps: Int) {
        activityState = state
        activityStateAt = SystemClock.elapsedRealtime()
    }

    override fun onStartSync() = say("Syncing with the band...")
    override fun onSyncEnd() = say("Sync finished. You can start the heart rate test.")
    override fun onHrBpSyncEnd() = say("Heart rate history sync finished. Ready.")
    override fun onBatteryRead(percentage: Int, state: Int) = say("Band battery $percentage%")

    override fun onRSSIRead(rssi: Int) {}
    override fun onSelfieChanged() {}
    override fun onSedentaryChanged() {}
    override fun onBloodPressureChanged(systolic: Int, diastolic: Int) {}
    override fun onBloodOxygen(percent: Int) {}
    override fun onSyncHistories(address: String?, state: Int, steps: Int, start: Long) {}
    override fun onSyncCurrentState(address: String?, state: Int, steps: Int, start: Long, far: Int) {}
    override fun onBloodOxygenHistories(address: String?, oxygen: Int, time: Long) {}
    override fun onHrSyncHistories(address: String?, hr: Int, time: Long) {}
    override fun onBpSyncHistories(address: String?, systolic: Int, diastolic: Int, time: Long) {}
    override fun onVastAlarmNameSet(success: Boolean) {}
    override fun onVastAlarmTimeSet(success: Boolean) {}
    override fun onOTAChecked(upgrade: Boolean) {}
    override fun onOTADownloaded(success: Boolean) {}
    override fun onOTAStart() {}
    override fun onOTAProcess(percent: Float) {}
    override fun onOTAEnd() {}
    override fun onWeRunConnected(connected: Boolean, qr: String?) {}
    override fun onMedicineSet(success: Boolean) {}
}
