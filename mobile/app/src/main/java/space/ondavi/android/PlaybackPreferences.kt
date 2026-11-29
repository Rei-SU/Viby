package space.ondavi.android

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class PlaybackSettings(val autoplay: Boolean = true, val quality: AudioQuality = AudioQuality.Best)

internal class PlaybackPreferences private constructor(context: Context) {
    private val storage = context.getSharedPreferences("playback_settings", Context.MODE_PRIVATE)
    private val values = MutableStateFlow(readLocal())
    private var writeAccount: ((AccountSetting, Any) -> Unit)? = null
    val state = values.asStateFlow()

    private fun readLocal() = PlaybackSettings(
        autoplay = storage.getBoolean("autoplay", true),
        quality = AudioQuality.entries.find { it.name == storage.getString("quality", null) } ?: AudioQuality.Best
    )

    fun useAccount(values: Map<AccountSetting, Any>?, write: ((AccountSetting, Any) -> Unit)? = null) {
        writeAccount = write
        this.values.value = if (values == null) readLocal() else PlaybackSettings(
            autoplay = values[AccountSetting.Autoplay] as? Boolean ?: true,
            quality = if (values[AccountSetting.AudioQuality] == "data-saver") AudioQuality.DataSaver else AudioQuality.Best
        )
    }

    fun setAutoplay(enabled: Boolean) {
        writeAccount?.let { write ->
            write(AccountSetting.Autoplay, enabled)
            return
        }
        storage.edit { putBoolean("autoplay", enabled) }
        values.value = values.value.copy(autoplay = enabled)
    }

    fun setQuality(quality: AudioQuality) {
        writeAccount?.let { write ->
            write(AccountSetting.AudioQuality, if (quality == AudioQuality.DataSaver) "data-saver" else "best")
            return
        }
        storage.edit { putString("quality", quality.name) }
        values.value = values.value.copy(quality = quality)
    }

    companion object {
        @Volatile private var instance: PlaybackPreferences? = null

        fun get(context: Context): PlaybackPreferences = instance ?: synchronized(this) {
            instance ?: PlaybackPreferences(context.applicationContext).also { instance = it }
        }
    }
}
