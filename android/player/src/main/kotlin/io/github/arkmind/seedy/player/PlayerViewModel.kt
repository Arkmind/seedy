package io.github.arkmind.seedy.player

import org.jellyfin.sdk.model.api.BaseItemDto
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.arkmind.seedy.core.session.UserSession
import java.util.UUID

/**
 * Keeps one playback alive across configuration changes; releasing it reports the stop to the server. [startTicks] starts
 * there instead of where the person left off (0: from the beginning); [maxBitrate] stands for Auto quality this time.
 * [known]: the title as the page that opened it has it, on screen at once.
 * [crops]: this screen crops the black bars baked into the picture away, so they're worth looking for.
 * [upNextCard]: it draws the Up next card.
 */
class PlayerViewModel(
    context: Context,
    session: UserSession,
    id: UUID,
    startTicks: Long? = null,
    maxBitrate: Int? = null,
    crops: Boolean = false,
    upNextCard: Boolean = false,
    known: BaseItemDto? = null,
) : ViewModel() {
    val controller = PlayerController(context.applicationContext, session, viewModelScope, crops, upNextCard)

    init {
        controller.open(id, startTicks, maxBitrate, known)
    }

    override fun onCleared() {
        controller.release()
    }
}
