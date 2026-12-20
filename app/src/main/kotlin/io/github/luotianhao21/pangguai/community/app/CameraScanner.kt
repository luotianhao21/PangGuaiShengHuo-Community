package io.github.luotianhao21.pangguai.community.app

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import io.github.luotianhao21.pangguai.community.core.log.PgLogger
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.model.ScanPhase
import io.github.luotianhao21.pangguai.community.ui.model.ScanState
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Real camera surface handed to `ui.PangGuaiApp(cameraPreview = ...)`.
 *
 * - CameraX [Preview] + [ImageAnalysis] with ZXing decoding of the Y plane (no Play Services
 *   dependency, so the APK stays installable without GMS);
 * - decode throttled to ~3 frames/second and stopped once a result is pending;
 * - album fallback: picks an image and decodes it with the same reader;
 * - failures are reported through [PangGuaiActions.reportCameraUnavailable] instead of a silent
 *   black box.
 */
@Composable
fun ScannerCameraPreview(
    scan: ScanState,
    actions: PangGuaiActions,
    onDecoded: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val reader = remember { MultiFormatReader() }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val lastDecodeAt = remember { AtomicLong(0L) }
    val busy = remember { AtomicBoolean(false) }
    // Only a successfully bound camera may be asked to toggle the torch; emulators without a
    // camera never bind, so this stays null and every torch request is a no-op.
    val boundCamera = remember { androidx.compose.runtime.mutableStateOf<androidx.camera.core.Camera?>(null) }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) actions.reportCameraUnavailable("相机权限被拒绝")
        else actions.startScan()
    }

    val albumLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri == null) {
            actions.retryScan()
            return@rememberLauncherForActivityResult
        }
        val text = decodeUri(context, uri, reader)
        if (text.isNullOrBlank()) {
            actions.reportCameraUnavailable("图片中未识别到二维码，请换一张更清晰的图片")
        } else {
            onDecoded(text)
        }
    }

    LaunchedEffect(Unit) {
        permissionLauncher.launch(android.Manifest.permission.CAMERA)
    }

    // Album pick is requested by the UI through `pickScanImage`.
    LaunchedEffect(scan.albumBusy) {
        if (scan.albumBusy) albumLauncher.launch("image/*")
    }

    DisposableEffect(Unit) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null

        providerFuture.addListener({
            val cameraProvider = runCatching { providerFuture.get() }.getOrNull()
            if (cameraProvider == null) {
                actions.reportCameraUnavailable("相机初始化失败")
                return@addListener
            }
            provider = cameraProvider
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            var camera: androidx.camera.core.Camera? = null
            analysis.setAnalyzer(executor) { image ->
                val now = System.currentTimeMillis()
                if (busy.get() || now - lastDecodeAt.get() < DECODE_INTERVAL_MS) {
                    image.close()
                    return@setAnalyzer
                }
                lastDecodeAt.set(now)
                busy.set(true)
                try {
                    val text = decodeImageProxy(image, reader)
                    if (!text.isNullOrBlank()) onDecoded(text)
                } finally {
                    busy.set(false)
                    image.close()
                }
            }
            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
            } catch (error: Exception) {
                PgLogger.w("scan", "camera bind failed: ${error.javaClass.simpleName}")
                actions.reportCameraUnavailable("无法启动相机：${error.message ?: "未知原因"}")
            }
            camera?.let { bound ->
                boundCamera.value = bound
                bound.cameraInfo.torchState.observe(lifecycleOwner) { /* torch state is UI-owned */ }
            }
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            boundCamera.value = null
            runCatching { provider?.unbindAll() }
            executor.shutdown()
        }
    }

    // Torch is applied to the already-bound camera only. Never re-acquire the provider here:
    // on a device with no camera that call throws InitializationException before the UI can fall
    // back to album mode.
    LaunchedEffect(scan.torchOn) {
        val camera = boundCamera.value ?: return@LaunchedEffect
        // `hasFlashUnit()` is the public CameraInfo API for a torch/flash unit.
        val hasTorch = runCatching { camera.cameraInfo.hasFlashUnit() }.getOrDefault(false)
        if (!canToggleTorch(bound = true, hasTorch = hasTorch)) return@LaunchedEffect
        runCatching { camera.cameraControl.enableTorch(scan.torchOn) }
            .onFailure { error ->
                PgLogger.w("scan", "torch toggle failed: ${error.javaClass.simpleName}")
            }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
    }
}

private const val DECODE_INTERVAL_MS = 300L

private fun decodeImageProxy(image: ImageProxy, reader: MultiFormatReader): String? = runCatching {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val data = ByteArray(buffer.remaining())
    buffer.get(data)
    val source = PlanarYUVLuminanceSource(
        data,
        image.width,
        image.height,
        0,
        0,
        image.width,
        image.height,
        false,
    )
    reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))?.text
}.getOrNull()

private fun decodeUri(
    context: android.content.Context,
    uri: Uri,
    reader: MultiFormatReader,
): String? = runCatching {
    val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        ?: return null
    val width = bitmap.width
    val height = bitmap.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val source = RGBLuminanceSource(width, height, pixels)
    reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))?.text
}.getOrNull()

/** Whether the scan surface should show the live camera (vs. the album/error hint). */
fun ScanState.wantsLiveCamera(): Boolean =
    phase == ScanPhase.Scanning || phase == ScanPhase.RequestingPermission

/**
 * Torch may only be toggled on a camera that actually bound and reports a torch unit.
 * Pulled out as a pure function so the no-camera path stays testable on the JVM.
 */
fun canToggleTorch(bound: Boolean, hasTorch: Boolean): Boolean = bound && hasTorch
