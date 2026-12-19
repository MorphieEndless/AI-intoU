package com.yingti.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** 主页面与设置子页共享，保持不同分栏的内容边缘、卡片和间距一致。 */
internal object PageStyle {
    val margin = 20.dp
    val cardShape = RoundedCornerShape(20.dp)
    val cardPadding = 16.dp
    val gap = 12.dp
    val contentTop = 8.dp
}
