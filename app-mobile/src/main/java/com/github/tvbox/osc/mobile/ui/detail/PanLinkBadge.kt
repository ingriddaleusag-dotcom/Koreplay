package com.github.tvbox.osc.mobile.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.tvbox.osc.mobile.data.pan.PanLinkCheck
import com.github.tvbox.osc.mobile.data.pan.PanLinkStatus

/**
 * 网盘链接状态徽标：选集 URL 是网盘分享链接时异步检测并展示
 * 「夸克 · 有效 / 已失效 / 需提取码」；非网盘链接或检测无结论时不占位。
 */
@Composable
internal fun PanLinkBadge(url: String, modifier: Modifier = Modifier) {
    val link = remember(url) { PanLinkCheck.parse(url) } ?: return
    var status by remember(url) { mutableStateOf<PanLinkStatus?>(null) }
    LaunchedEffect(url) { status = PanLinkCheck.check(url) }
    val (label, color) = when (status) {
        PanLinkStatus.Valid -> "有效" to Color(0xFF2E9E5B)
        PanLinkStatus.Invalid -> "已失效" to Color(0xFFD9534F)
        PanLinkStatus.NeedPassword -> "需提取码" to Color(0xFFE8A13A)
        else -> return
    }
    Row(
        modifier
            .clip(RoundedCornerShape(5.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 5.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.size(5.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(
            "${link.provider.label} · $label",
            color = color,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
