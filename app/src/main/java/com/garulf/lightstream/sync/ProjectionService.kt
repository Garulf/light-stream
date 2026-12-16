package com.garulf.lightstream.sync

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import com.garulf.lightstream.BridgePairing
import com.garulf.lightstream.BridgeStore
import com.garulf.lightstream.MainActivity
import com.garulf.lightstream.R
import com.garulf.lightstream.hue.HueBridge
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProjectionService : Service() {
    companion object {
        private const val CHANNEL = "sync"
        private const val STOP = "com.garulf.lightstream.STOP"
        private const val GRANT = "projection"
        private const val PAIRING = "pairing"
        private const val AREA = "area"

        fun start(context: Context, grant: Intent) {
            // SharedPreferences is process-local. Send the encrypted pairing, never the Hue keys.
            val store = BridgeStore(context)
            context.startForegroundService(Intent(context, ProjectionService::class.java)
                .putExtra(GRANT, grant)
                .putExtra(PAIRING, store.encryptedPairing)
                .putExtra(AREA, store.areaId)
                .putExtras(store.tuning.toBundle()))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ProjectionService::class.java).setAction(STOP))
        }
    }

    private val scope = CoroutineScope(Dispatchers.Main.immediate + Job())
    private val endpoint = SyncEndpoint()
    private var job: Job? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() = finishSession()
    }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) finishSession()
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    override fun onBind(intent: Intent) = endpoint.binder

    override fun onUnbind(intent: Intent): Boolean {
        endpoint.detach()
        return false
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            finishSession()
            return START_NOT_STICKY
        }
        if (job != null) return START_NOT_STICKY
        endpoint.state = SyncState(Phase.STARTING)
        job = scope.launch(start = CoroutineStart.LAZY) {
            var error: String? = null
            try {
                val notification = notification()
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                } else {
                    startForeground(1, notification)
                }
                val config = requireNotNull(intent?.extras)
                val grant = requireNotNull(config.getParcelable<Intent>(GRANT))
                endpoint.tuning = config.tuning()
                val manager = checkNotNull(getSystemService(MediaProjectionManager::class.java))
                val capture = checkNotNull(manager.getMediaProjection(Activity.RESULT_OK, grant))
                projection = capture
                capture.registerCallback(callback, Handler(Looper.getMainLooper()))
                stream(capture, config.getString(PAIRING), config.getString(AREA))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (e as? IOException)?.message ?: "Could not capture this screen. Try starting sync again."
            } finally {
                releaseCapture()
                job = null
                endpoint.state = SyncState(error = error ?: endpoint.state.error)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        job?.start()
        return START_NOT_STICKY
    }

    private suspend fun stream(capture: MediaProjection, pairing: String?, areaId: String?) = withContext(Dispatchers.IO) {
        if (pairing == null) throw IOException("Connect your Hue Bridge first.")
        val bridge = HueBridge(BridgePairing.decrypt(pairing))
        val area = bridge.areas().firstOrNull { it.id == areaId }
            ?: throw IOException("Choose an Entertainment area on the Bridge tab.")
        val sampler = ScreenColors(area.channels.map { Zone(it.x, it.z) })
        val fader = ColorFader(area.channels.size)
        currentCoroutineContext().ensureActive()
        val latest = AtomicReference<IntArray?>()
        withContext(Dispatchers.Main) { openDisplay(capture, sampler, latest) }
        bridge.start(area).use { stream ->
            currentCoroutineContext().ensureActive()
            val monitor = launch {
                while (isActive) {
                    delay(5_000)
                    if (!stream.ownsArea()) throw IOException("The bridge ended this sync session.")
                }
            }
            val start = SystemClock.elapsedRealtime()
            var live = false
            try {
                while (isActive) {
                    val frame = latest.get()
                    if (frame != null) {
                        stream.send(fader.next(frame, endpoint.tuning))
                        if (!live) {
                            withContext(Dispatchers.Main) { endpoint.state = SyncState(Phase.LIVE) }
                            live = true
                        }
                    } else if (SystemClock.elapsedRealtime() - start > 5_000) {
                        throw IOException("No screen frames received. Check screen capture support on this TV.")
                    }
                    delay(40)
                }
            } finally {
                monitor.cancel()
            }
        }
    }

    private fun openDisplay(capture: MediaProjection, sampler: ScreenColors, latest: AtomicReference<IntArray?>) {
        val metrics = resources.displayMetrics
        val width = 160
        val height = (width * metrics.heightPixels / metrics.widthPixels).coerceIn(1, 160)
        val worker = HandlerThread("Screen colors").apply { start() }
        thread = worker
        val source = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        reader = source
        source.setOnImageAvailableListener({ images ->
            try {
                images.acquireLatestImage()?.use { frame ->
                    val plane = frame.planes.first()
                    latest.set(sampler.sample(plane.buffer, frame.width, frame.height, plane.rowStride, plane.pixelStride))
                }
            } catch (_: RuntimeException) {
                scope.launch { finishSession("Screen capture stopped. Start sync to try again.") }
            }
        }, Handler(worker.looper))
        display = checkNotNull(capture.createVirtualDisplay(
            "Light Stream", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, source.surface, null, null,
        ))
    }

    private fun finishSession(error: String? = null) {
        if (endpoint.state.phase == Phase.STOPPING) return
        if (job == null) {
            stopSelf()
            return
        }
        endpoint.state = SyncState(Phase.STOPPING, error)
        releaseCapture()
        job?.cancel()
    }

    private fun releaseCapture() {
        projection?.unregisterCallback(callback)
        display?.release()
        display = null
        val source = reader
        reader = null
        thread?.let { worker ->
            Handler(worker.looper).post { source?.close() }
            worker.quitSafely()
        }
        thread = null
        projection?.stop()
        projection = null
    }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        scope.cancel()
        releaseCapture()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val notifications = checkNotNull(getSystemService(NotificationManager::class.java))
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Light sync", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, ProjectionService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_sync)
            .setContentTitle("Light Stream is syncing")
            .setContentText("Screen colors are sent to your Hue Bridge.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop sync", stop).build())
            .build()
    }
}
