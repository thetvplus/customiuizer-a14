package tv.withaibuild.customiuizer

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import tv.withaibuild.customiuizer.mods.DualStatusBarHeight
import tv.withaibuild.customiuizer.mods.utils.StatusBarHeightConfig
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.CommittedSystemPreferences
import java.io.FileNotFoundException
import java.io.IOException

class PrefsProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = BuildConfig.APPLICATION_ID + ".provider.sharedprefs"
        const val COMMITTED_HEIGHT = "committed_statusbar_height"
        const val HEIGHT_DP = "height_dp"
        const val DUAL_HEIGHT_DIMENSIONS = "dual_height_dimensions"
        // Keep the wire name compatible with an already running system_server.
        const val COMMITTED_SYSTEM = "committed_automation"
        const val COMMITTED_WINDOW_BLUR = "committed_window_blur"
        const val WINDOW_BLUR_DISABLED = "pref_key_system_disable_window_blurs"
    }

    private val uriMatcher = UriMatcher(UriMatcher.NO_MATCH).apply {
        addURI(AUTHORITY, "test/*", 5)
    }

    override fun onCreate(): Boolean = true

    /** Cold, system-only fallback for frameworks whose hook-side preference cache stays stale.
     * Read the acknowledged remote mirror, never an uncommitted UI value or an Intent payload.
     * This provider stays non-exported and exposes no complete preference map.
     */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != COMMITTED_HEIGHT && method != COMMITTED_SYSTEM && method != COMMITTED_WINDOW_BLUR)
            return super.call(method, arg, extras)
        if (Binder.getCallingUid() != 1000) throw SecurityException("System UID required")
        val remote = AppHelper.remotePrefs ?: return null
        if (method == COMMITTED_WINDOW_BLUR) return Bundle().apply {
            putBoolean(WINDOW_BLUR_DISABLED, remote.getBoolean(WINDOW_BLUR_DISABLED, false))
        }
        if (method == COMMITTED_SYSTEM) return CommittedSystemPreferences.read(remote, arg)
        val dp = remote.getInt("pref_key_" + StatusBarHeightConfig.PREF_KEY, StatusBarHeightConfig.DEFAULT_SENTINEL)
        return Bundle().apply {
            if (dp in StatusBarHeightConfig.DEFAULT_SENTINEL..80) putInt(HEIGHT_DP, dp)
            putString(DUAL_HEIGHT_DIMENSIONS, remote.getString("pref_key_" + DualStatusBarHeight.DIMENSIONS_PREF, ""))
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?
    ): Cursor? = null

    @Throws(FileNotFoundException::class)
    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
        if (mode != "r" || uri.scheme != "content" || uriMatcher.match(uri) != 5) {
            throw FileNotFoundException("Unsupported sample request")
        }
        val filename = when (uri.pathSegments[1]) {
            "0" -> "test0.png"
            "1" -> "test1.mp3"
            "2" -> "test2.mp4"
            "3", "5" -> "test3.txt"
            "4" -> "test4.zip"
            else -> throw FileNotFoundException("Unknown sample")
        }
        val assets = context?.assets ?: throw FileNotFoundException("Provider unavailable")
        return try {
            assets.openFd(filename)
        } catch (e: IOException) {
            throw FileNotFoundException("Sample unavailable").apply { initCause(e) }
        }
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?
    ): Int = 0
}
