package com.github.tvbox.osc.mobile.ui.player

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.github.tvbox.osc.mobile.ui.TmdbRoute
import com.github.tvbox.osc.mobile.ui.tmdb.TmdbPlaybackBinding

internal data class TmdbInlineOwner(
    val route: TmdbRoute.Detail,
    val binding: TmdbPlaybackBinding,
)

/**
 * Owns the TMDB detail inline player when it is handed off to the app-level
 * mini player. The detail page may come and go while this session (and its
 * current stream) stays alive.
 *
 * [showInline] is true while the full inline player (with episodes, sources
 * and quality controls) is visible in the TMDB detail page; false means the
 * floating mini player is the active presentation.
 */
internal class GlobalTmdbInline(private val context: Context) {
    var session: PlayerSession? by mutableStateOf(null)
        private set

    var owner: TmdbInlineOwner? by mutableStateOf(null)
        private set

    /** True after the first stream of this owner actually started. */
    var started: Boolean by mutableStateOf(false)
        private set

    var showInline: Boolean by mutableStateOf(false)

    /** TMDB stack to restore when the mini player is expanded. */
    var returnStack: List<TmdbRoute> = emptyList()

    /** Called synchronously when the first stream starts, before the UI recomposes. */
    var onStarted: (() -> Unit)? = null

    fun prepare(route: TmdbRoute.Detail, binding: TmdbPlaybackBinding): PlayerSession {
        val previous = owner
        if (session != null && previous != null && previous.binding != binding) {
            releaseSession()
        }
        if (session == null) {
            session = PlayerSession(context)
            started = false
            showInline = false
        }
        owner = TmdbInlineOwner(route, binding)
        return session!!
    }

    /**
     * First real start of this session goes straight to the app-level mini.
     * Later episode/source switches in the inline controls keep the current
     * presentation instead of jumping back to the mini.
     */
    fun onPlaybackStarted(showInline: Boolean) {
        if (!started) {
            started = true
            this.showInline = showInline
            onStarted?.invoke()
        }
    }

    fun sessionFor(binding: TmdbPlaybackBinding): PlayerSession? =
        session?.takeIf { owner?.binding == binding }

    fun releaseOnPageExit(session: PlayerSession?, keep: Boolean) {
        if (this.session === session && !keep) close()
    }

    fun close() {
        session?.release()
        session = null
        owner = null
        started = false
        showInline = false
        returnStack = emptyList()
    }

    private fun releaseSession() {
        val current = session ?: return
        current.release()
        session = null
        started = false
    }
}

internal val LocalGlobalTmdbInline = staticCompositionLocalOf<GlobalTmdbInline?> { null }
