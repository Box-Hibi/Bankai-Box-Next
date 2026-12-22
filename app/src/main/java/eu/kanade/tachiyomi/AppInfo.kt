package eu.kanade.tachiyomi

import box.bankai.BuildConfig

/** The extension API uses the host version when it constructs request headers. */
object AppInfo {
    fun getVersionCode(): Int = BuildConfig.VERSION_CODE

    fun getVersionName(): String = BuildConfig.VERSION_NAME
}
