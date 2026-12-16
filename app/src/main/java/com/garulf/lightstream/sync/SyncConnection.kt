package com.garulf.lightstream.sync

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import com.garulf.lightstream.BridgeStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Phase { IDLE, STARTING, LIVE, STOPPING }
data class SyncState(val phase: Phase = Phase.IDLE, val error: String? = null)

internal fun Tuning.toBundle() = Bundle().apply {
    putInt("brightness", brightness)
    putString("response", response.name)
}

internal fun Bundle.tuning() = Tuning(getInt("brightness"), Response.valueOf(getString("response")!!))

private fun Messenger.deliver(message: Message): Boolean = try {
    send(message)
    true
} catch (_: RemoteException) {
    false
}

internal class SyncConnection(private val context: Context) : ServiceConnection {
    private val current = MutableStateFlow(SyncState())
    val state = current.asStateFlow()
    private var service: Messenger? = null
    private val updates = Messenger(Handler(Looper.getMainLooper()) { message ->
        current.value = SyncState(Phase.entries[message.what], message.data.getString("error"))
        true
    })

    fun connect() {
        context.bindService(Intent(context, ProjectionService::class.java), this, Context.BIND_AUTO_CREATE)
    }

    fun disconnect() {
        context.unbindService(this)
        service = null
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        service = Messenger(binder)
        tune(BridgeStore(context).tuning)
    }

    override fun onServiceDisconnected(name: ComponentName) {
        service = null
        current.value = SyncState()
    }

    fun tune(value: Tuning) {
        service?.deliver(Message.obtain().apply {
            replyTo = updates
            data = value.toBundle()
        })
    }
}

internal class SyncEndpoint {
    private var dashboard: Messenger? = null
    @Volatile var tuning = Tuning()
    var state = SyncState()
        set(value) {
            field = value
            publish()
        }

    val binder = Messenger(Handler(Looper.getMainLooper()) { message ->
        tuning = message.data.tuning()
        dashboard = message.replyTo
        publish()
        true
    }).binder

    fun detach() {
        dashboard = null
    }

    private fun publish() {
        val message = Message.obtain().apply {
            what = state.phase.ordinal
            data.putString("error", state.error)
        }
        if (dashboard?.deliver(message) == false) detach()
    }
}
