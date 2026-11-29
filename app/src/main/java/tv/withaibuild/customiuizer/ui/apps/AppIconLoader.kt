package tv.withaibuild.customiuizer.ui.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import android.util.LruCache
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import tv.withaibuild.customiuizer.utils.AppData

internal val appMetadataDispatcher = Dispatchers.IO.limitedParallelism(4)

/** Visible settings rows decode bounded icons off the main thread; the existing LRU owns bitmaps. */
internal object AppIconLoader {
    private const val TAG = "Pengeek.IconLoader"
    private const val KIB = 1024
    private const val MIN_CACHE_BYTES = 512 * KIB
    private const val MAX_CACHE_BYTES = 8 * KIB * KIB
    private const val HEAP_DIVISOR = 16

    @Volatile private var cache = lazy(::newCache)

    private fun newCache(): LruCache<String, Bitmap> {
        val budget = (Runtime.getRuntime().maxMemory() / HEAP_DIVISOR)
            .coerceIn(MIN_CACHE_BYTES.toLong(), MAX_CACHE_BYTES.toLong()).toInt()
        return object : LruCache<String, Bitmap>(budget) {
            override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
        }
    }

    fun cached(iconKey: String): Bitmap? = cache.value.get(iconKey)

    fun clearCache() {
        cache = lazy(::newCache)
    }

    fun loadIcon(ctx: Context, ad: AppData): Bitmap? {
        var icon: android.graphics.drawable.Drawable? = null

        val iconKey = ad.iconKey
        if (iconKey.isEmpty()) return null

        // If another loader finished while we were queued, return the cached bitmap
        val currentCache = cache.value
        val existing = currentCache.get(iconKey)
        if (existing != null) return existing

        try {
            if (ad.pkgName.isEmpty() && ad.actName.isEmpty()) return null

            val pkgMgr = ctx.packageManager
            if (ad.actName.isNotEmpty() && ad.actName != "-") {
                val component = ComponentName(ad.pkgName, ad.actName)
                icon = try {
                    if (pkgMgr.getActivityInfo(component, PackageManager.ComponentInfoFlags.of(PackageManager.MATCH_ALL.toLong())).icon != 0) {
                        pkgMgr.getActivityIcon(component)
                    } else null
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
            }
            if (icon == null) {
                // The String overload queries ApplicationInfo again. Keep its shared-library
                // metadata flag so resource loading receives the same library paths.
                val flags = PackageManager.ApplicationInfoFlags.of(
                    (PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.GET_SHARED_LIBRARY_FILES).toLong()
                )
                val application = pkgMgr.getApplicationInfo(ad.pkgName, flags)
                if (application.icon != 0) icon = pkgMgr.getApplicationIcon(application)
            }
        } catch (_: OutOfMemoryError) {
            return null
        } catch (t: Exception) {
            Log.w(TAG, "Unable to load app icon", t)
        }
        if (icon == null) return null

        var bitmap: Bitmap? = null
        try {
            val size = ctx.resources.getDimensionPixelSize(android.R.dimen.app_icon_size).coerceIn(1, 256)
            bitmap = createBitmap(size, size, Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, size, size)
            icon.draw(Canvas(bitmap))
            currentCache.put(iconKey, bitmap)
            return bitmap
        } catch (error: OutOfMemoryError) {
            // An optional icon must keep the old loader's allocation-failure fallback.
            bitmap?.recycle()
            return null
        } catch (error: RuntimeException) {
            bitmap?.recycle()
            Log.w(TAG, "Unable to draw app icon", error)
            return null
        }
    }

}
