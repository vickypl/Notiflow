package com.notiflow.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Memory-bounded LRU cache rendering AdaptiveIconDrawable, VectorDrawable, and BitmapDrawable
 * safely onto 96x96 bitmaps without ever throwing ClassCastException or OutOfMemoryError.
 */
object AppIconCache {

    private const val ICON_PX = 96
    private val memoryCache = LruCache<String, ImageBitmap>(140)

    fun peek(packageName: String): ImageBitmap? = memoryCache.get(packageName)

    fun loadOrNull(context: Context, packageName: String): ImageBitmap? {
        memoryCache.get(packageName)?.let { return it }

        return runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, ICON_PX, ICON_PX)
            drawable.draw(canvas)
            bitmap.asImageBitmap().also { rendered ->
                memoryCache.put(packageName, rendered)
            }
        }.getOrNull()
    }
}
