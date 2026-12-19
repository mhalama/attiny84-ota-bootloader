package cz.goedel.irsendhex

import android.content.SharedPreferences
import androidx.core.content.edit

interface SettingsRepository {
    fun load(): Settings
    fun save(settings: Settings)
    fun loadSelectedDeviceId(): Long? = null
    fun saveSelectedDeviceId(deviceId: Long?) = Unit
}

class SharedPreferencesSettingsRepository(
    private val prefs: SharedPreferences,
) : SettingsRepository {
    override fun load(): Settings {
        val d = Settings()
        return Settings(
            transport = prefs.getString("transport", null)
                ?.let { name -> Transport.entries.firstOrNull { it.name == name } } ?: d.transport,
            rf24DeviceId = prefs.getString("rf24DeviceId", null) ?: d.rf24DeviceId,
            carrierHz = prefs.getInt("carrierHz", d.carrierHz),
            rounds = prefs.getInt("rounds", d.rounds),
            gapMs = prefs.getInt("gapMs", d.gapMs),
            bitUs = prefs.getInt("bitUs", d.bitUs),
            startSymbol = prefs.getString("startSymbol", null) ?: d.startSymbol,
            socketPort = prefs.getInt("socketPort", d.socketPort),
        )
    }

    override fun save(settings: Settings) {
        prefs.edit {
            putString("transport", settings.transport.name)
            putString("rf24DeviceId", settings.rf24DeviceId)
            putInt("carrierHz", settings.carrierHz)
            putInt("rounds", settings.rounds)
            putInt("gapMs", settings.gapMs)
            putInt("bitUs", settings.bitUs)
            if (settings.startSymbolValue != null) putString("startSymbol", settings.startSymbol)
            if (settings.socketPort in 1..65535) putInt("socketPort", settings.socketPort)
        }
    }

    override fun loadSelectedDeviceId(): Long? =
        if (prefs.contains(KEY_SELECTED_DEVICE_ID)) prefs.getLong(KEY_SELECTED_DEVICE_ID, -1L).takeIf { it >= 0L } else null

    override fun saveSelectedDeviceId(deviceId: Long?) {
        prefs.edit {
            if (deviceId != null) {
                putLong(KEY_SELECTED_DEVICE_ID, deviceId)
            } else {
                remove(KEY_SELECTED_DEVICE_ID)
            }
        }
    }

    companion object {
        private const val KEY_SELECTED_DEVICE_ID = "selectedDeviceId"
    }
}
