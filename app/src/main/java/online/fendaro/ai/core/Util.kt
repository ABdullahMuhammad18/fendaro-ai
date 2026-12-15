package online.fendaro.ai.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = true
    explicitNulls = false
}

object Fmt {
    private val time = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val dayTime = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH)
    private val full = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a", Locale.ENGLISH)
    private val date = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun zone(id: String?): ZoneId = try { ZoneId.of(id ?: "Asia/Karachi") } catch (e: Exception) { ZoneId.of("Asia/Karachi") }

    fun dateTime(epochMs: Long, zoneId: String? = null): String {
        val z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone(zoneId))
        val today = LocalDate.now(z.zone)
        return when (z.toLocalDate()) {
            today -> "Today, " + time.format(z)
            today.plusDays(1) -> "Tomorrow, " + time.format(z)
            today.minusDays(1) -> "Yesterday, " + time.format(z)
            else -> if (z.year == today.year) dayTime.format(z) else full.format(z)
        }
    }

    fun date(epochMs: Long, zoneId: String? = null): String =
        date.format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone(zoneId)))

    fun relative(epochMs: Long): String {
        val diff = System.currentTimeMillis() - epochMs
        val m = diff / 60_000
        return when {
            m < 1 -> "just now"
            m < 60 -> "${m}m ago"
            m < 60 * 24 -> "${m / 60}h ago"
            m < 60 * 24 * 7 -> "${m / (60 * 24)}d ago"
            else -> date(epochMs)
        }
    }

    fun bytes(b: Long): String = when {
        b < 1024 -> "$b B"
        b < 1024 * 1024 -> String.format(Locale.US, "%.0f KB", b / 1024.0)
        b < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / 1024.0 / 1024.0)
        else -> String.format(Locale.US, "%.2f GB", b / 1024.0 / 1024.0 / 1024.0)
    }

    fun clock(hhmm: String): String = try {
        val (h, m) = hhmm.split(":").map { it.trim().toInt() }
        val ampm = if (h < 12) "AM" else "PM"
        val hh = when { h == 0 -> 12; h > 12 -> h - 12; else -> h }
        "%d:%02d %s".format(hh, m, ampm)
    } catch (e: Exception) { hhmm }

    fun minutesBetween(a: Long, b: Long) = ChronoUnit.MINUTES.between(Instant.ofEpochMilli(a), Instant.ofEpochMilli(b))
}

/** Observes whether the phone currently has a validated internet connection. */
class ConnectivityObserver(context: Context) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    fun isOnline(): Boolean {
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    val online: Flow<Boolean> = callbackFlow {
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(isOnline()) }
            override fun onLost(network: Network) { trySend(isOnline()) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(isOnline()) }
        }
        trySend(isOnline())
        val req = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        cm.registerNetworkCallback(req, cb)
        awaitClose { cm.unregisterNetworkCallback(cb) }
    }.distinctUntilChanged()
}

fun String.ellipsize(max: Int): String = if (length <= max) this else take(max - 1).trimEnd() + "…"
