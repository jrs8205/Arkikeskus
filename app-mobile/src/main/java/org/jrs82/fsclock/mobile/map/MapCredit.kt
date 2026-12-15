package org.jrs82.fsclock.mobile.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun MapCredit(narrow: Boolean, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1f)) {
        Text(if (narrow) "© OpenMapTiles\n© OpenStreetMap" else "© OpenMapTiles © OpenStreetMap",
            modifier.background(Color.White.copy(alpha = 0.9f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            color = Color.Black, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 2, softWrap = false)
    }
}
