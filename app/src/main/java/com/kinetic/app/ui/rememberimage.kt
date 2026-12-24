package com.kinetic.app.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.kinetic.app.data.imagecache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun rememberimage(url: String?, video: Boolean = false): Bitmap? {
    val state = remember(url, video) { mutableStateOf(if (video) imagecache.peekframe(url) else imagecache.peek(url)) }
    LaunchedEffect(url, video) {
        if (state.value == null) state.value = withContext(Dispatchers.IO) { if (video) imagecache.frame(url) else imagecache.load(url) }
    }
    return state.value
}
