package com.kinetic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun betabadge(modifier: Modifier = Modifier) {
    Text(
        "BETA", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Black,
        modifier = modifier.clip(RoundedCornerShape(5.dp)).background(Color(0xFFFFD600))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}
