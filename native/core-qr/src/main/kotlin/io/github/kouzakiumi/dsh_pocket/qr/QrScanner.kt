package io.github.kouzakiumi.dsh_pocket.qr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pocket installs its existing, process-wide OCR/ML Kit initializer. Registration does no SDK work. */
object QrRuntime {
    @Volatile private var initialize: ((Context) -> Unit)? = null

    fun install(initializer: (Context) -> Unit) {
        initialize = initializer
    }

    internal val available: Boolean get() = initialize != null

    internal fun open(context: Context): BarcodeScanner {
        checkNotNull(initialize)(context.applicationContext)
        return BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build(),
        )
    }
}

/** Returns a user action. Composition, permission denial and a missing host never open the camera. */
@Composable
fun rememberQrScanner(onCode: (String) -> Unit, onError: () -> Unit): () -> Unit {
    val context = LocalContext.current
    var showing by remember { mutableStateOf(false) }
    var requesting by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val pending = requesting
        requesting = false
        if (pending) {
            if (allowed) showing = true else onError()
        }
    }
    if (showing) {
        Dialog(
            onDismissRequest = { showing = false },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp)) {
                ScannerPreview(Modifier.fillMaxWidth().weight(1f)) { value ->
                    if (showing) {
                        showing = false
                        if (value == null) onError() else onCode(value)
                    }
                }
                Button(onClick = { showing = false }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        }
    }
    return {
        if (!showing && !requesting) {
            when {
                !QrRuntime.available -> onError()
                context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED ->
                    showing = true
                else -> try {
                    requesting = true
                    permission.launch(Manifest.permission.CAMERA)
                } catch (_: RuntimeException) {
                    requesting = false
                    onError()
                }
            }
        }
    }
}

@Composable
private fun ScannerPreview(modifier: Modifier, onResult: (String?) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val result by rememberUpdatedState(onResult)
    val view = remember(context) {
        PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
    }
    AndroidView(factory = { view }, modifier = modifier)
    DisposableEffect(view, lifecycle) {
        val executor = ContextCompat.getMainExecutor(context)
        var provider: ProcessCameraProvider? = null
        var scanner: BarcodeScanner? = null
        var active = true
        val preview = Preview.Builder().build()
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        fun finish(code: String?) {
            if (!active) return
            active = false
            result(code)
        }
        try {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                if (active) {
                    try {
                        val camera = future.get()
                        provider = camera
                        val detector = QrRuntime.open(context)
                        scanner = detector
                        preview.setSurfaceProvider(view.surfaceProvider)
                        analysis.setAnalyzer(executor) { frame ->
                            if (active) analyzeFrame(detector, frame, ::finish) else frame.close()
                        }
                        camera.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    } catch (_: Exception) {
                        finish(null)
                    }
                }
            }, executor)
        } catch (_: Exception) {
            finish(null)
        }
        onDispose {
            active = false
            analysis.clearAnalyzer()
            provider?.unbind(preview, analysis)
            scanner?.close()
        }
    }
}

@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
private fun analyzeFrame(scanner: BarcodeScanner, frame: ImageProxy, finish: (String?) -> Unit) {
    val image = frame.image ?: return frame.close()
    try {
        scanner.process(InputImage.fromMediaImage(image, frame.imageInfo.rotationDegrees))
            .addOnCompleteListener { task ->
                frame.close()
                if (!task.isSuccessful) finish(null)
                else if (task.result.isNotEmpty()) finish(singleQr(task.result.map { it.rawValue }))
            }
    } catch (_: Exception) {
        frame.close()
        finish(null)
    }
}

/** Reads only the explicitly selected image. No camera or storage permission is needed. */
@Composable
fun rememberQrImagePicker(onCode: (String) -> Unit, onError: () -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val deliver by rememberUpdatedState(onCode)
    val failed by rememberUpdatedState(onError)
    var pending by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (pending && uri != null) {
            scope.launch {
                val code = try {
                    withContext(Dispatchers.IO) { readPhoto(context, uri) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } finally {
                    pending = false
                }
                if (code == null) failed() else deliver(code)
            }
        } else pending = false
    }
    return {
        if (!pending) {
            if (!QrRuntime.available) onError()
            else try {
                pending = true
                picker.launch("image/*")
            } catch (_: RuntimeException) {
                pending = false
                onError()
            }
        }
    }
}

private fun readPhoto(context: Context, uri: Uri): String? {
    require(uri.scheme == "content")
    // Use one bounded immutable snapshot for bounds and decode. Documents may
    // present different bytes on a second open.
    val source = context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(8192)
        val output = java.io.ByteArrayOutputStream()
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(n > 0 && output.size() + n <= 12 * 1024 * 1024)
            output.write(buffer, 0, n)
        }
        output.toByteArray()
    } ?: return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(source, 0, source.size, options)
    options.inSampleSize = qrSampleSize(options.outWidth, options.outHeight)
    options.inJustDecodeBounds = false
    val bitmap = BitmapFactory.decodeByteArray(source, 0, source.size, options) ?: return null
    try {
        QrRuntime.open(context).use { scanner ->
            return singleQr(Tasks.await(scanner.process(InputImage.fromBitmap(bitmap, 0))).map { it.rawValue })
        }
    } finally {
        bitmap.recycle()
        source.fill(0)
    }
}
