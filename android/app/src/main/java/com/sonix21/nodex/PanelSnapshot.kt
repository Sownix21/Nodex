package com.sonix21.nodex

import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.*

/** A read belongs to the connected workspace and can finish while another tab is visible. */
internal class PanelSnapshot<T> {
    var value by mutableStateOf<T?>(null)
        private set

    var loading by mutableStateOf(false)
        private set

    var error by mutableStateOf("")
        private set

    private var updatedAt = 0L

    fun refresh(scope: CoroutineScope, force: Boolean, read: () -> T) {
        if (
            loading ||
                (!force && value != null && SystemClock.elapsedRealtime() - updatedAt < 15000L)
        )
            return
        loading = true
        error = ""
        scope.launch {
            try {
                value = withContext(Dispatchers.IO) { read() }
                updatedAt = SystemClock.elapsedRealtime()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.localizedMessage ?: "Refresh failed"
            } finally {
                loading = false
            }
        }
    }
}
