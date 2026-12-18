package com.smhasnan.openvpn.nativevpn

import android.content.Context
import android.util.Log
import com.smhasnan.openvpn.BuildConfig
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions
import java.io.File

/**
 * Process-wide initialization for the upstream sing-box gomobile runtime.
 *
 * This prepares Libbox's filesystem and global runtime state only. It does not
 * create a CommandServer, a VPN TUN, or a running proxy service.
 */
object LibboxRuntime {
    private const val TAG = "LibboxRuntime"

    @Volatile
    private var initialized = false

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return

        val appContext = context.applicationContext
        val workingDirectory = appContext.getExternalFilesDir(null)
            ?: appContext.filesDir
        ensureDirectory(appContext.filesDir)
        ensureDirectory(workingDirectory)
        ensureDirectory(appContext.cacheDir)

        val options = SetupOptions().apply {
            basePath = appContext.filesDir.absolutePath
            workingPath = workingDirectory.absolutePath
            tempPath = appContext.cacheDir.absolutePath
            fixAndroidStack = true
            commandServerListenPort = 0
            commandServerSecret = ""
            logMaxLines = 3000
            debug = BuildConfig.DEBUG
            crashReportSource = "VANTIS"
            appVersion = BuildConfig.VERSION_CODE.toString()
            appMarketingVersion = BuildConfig.VERSION_NAME
            oomKillerEnabled = false
            oomKillerDisabled = false
            oomMemoryLimit = 0L
            powerReportEnabled = false
            platformMetadata = ""
        }

        Libbox.setup(options)
        initialized = true
        Log.i(TAG, "sing-box Libbox runtime initialized")
    }

    private fun ensureDirectory(directory: File) {
        check(directory.exists() || directory.mkdirs()) {
            "Unable to create Libbox directory: ${directory.absolutePath}"
        }
        check(directory.isDirectory) {
            "Libbox path is not a directory: ${directory.absolutePath}"
        }
    }

    fun isInitialized(): Boolean = initialized
}
