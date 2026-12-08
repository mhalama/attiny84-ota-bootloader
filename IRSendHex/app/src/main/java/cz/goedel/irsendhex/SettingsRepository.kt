package cz.goedel.irsendhex

import android.content.SharedPreferences
import androidx.core.content.edit

interface SettingsRepository {
    fun load(): Settings
    fun save(settings: Settings)
}

class SharedPreferencesSettingsRepository(
    private val prefs: SharedPreferences,
) : SettingsRepository {
    override fun load(): Settings {
        val d = Settings()
        return Settings(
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
            putInt("carrierHz", settings.carrierHz)
            putInt("rounds", settings.rounds)
            putInt("gapMs", settings.gapMs)
            putInt("bitUs", settings.bitUs)
            if (settings.startSymbolValue != null) putString("startSymbol", settings.startSymbol)
            if (settings.socketPort in 1..65535) putInt("socketPort", settings.socketPort)
        }
    }
}
