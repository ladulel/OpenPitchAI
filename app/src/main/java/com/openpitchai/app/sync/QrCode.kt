package com.openpitchai.app.sync

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.openpitchai.app.ui.theme.LocalStudio
import java.util.concurrent.Executors

/** QR codes with ZXing core: no Play services, works offline, same decoder on every phone. */
object Qr {
    /** Medium error correction and a quiet zone of 2 modules: links stay scannable from a laptop screen. */
    fun matrix(text: String): BitMatrix = QRCodeWriter().encode(
        text, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2, EncodeHintType.CHARACTER_SET to "UTF-8")
    )

    fun bitmap(text: String): Bitmap {
        val m = matrix(text)
        val px = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
    }

    private val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))

    /** Reads a QR code from any luminance source; null when there is none. */
    fun decode(src: LuminanceSource): String? = try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(src)), hints).text
    } catch (_: Exception) {
        try { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(src.invert())), hints).text } catch (_: Exception) { null }
    }
}

/** A QR code drawn crisp (nearest-neighbour), black on white whatever the theme, so every camera can read it. */
@Composable
fun QrImage(text: String, description: String, modifier: Modifier = Modifier) {
    val bmp = remember(text) { Qr.bitmap(text).asImageBitmap() }
    Surface(color = Color.White, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, LocalStudio.current.hairline), modifier = modifier) {
        Image(
            bmp, null, filterQuality = FilterQuality.None,
            modifier = Modifier.padding(10.dp).aspectRatio(1f).semantics { contentDescription = description }
        )
    }
}

private fun ImageProxy.lumaSource(): PlanarYUVLuminanceSource {
    val plane = planes[0]
    val buf = plane.buffer
    val rowStride = plane.rowStride
    val data = ByteArray(rowStride * height)
    buf.rewind(); buf.get(data, 0, minOf(data.size, buf.remaining()))
    return PlanarYUVLuminanceSource(data, rowStride, height, 0, 0, width, height, false)
}

/**
 * Camera preview that reports the first QR code it reads. Asks for the CAMERA permission (the app's only
 * dangerous permission) when shown, explains why, and falls back to [fallbackHint] when the coach says no.
 */
@Composable
fun QrScanner(onResult: (String) -> Unit, fallbackHint: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val cs = MaterialTheme.colorScheme
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> granted = ok; asked = true }
    val report by rememberUpdatedState(onResult)

    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    if (!granted) {
        Surface(shape = RoundedCornerShape(16.dp), color = cs.surface, border = BorderStroke(1.dp, LocalStudio.current.hairline), modifier = modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Camera access", style = MaterialTheme.typography.titleSmall)
                Text(
                    "OpenPitchAI uses the camera only to read the QR code on the other screen. Nothing is recorded or sent." +
                        if (asked) " $fallbackHint" else "",
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant
                )
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Allow camera") }
                if (asked) OutlinedButton(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Open app settings") }
            }
        }
        return
    }

    val executor = remember { Executors.newSingleThreadExecutor() }
    var done by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize().semantics { contentDescription = "Camera view for scanning a QR code" },
            factory = { ctx ->
                val view = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    val provider = future.get()
                    val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                    analysis.setAnalyzer(executor) { img ->
                        val text = try { if (done) null else Qr.decode(img.lumaSource()) } catch (_: Exception) { null } finally { img.close() }
                        if (text != null && !done) { done = true; ContextCompat.getMainExecutor(ctx).execute { report(text) } }
                    }
                    runCatching {
                        provider.unbindAll()
                        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    }.onFailure {
                        runCatching { provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis) }
                    }
                }, ContextCompat.getMainExecutor(ctx))
                view
            }
        )
        // Aim frame.
        Box(Modifier.align(Alignment.Center).fillMaxWidth(0.66f).aspectRatio(1f).border(3.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(20.dp)))
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
            executor.shutdown()
        }
    }
}
