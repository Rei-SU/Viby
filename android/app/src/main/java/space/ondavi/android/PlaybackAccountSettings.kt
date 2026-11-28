package space.ondavi.android

import android.util.Log
import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

internal fun bindPlaybackAccountSettings(player: Player, account: AccountCoordinator, scope: CoroutineScope) {
    var shuffle = player.shuffleModeEnabled
    var repeat = player.repeatMode

    fun write(setting: AccountSetting, value: Any) {
        val profile = account.readyProfile()?.takeIf { it.id != null } ?: return
        scope.launch {
            try {
                account.writeSharedSetting(profile, setting, value)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                Log.w("OndaviSync", "Could not save the account playback preference.")
            }
        }
    }

    player.addListener(object : Player.Listener {
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (shuffle == shuffleModeEnabled) return
            shuffle = shuffleModeEnabled
            write(AccountSetting.Shuffle, shuffle)
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            if (repeat == repeatMode) return
            repeat = repeatMode
            write(AccountSetting.Repeat, when (repeatMode) {
                Player.REPEAT_MODE_ONE -> "one"
                Player.REPEAT_MODE_ALL -> "all"
                else -> "off"
            })
        }
    })

    scope.launch {
        combine(account.profile, account.sharedSettings) { profile, settings ->
            settings?.takeIf { it.profileId == (profile as? AccountProfile.Ready)?.id }?.values
        }.distinctUntilChanged().collect { values ->
            if (values == null) return@collect
            (values[AccountSetting.Shuffle] as? Boolean)?.let { enabled ->
                shuffle = enabled
                player.shuffleModeEnabled = enabled
            }
            val mode = when (values[AccountSetting.Repeat]) {
                "one" -> Player.REPEAT_MODE_ONE
                "all" -> Player.REPEAT_MODE_ALL
                "off" -> Player.REPEAT_MODE_OFF
                else -> null
            }
            if (mode != null) {
                repeat = mode
                player.repeatMode = mode
            }
        }
    }
}
