package com.velocityx.app.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicLong

data class DualBoostStatus(
    val enabled: Boolean = false,
    val wifiReady: Boolean = false,
    val cellularReady: Boolean = false,
    val cellularBytesUsed: Long = 0L,
    val cellularCapBytes: Long = 500L * 1024L * 1024L,
    val note: String = "Off"
) {
    val isDualActive: Boolean
        get() = enabled && wifiReady && cellularReady && cellularBytesUsed < cellularCapBytes
}

/**
 * Manages an optional secondary cellular OkHttpClient for simultaneous Wi-Fi + 5G/4G
 * chunk boosting using Android's ConnectivityManager.requestNetwork.
 */
class DualNetworkBooster(context: Context) {

    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var cellularCallback: ConnectivityManager.NetworkCallback? = null
    private var wifiCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile private var wifiNetwork: Network? = null
    @Volatile private var cellularNetwork: Network? = null
    @Volatile private var wifiClient: OkHttpClient? = null
    @Volatile private var cellularClient: OkHttpClient? = null
    @Volatile private var enabledFlag: Boolean = false

    private val cellularBytesUsed = AtomicLong(0L)
    @Volatile private var cellularCapBytes: Long = 500L * 1024L * 1024L

    private val _status = MutableStateFlow(DualBoostStatus())
    val status: StateFlow<DualBoostStatus> = _status.asStateFlow()

    fun configure(enabled: Boolean, mobileCapMb: Int) {
        cellularCapBytes = mobileCapMb.coerceIn(50, 50_000).toLong() * 1024L * 1024L
        if (enabled == enabledFlag) {
            emitStatus()
            return
        }
        enabledFlag = enabled
        if (enabled) {
            startRequests()
        } else {
            stopRequests()
        }
        emitStatus()
    }

    fun resetMobileUsage() {
        cellularBytesUsed.set(0L)
        emitStatus()
    }

    fun recordCellularBytes(delta: Long) {
        if (delta <= 0L) return
        val used = cellularBytesUsed.addAndGet(delta)
        if (used >= cellularCapBytes) {
            emitStatus()
        }
    }

    /**
     * Returns the secondary cellular-bound client when Dual Boost is active and under cap,
     * otherwise null so the engine uses the primary client.
     */
    fun getCellularClientIfActive(): OkHttpClient? {
        if (!enabledFlag) return null
        if (cellularBytesUsed.get() >= cellularCapBytes) return null
        return cellularClient
    }

    fun getWifiClientIfActive(): OkHttpClient? {
        if (!enabledFlag) return null
        return wifiClient
    }

    private fun startRequests() {
        val manager = cm ?: return
        runCatching {
            val wifiReq = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val wCb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    wifiNetwork = network
                    wifiClient = HttpClientProvider.createClient(network.socketFactory)
                    emitStatus()
                }

                override fun onLost(network: Network) {
                    if (wifiNetwork == network) {
                        wifiNetwork = null
                        wifiClient = null
                        emitStatus()
                    }
                }
            }
            wifiCallback = wCb
            manager.requestNetwork(wifiReq, wCb)
        }

        runCatching {
            val cellReq = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cCb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    cellularNetwork = network
                    cellularClient = HttpClientProvider.createClient(network.socketFactory)
                    emitStatus()
                }

                override fun onLost(network: Network) {
                    if (cellularNetwork == network) {
                        cellularNetwork = null
                        cellularClient = null
                        emitStatus()
                    }
                }
            }
            cellularCallback = cCb
            manager.requestNetwork(cellReq, cCb)
        }
    }

    private fun stopRequests() {
        val manager = cm
        wifiCallback?.let { runCatching { manager?.unregisterNetworkCallback(it) } }
        cellularCallback?.let { runCatching { manager?.unregisterNetworkCallback(it) } }
        wifiCallback = null
        cellularCallback = null
        wifiNetwork = null
        cellularNetwork = null
        wifiClient = null
        cellularClient = null
    }

    private fun emitStatus() {
        val w = wifiNetwork != null
        val c = cellularNetwork != null
        val used = cellularBytesUsed.get()
        val note = when {
            !enabledFlag -> "Off"
            used >= cellularCapBytes -> "Mobile data cap reached — Wi-Fi only"
            w && c -> "ACTIVE: Wi-Fi + Mobile Data bonded"
            w && !c -> "Wi-Fi ready — waiting for mobile radio"
            !w && c -> "Mobile data only (no Wi-Fi)"
            else -> "Waiting for networks..."
        }
        _status.value = DualBoostStatus(
            enabled = enabledFlag,
            wifiReady = w,
            cellularReady = c,
            cellularBytesUsed = used,
            cellularCapBytes = cellularCapBytes,
            note = note
        )
    }
}
