package com.sentup.android.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.media3.datasource.HttpDataSource
import java.net.Inet4Address

/**
 * Why YouTube refused a playback, when the refusal is about the connection
 * rather than the video.
 *
 * These are the verdicts nothing inside the app can fix. A fresh visitorData
 * has already been tried by the time one reaches the screen (the bot-check
 * verdict is only armed after a remint was refused, and a googlevideo 403 has
 * already been through one re-resolve); what fixes them is a different address,
 * which is the user's to get. So they get advice about their network rather
 * than a message and a Retry that fails the same way.
 */
enum class ConnectionRefusal {
    /** `/player` refused a fresh identity: "Sign in to confirm you're not a bot". */
    BOT_CHECK,

    /** HTTP 429, or a playback failure while [YouTubeRateLimit] is holding. */
    RATE_LIMITED,

    /** googlevideo answered 403 to URLs re-resolved under a fresh identity. */
    STREAM_REFUSED,
}

/** The network the advice is for; the fix differs for each. */
enum class NetworkKind { MOBILE, WIFI, VPN, OTHER }

data class ConnectionAdvice(val refusal: ConnectionRefusal, val network: NetworkKind)

/**
 * Resolution error carrying structured classification so [connectionAdviceFor]
 * never mislabels a genuine geo-block or generic timeout as a VPN bot check.
 */
