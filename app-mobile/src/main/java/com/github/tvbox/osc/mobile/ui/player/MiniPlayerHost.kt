package com.github.tvbox.osc.mobile.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val MiniPlayerDefaultLongSide = 208.dp
internal val MiniPlayerMinLongSide = 180.dp
internal val MiniPlayerMaxLongSide = 360.dp

// Copy of the supplied copy.svg (24x24, stroke 2, round caps/joins).
private val MiniOrientationIcon: ImageVector = ImageVector.Builder(
    name = "MiniOrientation",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).addPath(
    pathData = PathParser().parsePathString(
        "M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2z",
    ).toNodes(),
    fill = null,
    stroke = SolidColor(Color.White),
    strokeLineWidth = 2f,
    strokeLineCap = StrokeCap.Round,
    strokeLineJoin = StrokeJoin.Round,
).addPath(
    pathData = PathParser().parsePathString(
        "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2",
    ).toNodes(),
    fill = null,
    stroke = SolidColor(Color.White),
    strokeLineWidth = 2f,
    strokeLineCap = StrokeCap.Round,
    strokeLineJoin = StrokeJoin.Round,
).build()

/**
 * In-app mini player. It never enters Android PiP by itself; it only keeps the
 * global session visible above the page stack. The card is draggable,
 * resizable from its bottom-right grip, and can swap between 16:9 and 9:16.
 */
@Composable
internal fun MiniPlayerHost(
    session: PlayerSession,
    portrait: Boolean,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    onDrag: (Offset) -> Unit = {},
    onResize: (Offset) -> Unit = {},
    onToggleOrientation: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // The keyboard covers a bottom corner window. Keep playing, just hide the
    // floating UI while the user is typing.
    if (WindowInsets.ime.getBottom(LocalDensity.current) > 0) {
        return
    }
    val playing = session.playing
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnResize by rememberUpdatedState(onResize)
    Box(
        modifier = modifier
            .shadow(12.dp, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black)
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                var resizing = false
                detectDragGestures(
                    onDragStart = { start ->
                        val zone = 24.dp.toPx()
                        resizing = start.x >= size.width - zone && start.y >= size.height - zone
                    },
                    onDragEnd = { resizing = false },
                    onDragCancel = { resizing = false },
                ) { change, dragAmount ->
                    change.consume()
                    if (resizing) currentOnResize(dragAmount) else currentOnDrag(dragAmount)
                }
            }
            .clickable(role = Role.Button, onClick = onExpand),
    ) {
        PlayerSurface(session, Modifier.fillMaxSize())
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.38f),
                        0.26f to Color.Transparent,
                        0.68f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.58f),
                    ),
                ),
        )
        // Drag affordance. The whole card is draggable; this only hints it.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .size(width = 28.dp, height = 3.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.55f)),
        )
        // Bottom-right resize grip. The whole corner is a 24dp hit zone in the
        // gesture detector above; this is only the visual affordance.
        Canvas(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(6.dp)
                .size(16.dp),
        ) {
            val stroke = 1.4.dp.toPx()
            drawLine(
                color = Color.White.copy(alpha = 0.55f),
                start = Offset(size.width - stroke, size.height * 0.35f),
                end = Offset(size.width * 0.35f, size.height - stroke),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = Color.White.copy(alpha = 0.32f),
                start = Offset(size.width - stroke, size.height * 0.65f),
                end = Offset(size.width * 0.65f, size.height - stroke),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
        MiniIconButton(
            icon = MiniOrientationIcon,
            description = if (portrait) "切换为横屏" else "切换为竖屏",
            onClick = onToggleOrientation,
            iconSize = 15.dp,
            modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
        )
        MiniIconButton(
            icon = Icons.Rounded.Close,
            description = "关闭小窗",
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
        )
        MiniIconButton(
            icon = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            description = if (playing) "暂停" else "播放",
            onClick = { session.togglePlay() },
            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
        )
        Text(
            text = session.title,
            color = Color.White,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 40.dp, end = 22.dp, bottom = 9.dp),
        )
    }
}

@Composable
private fun MiniIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    iconSize: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.42f)),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.fillMaxSize(),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = Color.White,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
