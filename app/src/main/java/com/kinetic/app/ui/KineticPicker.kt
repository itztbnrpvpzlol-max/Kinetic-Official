package com.kinetic.app.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class PickItem(val id: Long, val uri: Uri, val video: Boolean, val seconds: Long)

/** Drop-in for the system "get content" launcher: call [launch] with image, video or any mime type. */
class KineticPickerHandle internal constructor(private val open: (String) -> Unit) {
    fun launch(mime: String) = open(mime)
}

@Composable
fun rememberKineticPicker(onPick: (Uri?) -> Unit): KineticPickerHandle {
    var mime by remember { mutableStateOf<String?>(null) }
    val latest by rememberUpdatedState(onPick)
    mime?.let { wanted -> PickerDialog(wanted, onClose = { mime = null }) { mime = null; latest(it) } }
    return remember { KineticPickerHandle { mime = it } }
}

private fun mediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun hasMediaAccess(context: Context) = mediaPermissions().any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

private fun loadItems(context: Context, mime: String): List<PickItem> {
    val types = when {
        mime.startsWith("image") -> "1"
        mime.startsWith("video") -> "3"
        else -> "1,3"
    }
    val out = ArrayList<PickItem>()
    val columns = arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, "duration")
    context.contentResolver.query(MediaStore.Files.getContentUri("external"), columns,
        "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN ($types)", null, "${MediaStore.Files.FileColumns.DATE_ADDED} DESC")?.use { c ->
        while (c.moveToNext() && out.size < 1000) {
            val id = c.getLong(0)
            val video = c.getInt(1) == 3
            val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            out += PickItem(id, ContentUris.withAppendedId(base, id), video, c.getLong(2) / 1000)
        }
    }
    return out
}

@Suppress("DEPRECATION")
private fun thumbnail(context: Context, item: PickItem): Bitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= 29) context.contentResolver.loadThumbnail(item.uri, android.util.Size(320, 320), null)
    else if (item.video) MediaStore.Video.Thumbnails.getThumbnail(context.contentResolver, item.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
    else MediaStore.Images.Thumbnails.getThumbnail(context.contentResolver, item.id, MediaStore.Images.Thumbnails.MINI_KIND, null)
}.getOrNull()

@Composable
private fun PickerDialog(mime: String, onClose: () -> Unit, onPick: (Uri) -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasMediaAccess(context)) }
    var version by remember { mutableStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = hasMediaAccess(context); version++ }
    LaunchedEffect(Unit) { if (!granted) ask.launch(mediaPermissions()) }
    var filter by remember { mutableStateOf(mime) }
    val items by produceState<List<PickItem>?>(null, granted, filter, version) {
        value = if (granted) withContext(Dispatchers.IO) { runCatching { loadItems(context, filter) }.getOrDefault(emptyList()) } else emptyList()
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF141414)).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    KIcon(IconKind.CLOSE, Color.White, Modifier.size(18.dp))
                }
                Text("Select media", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 14.dp).weight(1f))
                if (Build.VERSION.SDK_INT >= 34 && context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
                    Text("Allow more", color = KColors.Accent, fontSize = 13.sp, modifier = Modifier.clickable { ask.launch(mediaPermissions()) }.padding(8.dp))
                }
            }
            if (mime == "*/*") Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("All" to "*/*", "Photos" to "image/*", "Videos" to "video/*").forEach { (label, value) ->
                    Box(Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(18.dp)).background(if (filter == value) Color.White else Color(0xFF141414))
                        .clickable { filter = value }, contentAlignment = Alignment.Center) {
                        Text(label, color = if (filter == value) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            val list = items
            if (list == null || list.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (!granted) Text("Allow media access", color = Color.Black, fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).clickable { ask.launch(mediaPermissions()) }.padding(horizontal = 20.dp, vertical = 12.dp))
                else Text(if (list == null) "Loading\u2026" else "Nothing here yet", color = Color(0xFF8C8C8C), fontSize = 13.sp)
            } else LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(list, key = { it.id }) { item ->
                    val image by produceState<Bitmap?>(null, item.id) { value = withContext(Dispatchers.IO) { thumbnail(context, item) } }
                    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF141414)).clickable { onPick(item.uri) }) {
                        image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        if (item.video) Text("%d:%02d".format(item.seconds / 60, item.seconds % 60), color = Color.White, fontSize = 10.sp,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = .6f)).padding(horizontal = 5.dp))
                    }
                }
            }
        }
    }
}
