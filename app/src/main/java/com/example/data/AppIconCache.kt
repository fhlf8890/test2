package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Tiny in-memory LRU cache for real installed game/app icons loaded via PackageManager.
 * Avoids pulling in Coil or Glide so APK size stays minimal.
 */
object AppIconCache {
    private const val MAX_ENTRIES = 48
    private const val ICON_SIZE_PX = 96

    private val cache = LruCache<String, ImageBitmap>(MAX_ENTRIES)

    fun getCached(packageName: String): ImageBitmap? = cache.get(packageName)

    suspend fun load(context: Context, packageName: String): ImageBitmap? {
        cache.get(packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            cache.get(packageName)?.let { return@withContext it }
            val bitmap = try {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                drawableToBitmap(drawable, ICON_SIZE_PX)
            } catch (_: Exception) {
                null
            }
            val imageBitmap = bitmap?.asImageBitmap()
            if (imageBitmap != null) {
                cache.put(packageName, imageBitmap)
            }
            imageBitmap
        }
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null &&
            drawable.bitmap.width <= sizePx * 2 && drawable.bitmap.height <= sizePx * 2
        ) {
            return Bitmap.createScaledBitmap(drawable.bitmap, sizePx, sizePx, true)
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }
}
