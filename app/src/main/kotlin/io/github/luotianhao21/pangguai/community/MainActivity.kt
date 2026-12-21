package io.github.luotianhao21.pangguai.community

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.luotianhao21.pangguai.community.app.PangGuaiApplication
import io.github.luotianhao21.pangguai.community.app.PangGuaiViewModel
import io.github.luotianhao21.pangguai.community.app.ScannerCameraPreview
import io.github.luotianhao21.pangguai.community.app.wantsLiveCamera
import io.github.luotianhao21.pangguai.community.ui.PangGuaiApp

/**
 * Production entry point.
 *
 * The state comes from [PangGuaiViewModel] (repositories + upstream gateway + sync), and the
 * camera surface is a real CameraX/ZXing preview. There is no demo/offline fixture path here.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val container = (application as PangGuaiApplication).container
        container.androidHost.attach(this)
        // Back closes the captcha overlay first; the page itself keeps working afterwards.
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (container.androidHost.cancelLoginCaptcha()) return
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            },
        )
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                PangGuaiViewModel(container) as T
        }

        setContent {
            val viewModel: PangGuaiViewModel = viewModel(factory = factory)
            val state by viewModel.state.collectAsStateWithLifecycle()
            PangGuaiApp(
                state = state,
                actions = viewModel,
                cameraPreview = {
                    if (state.scan.wantsLiveCamera() || state.scan.albumBusy) {
                        ScannerCameraPreview(
                            scan = state.scan,
                            actions = viewModel,
                            onDecoded = viewModel::onQrDecoded,
                        )
                    }
                },
            )
        }
    }

    override fun onDestroy() {
        (application as? PangGuaiApplication)?.container?.androidHost?.detach(this)
        super.onDestroy()
    }
}
