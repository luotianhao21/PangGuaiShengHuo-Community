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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import io.github.luotianhao21.pangguai.community.core.log.PgLogger
import io.github.luotianhao21.pangguai.community.domain.qr.CropRect
import io.github.luotianhao21.pangguai.community.domain.qr.LumaPlane
import io.github.luotianhao21.pangguai.community.domain.qr.QrDecoder
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.model.ScanPhase
import io.github.luotianhao21.pangguai.community.ui.model.ScanState
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Real camera surface handed to `ui.PangGuaiApp(cameraPreview = ...)`.
 *
 * - CameraX [Preview] + [ImageAnalysis] with ZXing decoding of the Y plane (no Play Services
 *   dependency, so the APK stays installable without GMS);
 * - decode throttled to ~3 frames/second and stopped once a result is pending;
 * - album fallback: picks an image, downsamples it off the main thread and uses the same decoder;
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

    val executor = remember { Executors.newSingleThreadExecutor() }
    // Album decoding runs here; leaving the screen cancels it automatically.
    val scope = rememberCoroutineScope()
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
        // Decoding a full-resolution photo on the main thread is an ANR/OOM waiting to happen.
        scope.launch {
            val text = withContext(Dispatchers.IO) { decodeUri(context, uri) }
            if (text.isNullOrBlank()) {
                actions.reportCameraUnavailable("图片中未识别到二维码，请换一张更清晰的图片")
            } else {
                onDecoded(text)
            }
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
                    val text = decodeImageProxy(image)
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

/**
 * Hands the camera frame to [QrDecoder] with its real strides and crop rectangle.
 *
 * The previous implementation treated the Y buffer as `width * height` packed bytes, which shifts
 * every row once CameraX pads the stride and silently breaks decoding on most devices.
 */
private fun decodeImageProxy(image: ImageProxy): String? = runCatching {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    // Copy from the buffer's current position. `data[0]` is the first usable Y byte, so the
    // packed plane starts at offset 0 regardless of that position; row padding is still described
    // by the original rowStride between rows.
    val data = ByteArray(buffer.remaining())
    buffer.get(data)
    val crop = runCatching {
        image.cropRect?.let { CropRect(it.left, it.top, it.width(), it.height()) }
    }.getOrNull()
    QrDecoder.decodeLuma(
        LumaPlane(
            data = data,
            width = image.width,
            height = image.height,
            rowStride = plane.rowStride,
            pixelStride = plane.pixelStride,
            offset = 0,
            crop = crop,
        ),
        level = QrDecoder.Level.QUICK,
    )
}.getOrNull()

/**
 * Album fallback, always called off the main thread.
 *
 * Two-phase decode: first read only the bounds, then decode with a power-of-two `inSampleSize` so
 * the long edge stays at or below [ALBUM_MAX_EDGE]. A 2729 px photo becomes ~768×1365 — small
 * enough for a phone to handle, large enough that the QR keeps ~260 px and still decodes. The
 * thorough strategy ladder then runs over the ARGB pixels.
 */
private fun decodeUri(context: android.content.Context, uri: Uri): String? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching {
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > ALBUM_MAX_EDGE) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = runCatching {
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }.getOrNull() ?: return null

    return try {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        QrDecoder.decodeArgb(pixels, width, height, QrDecoder.Level.THOROUGH)
    } catch (error: Exception) {
        // Catches decoding/decoder failures only; OutOfMemoryError deliberately propagates.
        PgLogger.w("scan", "album decode failed: ${error.javaClass.simpleName}")
        null
    } finally {
        bitmap.recycle()
    }
}

/** Album photos are downsampled to this long edge before decoding. */
private const val ALBUM_MAX_EDGE = 2048

/** Whether the scan surface should show the live camera (vs. the album/error hint). */
fun ScanState.wantsLiveCamera(): Boolean =
    phase == ScanPhase.Scanning || phase == ScanPhase.RequestingPermission

/**
 * Torch may only be toggled on a camera that actually bound and reports a torch unit.
 * Pulled out as a pure function so the no-camera path stays testable on the JVM.
 */
fun canToggleTorch(bound: Boolean, hasTorch: Boolean): Boolean = bound && hasTorch
