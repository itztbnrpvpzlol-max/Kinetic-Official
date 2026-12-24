package com.kinetic.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File

object covers {
    var stamp by mutableIntStateOf(0)
        private set

    fun file(context: Context, id: String) = File(File(context.filesDir, "covers"), "$id.jpg")

    fun load(context: Context, id: String): Bitmap? =
        file(context, id).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }

    fun save(context: Context, id: String, bitmap: Bitmap): Boolean = runCatching {
        val target = file(context, id)
        target.parentFile?.mkdirs()
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        stamp++
        true
    }.getOrDefault(false)

    fun pick(context: Context, id: String, uri: Uri): Boolean = runCatching {
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                var sample = 1
                while (maxOf(info.size.width, info.size.height) / sample > 1600) sample *= 2
                decoder.setTargetSampleSize(sample)
            }
        } else {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            var sample = 1
            while (maxOf(options.outWidth, options.outHeight) / sample > 1600) sample *= 2
            val real = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, real) }
        }
        bitmap != null && save(context, id, bitmap)
    }.getOrDefault(false)

    fun clear(context: Context, id: String) {
        file(context, id).delete()
        stamp++
    }
}
