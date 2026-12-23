package dev.boozie.archive.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Device-only settings — the app's equivalent of the site's localStorage
 * (theme, audio settings). Nothing here is account data.
 */
object Prefs {
    private lateinit var sp: SharedPreferences

    const val DEFAULT_SERVER = "https://raspi5.tail6dc6a1.ts.net"
    const val DEFAULT_ACCENT = 0xFF7C5CFF.toInt()

    private val _accent = MutableStateFlow(DEFAULT_ACCENT)
    /** The accent colour, re-pickable in Settings, as the site's theme engine allows. */
    val accent: StateFlow<Int> = _accent.asStateFlow()

    private val _gradient = MutableStateFlow("vault")
    val gradient: StateFlow<String> = _gradient.asStateFlow()

    private val _replayGain = MutableStateFlow("off")
    /** "off" (bit-identical), "track" or "album". */
    val replayGain: StateFlow<String> = _replayGain.asStateFlow()

    private val _bitPerfect = MutableStateFlow(false)
    val bitPerfect: StateFlow<Boolean> = _bitPerfect.asStateFlow()

    private val _preferDownloads = MutableStateFlow(true)
    /** Play the downloaded copy when there is one, even online. */
    val preferDownloads: StateFlow<Boolean> = _preferDownloads.asStateFlow()

    private val _vizMode = MutableStateFlow("scope")
    val vizMode: StateFlow<String> = _vizMode.asStateFlow()

    private val _linerNotes = MutableStateFlow(false)
    /** Whether notes open under the lyrics (the book button). Off until asked for. */
    val linerNotes: StateFlow<Boolean> = _linerNotes.asStateFlow()

    fun init(context: Context) {
        sp = context.getSharedPreferences("boozie", Context.MODE_PRIVATE)
        _accent.value = sp.getInt("accent", DEFAULT_ACCENT)
        _gradient.value = sp.getString("gradient", "vault") ?: "vault"
        _vizMode.value = sp.getString("vizMode", "scope") ?: "scope"
        _replayGain.value = sp.getString("replayGain", "off") ?: "off"
        _bitPerfect.value = sp.getBoolean("bitPerfect", false)
        _preferDownloads.value = sp.getBoolean("preferDownloads", true)
        _linerNotes.value = sp.getBoolean("linerNotes", false)
    }

    fun setAccent(argb: Int) { _accent.value = argb; sp.edit().putInt("accent", argb).apply() }
    fun setVizMode(id: String) { _vizMode.value = id; sp.edit().putString("vizMode", id).apply() }
    fun setGradient(id: String) { _gradient.value = id; sp.edit().putString("gradient", id).apply() }
    fun setReplayGain(mode: String) { _replayGain.value = mode; sp.edit().putString("replayGain", mode).apply() }
    fun setBitPerfect(on: Boolean) { _bitPerfect.value = on; sp.edit().putBoolean("bitPerfect", on).apply() }
    fun setPreferDownloads(on: Boolean) { _preferDownloads.value = on; sp.edit().putBoolean("preferDownloads", on).apply() }

    fun setLinerNotes(on: Boolean) { _linerNotes.value = on; sp.edit().putBoolean("linerNotes", on).apply() }

    var lastServer: String
        get() = sp.getString("lastServer", null) ?: DEFAULT_SERVER
        set(v) { sp.edit().putString("lastServer", v).apply() }

    var lastUser: String?
        get() = sp.getString("lastUser", null)
        set(v) { sp.edit().putString("lastUser", v).apply() }

    var dismissedAnnouncement: Int
        get() = sp.getInt("dismissedAnnouncement", -1)
        set(v) { sp.edit().putInt("dismissedAnnouncement", v).apply() }

    var queueJson: String?
        get() = sp.getString("queue", null)
        set(v) { sp.edit().putString("queue", v).apply() }

    /** This install's id among the member's devices (remote control); made up once. */
    val deviceId: String
        get() = sp.getString("deviceId", null)?.takeIf { it.length >= 12 } ?: java.util.UUID.randomUUID().toString().replace("-", "").also {
            sp.edit().putString("deviceId", it).apply()
        }

    private val _controllable = MutableStateFlow(true)
    /** Whether the member's other devices may control this one. */
    val controllable: StateFlow<Boolean> get() {
        if (::sp.isInitialized && !controllableLoaded) { _controllable.value = sp.getBoolean("controllable", true); controllableLoaded = true }
        return _controllable
    }
    private var controllableLoaded = false
    fun setControllable(on: Boolean) { _controllable.value = on; sp.edit().putBoolean("controllable", on).apply() }

}
