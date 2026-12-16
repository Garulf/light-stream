package com.garulf.lightstream.sync

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.garulf.lightstream.BridgeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncConnectionTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val name get() = ComponentName(context, ProjectionService::class.java)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun captureRunsInAPrivateProcessWithAnEncryptedSettingsSnapshot() {
        val info = context.packageManager.getServiceInfo(name, 0)
        assertEquals("${context.packageName}:sync", info.processName)
        assertFalse(info.exported)
        context.getSharedPreferences("bridge", Context.MODE_PRIVATE).edit()
            .putString("pairing", "encrypted-pairing").apply()
        val store = BridgeStore(context)
        store.areaId = "first"
        store.tuning = Tuning(40, Response.CALM)
        ProjectionService.start(context, Intent("grant"))

        val start = shadowOf(RuntimeEnvironment.getApplication()).nextStartedService
        store.areaId = "second"
        assertEquals(name, start.component)
        assertEquals("encrypted-pairing", start.getStringExtra("pairing"))
        assertEquals("first", start.getStringExtra("area"))
        assertEquals(Tuning(40, Response.CALM), start.extras!!.tuning())
    }

    @Test fun reopeningDashboardPicksUpLiveSessionAndKeepsTuning() {
        val endpoint = SyncEndpoint()
        val first = SyncConnection(context)
        first.onServiceConnected(name, endpoint.binder)
        endpoint.state = SyncState(Phase.STARTING)
        idle()
        assertEquals(Phase.STARTING, first.state.value.phase)

        val tuning = Tuning(35, Response.FAST)
        BridgeStore(context).tuning = tuning
        first.tune(tuning)
        idle()
        assertEquals(tuning, endpoint.tuning)
        endpoint.detach()
        endpoint.state = SyncState(Phase.LIVE)
        idle()
        assertEquals(Phase.STARTING, first.state.value.phase)

        val reopened = SyncConnection(context)
        reopened.onServiceConnected(name, endpoint.binder)
        idle()
        assertEquals(Phase.LIVE, reopened.state.value.phase)
        assertEquals(tuning, endpoint.tuning)
        endpoint.state = SyncState(Phase.STOPPING)
        idle()
        assertEquals(Phase.STOPPING, reopened.state.value.phase)
        endpoint.state = SyncState(error = "Bridge disconnected")
        idle()
        assertEquals(endpoint.state, reopened.state.value)
        reopened.onServiceDisconnected(name)
        assertEquals(SyncState(), reopened.state.value)
    }

    @Test fun boundServiceAcceptsAnotherStartAfterAFailedGrant() {
        val controller = Robolectric.buildService(ProjectionService::class.java).create()
        val service = controller.get()
        val phases = mutableListOf<Phase>()
        val listener = Messenger(Handler(Looper.getMainLooper()) { message ->
            phases.add(Phase.entries[message.what])
            true
        })
        Messenger(service.onBind(Intent())).send(Message.obtain().apply {
            replyTo = listener
            data = Tuning().toBundle()
        })
        idle()
        repeat(2) {
            service.onStartCommand(Intent(), 0, it + 1)
            idle()
        }
        assertEquals(listOf(Phase.IDLE, Phase.STARTING, Phase.IDLE, Phase.STARTING, Phase.IDLE), phases)
        controller.destroy()
    }
}
