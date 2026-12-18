package com.smhasnan.openvpn

import android.app.Application
import android.content.Context
import com.smhasnan.openvpn.nativevpn.LibboxRuntime

class OpenVpnApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        runCatching {
            LibboxRuntime.initialize(this)
        }.onFailure {
            android.util.Log.e("VANTIS", "Libbox initialization failed", it)
        }
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as OpenVpnApplication).container
