package com.garulf.lightstream

import android.Manifest
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garulf.lightstream.sync.ProjectionService
import com.garulf.lightstream.update.AppUpdates

class MainActivity : ComponentActivity() {
    private val model by viewModels<StreamModel>()
    private val capture = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val grant = result.data
        if (result.resultCode == RESULT_OK && grant != null) {
            runCatching { ProjectionService.start(this, grant) }.onFailure { model.captureFailed() }
        } else {
            model.captureFailed()
        }
    }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        requestCapture()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val updates = AppUpdates.get(this)
        setContent {
            val update by updates.state.collectAsStateWithLifecycle()
            val sync by model.sync.state.collectAsStateWithLifecycle()
            Dashboard(model, sync, update, ::startSync, { ProjectionService.stop(this) },
                { updates.performAction(this) }, updates::setAutomatic, updates::setBeta)
        }
    }

    override fun onStart() {
        super.onStart()
        model.sync.connect()
    }

    override fun onStop() {
        model.sync.disconnect()
        super.onStop()
    }

    private fun startSync() {
        model.navigate(Tab.SYNC)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            requestCapture()
        }
    }

    private fun requestCapture() {
        runCatching {
            val manager = checkNotNull(getSystemService(MediaProjectionManager::class.java))
            capture.launch(if (Build.VERSION.SDK_INT >= 34) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            })
        }.onFailure { model.captureFailed() }
    }
}
