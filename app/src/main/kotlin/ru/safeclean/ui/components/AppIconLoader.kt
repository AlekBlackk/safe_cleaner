package ru.safeclean.ui.components

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val APP_ICON_CACHE_MAX_ENTRIES = 64
private const val APP_ICON_SIZE_PX = 120

private val AppIconCache = LruCache<String, ImageBitmap>(APP_ICON_CACHE_MAX_ENTRIES)

@Composable
internal fun rememberAppIcon(packageName: String): ImageBitmap? {
    val appContext = LocalContext.current.applicationContext
    val icon by produceState<ImageBitmap?>(
        initialValue = AppIconCache.get(packageName),
        key1 = packageName,
    ) {
        val cached = AppIconCache.get(packageName)
        if (cached != null) {
            value = cached
            return@produceState
        }
        value = null
        value = withContext(Dispatchers.IO) {
            loadAppIconBitmap(appContext, packageName)
        }
    }
    return icon
}

private fun loadAppIconBitmap(context: Context, packageName: String): ImageBitmap? {
    if (packageName.isBlank()) return null
    return try {
        val drawable = context.packageManager.getApplicationIcon(packageName).mutate()
        val bitmap = Bitmap.createBitmap(
            APP_ICON_SIZE_PX,
            APP_ICON_SIZE_PX,
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, APP_ICON_SIZE_PX, APP_ICON_SIZE_PX)
        drawable.draw(canvas)
        bitmap.asImageBitmap().also { AppIconCache.put(packageName, it) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}
