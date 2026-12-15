package com.garulf.lightstream

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.garulf.lightstream.hue.BridgeCredentials
import com.garulf.lightstream.hue.EntertainmentArea
import com.garulf.lightstream.hue.HueBridge
import com.garulf.lightstream.sync.ColorFader
import com.garulf.lightstream.sync.Phase
import com.garulf.lightstream.sync.ProjectionService
import com.garulf.lightstream.sync.Tuning
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Tab(val label: String) { SYNC("Sync"), BRIDGE("Bridge"), UPDATES("Updates") }
enum class Setup { START, FOUND, MANUAL, LINK, AREAS, FORGET }

class StreamModel(application: Application) : AndroidViewModel(application) {
    private val store = BridgeStore(application)
    private var credentials: BridgeCredentials? = null
    private var task: Job? = null
    var tab by mutableStateOf(Tab.SYNC)
        private set
    var setup by mutableStateOf(Setup.START)
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var address by mutableStateOf("")
        private set
    var found by mutableStateOf(emptyList<String>())
        private set
    var areas by mutableStateOf(emptyList<EntertainmentArea>())
        private set
    var area by mutableStateOf<EntertainmentArea?>(null)
        private set
    var tuning by mutableStateOf(store.tuning)
        private set
    val paired get() = credentials != null

    init {
        ProjectionService.tuning.value = tuning
        work("Checking bridge") {
            val saved = try {
                withContext(Dispatchers.IO) { store.credentials() }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                store.forget()
                throw IOException("Pair again to restore access to your Hue Bridge.")
            }
            if (saved != null) {
                credentials = saved
                address = saved.address
                loadAreas(saved)
            }
        }
    }

    private fun work(label: String, operation: suspend () -> Unit) {
        if (busy != null) return
        message = null
        busy = label
        task = viewModelScope.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = (error as? IOException)?.message ?: "Could not connect. Check your bridge and try again."
            } finally {
                busy = null
            }
        }
    }

    fun navigate(target: Tab, step: Setup = Setup.START) {
        if (busy != null) return
        tab = target
        setup = step
        message = null
    }

    fun back() {
        when {
            busy != null -> task?.cancel()
            setup != Setup.START -> navigate(tab)
            else -> navigate(Tab.SYNC)
        }
    }

    fun discover() = work("Searching your network") {
        found = withContext(Dispatchers.IO) { HueBridge.discover(getApplication()) }
        when (found.size) {
            0 -> message = "No bridge found. Check your network or enter the bridge IP address."
            1 -> chooseAddress(found.first())
            else -> setup = Setup.FOUND
        }
    }

    fun chooseAddress(host: String) {
        address = host
        setup = Setup.LINK
        message = null
    }

    fun pair() = work("Connecting to $address") {
        val connected = withContext(NonCancellable) {
            val result = withContext(Dispatchers.IO) {
                HueBridge.pair(address).also { store.save(it) }
            }
            credentials = result
            address = result.address
            setup = Setup.START
            result
        }
        loadAreas(connected, choose = true)
    }

    fun refresh() = work("Loading Entertainment areas") { credentials?.let { loadAreas(it, choose = true) } }

    private suspend fun loadAreas(connected: BridgeCredentials, choose: Boolean = false) {
        val result = withContext(Dispatchers.IO) { HueBridge(connected).areas() }
        areas = result
        area = result.firstOrNull { it.id == store.areaId }
        when {
            result.isEmpty() -> message = "Create an Entertainment area in the Hue app, then refresh."
            choose || area == null -> setup = Setup.AREAS
        }
    }

    fun select(selected: EntertainmentArea) {
        store.areaId = selected.id
        area = selected
        navigate(Tab.SYNC)
    }

    fun forget() {
        store.forget()
        credentials = null
        area = null
        areas = emptyList()
        address = ""
        navigate(Tab.SYNC)
    }

    fun tune(value: Tuning) {
        tuning = value
        store.tuning = value
        ProjectionService.tuning.value = value
    }

    fun testLights() {
        if (ProjectionService.state.value.phase != Phase.IDLE) return
        val bridge = credentials ?: return
        val selected = area ?: return
        work("Testing lights") {
            withContext(Dispatchers.IO) {
                HueBridge(bridge).start(selected).use { stream ->
                    val fader = ColorFader(selected.channels.size)
                    for (color in intArrayOf(0xff425d, 0x19f7bb, 0x505cff)) {
                        val colors = IntArray(selected.channels.size) { color }
                        repeat(40) {
                            stream.send(fader.next(colors, tuning))
                            delay(40)
                        }
                    }
                }
            }
            message = "Light test complete."
        }
    }

    fun captureFailed() {
        message = "Screen capture needs your approval and a compatible Android TV."
    }
}
