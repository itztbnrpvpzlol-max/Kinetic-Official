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
fun rememberimage(url: String?): Bitmap? {
    val state = remember(url) { mutableStateOf(imagecache.peek(url)) }
    LaunchedEffect(url) {
        if (state.value == null) state.value = withContext(Dispatchers.IO) { imagecache.load(url) }
    }
    return state.value
}
