package frb.axeron.adb.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

class WifiReadyGate(
    context: Context,
    private val timeoutMs: Long = 15_000L,
    private val onReady: (Network?) -> Unit,
    private val onFail: () -> Unit
) {

    companion object {
        private const val TAG = "WifiReadyGate"
    }

    private val appContext = context.applicationContext

    private val cm =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val wm =
        appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val handler = Handler(Looper.getMainLooper())

    private val started = AtomicBoolean(false)
    private val done = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return

        Log.d(TAG, "start()")

        if (isWifiLinkUp() || AdbEnvironment.isWifiConnected(appContext)) {
            Log.d(TAG, "Wi-Fi link already up")
            fire(null)
            return
        }

//        val network = cm.activeNetwork
//        if (network == null || !isUsable(network)) {
//            Log.d(TAG, "Fast: No Wi-Fi network available")
//            cleanup()
//            onFail()
//            return
//        }

        runCatching {
            cm.registerDefaultNetworkCallback(callback)
        }.onFailure {
            Log.e(TAG, "registerDefaultNetworkCallback failed", it)
            fail()
            return
        }

        handler.postDelayed({
            if (!done.get()) {
                Log.e(TAG, "timeout")
                fail()
            }
        }, timeoutMs)
    }

    fun stop() {
        done.set(true)
        cleanup()
    }

    private fun fire(network: Network?) {
        if (!done.compareAndSet(false, true)) return

        Log.d(TAG, "fire() network=$network")

        // The process isn't bound to it: adbd is reached on loopback, and a binding outlives
        // the network, after which every socket of the process fails with ENONET (TCP mode's
        // connection to 127.0.0.1 too) until the app is restarted.

        cleanup()
        onReady(network)
    }

    private fun fail() {
        if (!done.compareAndSet(false, true)) return
        cleanup()
        onFail()
    }

    private fun cleanup() {
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
        }
        handler.removeCallbacksAndMessages(null)
    }

    // connectionInfo is deprecated for a NetworkCallback's WifiInfo, which only comes once there
    // is a network; this fast path is for a link that's up before that.
    @Suppress("DEPRECATION")
    private fun isWifiLinkUp(): Boolean {
        val info = wm.connectionInfo ?: return false
        return info.networkId != -1 &&
                info.supplicantState == SupplicantState.COMPLETED
    }

    private fun isUsable(network: Network): Boolean {
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private val callback = object : ConnectivityManager.NetworkCallback() {

        override fun onAvailable(network: Network) {
            Log.d(TAG, "onAvailable($network)")
            if (isUsable(network)) {
                fire(network)
            }
        }

        override fun onCapabilitiesChanged(
            network: Network,
            caps: NetworkCapabilities
        ) {
            Log.d(TAG, "onCapabilitiesChanged($network, $caps)")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                fire(network)
            }
        }

        override fun onUnavailable() {
            Log.w(TAG, "onUnavailable()")
            fail()
        }

        override fun onLost(network: Network) {
            Log.w(TAG, "onLost($network)")
            fail()
        }
    }
}
