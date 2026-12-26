package com.github.tvbox.osc.mobile.ui.player

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * The player host is a single Android view. It can move between the detail
 * player and the in-app mini window, so the new container must take ownership
 * before the old one is removed. A plain AndroidView(factory = { session.host })
 * cannot do that: adding a view that still has a parent throws.
 */
@Composable
internal fun PlayerSurface(
    session: PlayerSession,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            FrameLayout(context).also { container ->
                attachPlayerHost(container, session.host)
            }
        },
        update = { container ->
            attachPlayerHost(container, session.host)
        },
    )
}

private fun attachPlayerHost(container: FrameLayout, host: View) {
    if (host.parent === container) return
    (host.parent as? ViewGroup)?.removeView(host)
    container.removeAllViews()
    container.addView(
        host,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
}
