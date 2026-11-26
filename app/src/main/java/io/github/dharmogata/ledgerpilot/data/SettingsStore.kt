package io.github.dharmogata.ledgerpilot.data

import android.content.Context
import android.content.SharedPreferences
import io.github.dharmogata.ledgerpilot.data.remote.NetworkMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Two small settings; SharedPreferences is enough and reads are synchronous for the interceptor. */
class SettingsStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("settings", Context.MODE_PRIVATE))

    private val _networkMode = MutableStateFlow(
        runCatching { NetworkMode.valueOf(prefs.getString(KEY_MODE, null) ?: "") }.getOrDefault(NetworkMode.NORMAL),
    )
    val networkMode: StateFlow<NetworkMode> = _networkMode.asStateFlow()

    private val _reminders = MutableStateFlow(prefs.getBoolean(KEY_REMINDERS, false))
    val remindersEnabled: StateFlow<Boolean> = _reminders.asStateFlow()

    fun setNetworkMode(mode: NetworkMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
        _networkMode.value = mode
    }

    fun setRemindersEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMINDERS, enabled).apply()
        _reminders.value = enabled
    }

    private companion object {
        const val KEY_MODE = "network_mode"
        const val KEY_REMINDERS = "reminders"
    }
}
