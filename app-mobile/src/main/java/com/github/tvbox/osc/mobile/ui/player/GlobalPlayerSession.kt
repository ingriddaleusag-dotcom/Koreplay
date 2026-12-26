package com.github.tvbox.osc.mobile.ui.player

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.tvbox.osc.mobile.data.VodItem

/**
 * Owns the one VOD player that may outlive its detail page. When another
 * detail page starts, its owner changes and the old session is released.
 */
internal class GlobalPlayerSession(private val context: Context) {
    var session: PlayerSession? by mutableStateOf(null)
        private set

    var ownerKey: String? by mutableStateOf(null)
        private set

    var ownerItem: VodItem? by mutableStateOf(null)
        private set

    /**
     * Called before entering a detail page. A different detail replaces the
     * old mini player; re-entering the same detail keeps position and state.
     */
    fun prepareOwner(item: VodItem?) {
        if (item == null) return
        val key = "${item.sourceKey}#${item.id}"
        if (session != null && ownerKey != null && ownerKey != key) {
            releaseSession()
        }
        ownerKey = key
        ownerItem = item
        ensure()
    }

    fun ensure(): PlayerSession {
        session?.let { return it }
        val created = PlayerSession(context)
        session = created
        return created
    }

    fun releaseSession() {
        val current = session ?: return
        current.release()
        session = null
    }

    fun close() {
        releaseSession()
        ownerKey = null
        ownerItem = null
    }
}
