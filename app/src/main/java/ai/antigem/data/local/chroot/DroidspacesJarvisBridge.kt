package ai.antigem.data.local.chroot

import android.content.Context
import android.util.Log
import ai.antigem.data.remote.AndroidLocalBridgeServer

/** Connects the selected private Droidspaces network to the Android Jarvis endpoint. */
object DroidspacesJarvisBridge {
    @Volatile var gateway: String? = null
        private set
    @Volatile var problem: String? = null
        private set

    suspend fun configure(context: Context) {
        if (!DroidspacesProxy.isTunneling()) {
            stop()
            return
        }
        val install = ChrootManager.activeInstall(context)
        val route = install?.let { DroidspacesManager.jarvisRoute(context, it) }
        if (route == null) {
            fail("Cannot determine the private Droidspaces NAT route for Jarvis")
            return
        }
        val error = AndroidLocalBridgeServer.instance.startDroidspacesJarvis(context, route.gateway, route.client)
        if (error != null) {
            fail(error)
            return
        }
        gateway = route.gateway.hostAddress
        problem = null
    }

    private fun fail(message: String) {
        stop()
        problem = message
        Log.w("DroidspacesJarvis", message)
    }

    fun stop() {
        AndroidLocalBridgeServer.instance.stopDroidspacesJarvis()
        gateway = null
        problem = null
    }
}
