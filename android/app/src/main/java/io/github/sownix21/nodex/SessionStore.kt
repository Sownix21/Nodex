package io.github.sownix21.nodex

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jcraft.jsch.Session
import kotlinx.coroutines.*

/** Owns SSH transports independently of screens and Android configuration changes. */
class SessionStore : ViewModel() {
    class Link(val host: Host) {
        var session by mutableStateOf<Session?>(null)
        var status by mutableStateOf("Connecting")
        var error by mutableStateOf("")
        var review by mutableStateOf<IdentityReview?>(null)
        var samples by mutableStateOf(emptyList<Sample>())
        var metricsError by mutableStateOf("")
        var job: Job? = null
    }

    val links = mutableStateMapOf<String, Link>()
    val alerts = mutableStateListOf<String>()
    var foreground = true
    var keepAlive by mutableStateOf(false)
    var tmux by mutableStateOf(false)
    var pollSeconds = 5
    var threshold = 90

    private fun record(line: String) {
        alerts.add(0, java.text.DateFormat.getTimeInstance().format(java.util.Date()) + "  " + line)
        if (alerts.size > 60) alerts.removeAt(alerts.lastIndex)
    }

    fun open(host: Host, pin: String?, fresh: Boolean = false) {
        val old = links[host.id]
        if (!fresh && old?.host == host && old.job?.isActive == true) return
        close(host.id)
        val link = Link(host)
        links[host.id] = link
        link.job =
            viewModelScope.launch {
                var retries = 0
                var previouslyConnected = false
                while (isActive) {
                    var transport: Session? = null
                    try {
                        link.status = if (retries == 0) "Connecting" else "Reconnecting"
                        withContext(Dispatchers.IO) { transport = connect(host, pin) }
                        val live = requireNotNull(transport)
                        link.session = live
                        link.status = "Online"
                        link.error = ""
                        link.samples = emptyList()
                        if (retries > 0) record(host.name + " reconnected")
                        previouslyConnected = true
                        var previous: Sample? = null
                        var high = false
                        while (isActive && live.isConnected) {
                            if (!foreground) {
                                previous = null
                                delay(750)
                                continue
                            }
                            try {
                                val point =
                                    withContext(Dispatchers.IO) { readSample(live, previous) }
                                link.samples = (link.samples + point).takeLast(60)
                                previous = point
                                retries = 0
                                link.metricsError = ""
                                val nowHigh =
                                    listOfNotNull(point.cpu, point.ram, point.disk).any {
                                        it >= threshold
                                    }
                                if (nowHigh && !high)
                                    record(host.name + " crossed " + threshold + "% usage")
                                high = nowHigh
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                link.metricsError = e.message ?: "Metrics unavailable"
                                previous = null
                            }
                            delay(pollSeconds * 1000L)
                        }
                        error("SSH connection closed")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IdentityReview) {
                        link.review = e
                        link.status = "Verify identity"
                        return@launch
                    } catch (e: Exception) {
                        link.error = e.message ?: "SSH connection failed"
                        if (
                            !previouslyConnected ||
                                retries >= 3 ||
                                link.error.contains("Auth fail", true)
                        ) {
                            link.status = "Offline"
                            return@launch
                        }
                        if (retries == 0) record(host.name + " disconnected")
                        retries++
                    } finally {
                        link.session = null
                        withContext(NonCancellable + Dispatchers.IO) { transport?.disconnect() }
                    }
                    link.status = "Reconnecting"
                    delay(1000L shl retries)
                }
            }
    }

    fun close(id: String) {
        links.remove(id)?.job?.cancel()
    }

    override fun onCleared() {
        links.values.forEach { it.job?.cancel() }
    }
}