class StreamResolutionException(
    message: String,
    val isBotCheck: Boolean = false,
    val isGeoBlocked: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Advice for [error], or null when it is an ordinary failure that must keep its
 * own message - an unavailable or private video, a geo-block, a decoder error,
 * or being offline, where "change network" would be wrong.
 */
fun connectionAdviceFor(context: Context, error: Throwable): ConnectionAdvice? {
    if (generateSequence(error) { it.cause }.take(8).any {
            it is java.net.SocketTimeoutException || it is kotlinx.coroutines.TimeoutCancellationException
        }
    ) {
        return null
    }
    val network = currentNetworkKind(context) ?: return null
    val status = httpStatusOf(error)
    val refusal = when {
        error is StreamResolutionException -> when {
            error.isGeoBlocked -> return null
            error.isBotCheck -> ConnectionRefusal.BOT_CHECK
            status == 429 || YouTubeRateLimit.isHeld() -> ConnectionRefusal.RATE_LIMITED
            status == 403 -> ConnectionRefusal.STREAM_REFUSED
            else -> return null
        }
        status == 429 || YouTubeRateLimit.isHeld() -> ConnectionRefusal.RATE_LIMITED
        status == 403 -> ConnectionRefusal.STREAM_REFUSED
        YouTubeRepository.isBotCheckVerdictActive() -> ConnectionRefusal.BOT_CHECK
        else -> return null
    }
    return ConnectionAdvice(refusal, network)
}

/** True when Android's active default network rides over a VPN transport. */
fun isVpnActive(context: Context): Boolean {
    val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return false
    val caps = manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
}

/** The HTTP status behind a Media3 source failure, if there was one. */
private fun httpStatusOf(error: Throwable): Int? = httpFailureOf(error)?.responseCode

/**
 * The URL a Media3 HTTP status failure was for, so a refusal can be traced to
 * the visitorData that signed it (`refreshVisitorDataAfterPlaybackFailure`).
 */
fun httpFailureUrl(error: Throwable): String? {
    // A Java field, so null on an exception built without a DataSpec.
    val dataSpec: androidx.media3.datasource.DataSpec? = httpFailureOf(error)?.dataSpec
    return dataSpec?.uri?.toString()
}

private fun httpFailureOf(error: Throwable): HttpDataSource.InvalidResponseCodeException? =
    generateSequence(error) { it.cause }
        .take(8)
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()

/**
 * The kind of the default network, or null when there is none with internet.
 * A VPN is checked first: it rides on Wi-Fi or mobile data, but its address is
 * the one YouTube sees, and the fix is the VPN's.
 */
fun currentNetworkKind(context: Context): NetworkKind? {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val capabilities = manager.getNetworkCapabilities(manager.activeNetwork ?: return null)
        ?: return null
    if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return null
    return when {
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkKind.VPN
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkKind.MOBILE
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkKind.WIFI
        else -> NetworkKind.OTHER
    }
}

/**
 * Calls [onChanged] once for each new validated default network after [start].
 *
 * This is what makes the advice worth following: a user who toggles airplane
 * mode or switches to mobile data comes back to a video that is already
 * retrying, not to a Retry button. Every one of those paths ends in a new
 * default network - airplane mode and a Wi-Fi rejoin included, since Android
 * gives a reconnected network a new id - so a changed [Network] is the signal,
 * and waiting for VALIDATED keeps the retry off a network that cannot reach
 * anything yet. The callback registered on start reports the current network
 * first; that is the baseline and is ignored.
 *
 * [onChanged] runs on ConnectivityManager's thread.
 */
class NetworkChangeWatcher(context: Context, private val onChanged: () -> Unit) {
    private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var callback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var current: Network? = null

    @Volatile
    private var currentIsVpn: Boolean = false

    @Volatile
    private var currentLinkSignature: String = ""

    @Volatile
    private var lastTriggerAtMs: Long = 0L

    private val pendingNotify = Runnable {
        lastTriggerAtMs = android.os.SystemClock.elapsedRealtime()
        onChanged()
    }

    private fun scheduleChanged() {
        mainHandler.removeCallbacks(pendingNotify)
        val elapsedSinceLast = android.os.SystemClock.elapsedRealtime() - lastTriggerAtMs
        val delayMs = maxOf(DEBOUNCE_MS, MIN_TRIGGER_INTERVAL_MS - elapsedSinceLast)
        mainHandler.postDelayed(pendingNotify, delayMs)
    }

    fun start() {
        if (callback != null || manager == null) return
        val active = manager.activeNetwork
        current = active
        currentIsVpn = active
            ?.let { manager.getNetworkCapabilities(it) }
            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        currentLinkSignature = active
            ?.let { manager.getLinkProperties(it) }
            ?.let(::linkSignature)
            .orEmpty()

        val watch = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = manager.getNetworkCapabilities(network) ?: return
                if (!VpnResilientNetwork.isNetworkUsable(caps)) return
                val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                if (network == current && isVpn == currentIsVpn) return
                current = network
                currentIsVpn = isVpn
                currentLinkSignature = manager.getLinkProperties(network)?.let(::linkSignature).orEmpty()
                scheduleChanged()
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (!VpnResilientNetwork.isNetworkUsable(capabilities)) return
                val isVpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                if (network == current && isVpn == currentIsVpn) return
                current = network
                currentIsVpn = isVpn
                currentLinkSignature = manager.getLinkProperties(network)?.let(::linkSignature).orEmpty()
                scheduleChanged()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                val sig = linkSignature(linkProperties)
                if (sig.isBlank() || (network == current && sig == currentLinkSignature)) return
                val caps = manager.getNetworkCapabilities(network) ?: return
                if (!VpnResilientNetwork.isNetworkUsable(caps)) return
                current = network
                currentIsVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                currentLinkSignature = sig
                scheduleChanged()
            }

            override fun onLost(network: Network) {
                if (network == current) {
                    current = null
                    currentLinkSignature = ""
                }
            }
        }
        // A registration can throw at the per-app callback limit; losing the
        // auto-retry must not lose the advice.
        if (runCatching { manager.registerDefaultNetworkCallback(watch) }.isSuccess) callback = watch
    }

    private fun linkSignature(lp: LinkProperties): String = buildString {
        append(lp.interfaceName.orEmpty())
        append('|')
        // Ignore transient link-local IPv6 addresses and DNS reordering from VPN rekeys.
        lp.linkAddresses
            .asSequence()
            .map { it.address }
            .filter { !it.isLinkLocalAddress }
            .sortedBy { if (it is Inet4Address) 0 else 1 }
            .mapNotNull { it.hostAddress }
            .sorted()
            .forEach { append(it).append(',') }
    }

    fun stop() {
        mainHandler.removeCallbacks(pendingNotify)
        val watch = callback ?: return
        callback = null
        runCatching { manager?.unregisterNetworkCallback(watch) }
    }

    private companion object {
        const val DEBOUNCE_MS = 1_500L
        const val MIN_TRIGGER_INTERVAL_MS = 4_000L
    }
}
