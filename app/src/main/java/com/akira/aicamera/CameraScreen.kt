package com.akira.aicamera

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.widget.Toast
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

@Composable
fun CameraScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val ui by vm.ui.collectAsStateWithLifecycle()

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    var useFrontCamera by remember { mutableStateOf(true) }
    var showSettings by remember { mutableStateOf(false) }
    var pendingCapture by remember { mutableStateOf<Bitmap?>(null) }
    val prefs = remember { context.getSharedPreferences("camera_settings", Context.MODE_PRIVATE) }
    LaunchedEffect(Unit) {
        vm.setBatterySaver(prefs.getBoolean("battery", false))
        vm.setSmoothing(prefs.getFloat("smoothing", 0.55f))
        vm.setPinchSensitivity(prefs.getFloat("pinch", 0.4f))
        vm.setGestureConfidence(prefs.getFloat("confidence", 0.6f))
    }
    val saveCapture = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val bitmap = pendingCapture
        pendingCapture = null
        if (bitmap != null) {
            if (uri == null) bitmap.recycle() else Thread {
                val success = try {
                    context.contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: false
                } catch (e: Exception) { false } finally { bitmap.recycle() }
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(context, if (success) "Screenshot saved" else "Could not save screenshot", Toast.LENGTH_SHORT).show()
                }
            }.start()
        }
    }

    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
    }
    val analysisExecutor: ExecutorService = remember { Executors.newSingleThreadExecutor() }
    val analyzer = remember { FrameAnalyzer(context, vm) }

    DisposableEffect(Unit) {
        onDispose {
            pendingCapture?.recycle()
            analysisExecutor.execute { analyzer.close() }
            analysisExecutor.shutdown()
        }
    }

    DisposableEffect(hasPermission, useFrontCamera, ui.batterySaver) {
        var active = true
        var boundProvider: ProcessCameraProvider? = null
        var boundPreview: Preview? = null
        var boundAnalysis: ImageAnalysis? = null
        if (hasPermission) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                if (active) try {
                    val provider = future.get()
                    val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setTargetResolution(if (ui.batterySaver) Size(320, 240) else Size(640, 480))
                        .build().also { it.setAnalyzer(analysisExecutor, analyzer) }
                    val selector = if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                    analyzer.frontCamera = useFrontCamera
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                    boundProvider = provider; boundPreview = preview; boundAnalysis = analysis
                } catch (e: Exception) { vm.onError("Camera failed to start: ${e.message}") }
            }, ContextCompat.getMainExecutor(context))
        }
        onDispose {
            active = false
            boundAnalysis?.clearAnalyzer()
            if (boundPreview != null && boundAnalysis != null) boundProvider?.unbind(boundPreview, boundAnalysis)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        // Cyan holographic overlay: face dots + hand skeleton lines
        HoloOverlay(
            hands = ui.handLandmarks,
            faceDots = ui.faceLandmarks,
            imageWidth = ui.imageWidth, imageHeight = ui.imageHeight,
            modifier = Modifier.fillMaxSize()
        )

        if (ui.mode == Mode.HAND) {
            CubeView(state = ui.cube, imageWidth = ui.imageWidth, imageHeight = ui.imageHeight, modifier = Modifier.fillMaxSize())
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 16.dp, start = 16.dp, end = 16.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            Text(
                text = if (ui.mode == Mode.FACE) "FACE MODE" else "HAND MODE · HOLO",
                color = Color(0xFF00E5FF).copy(alpha = 0.85f),
                fontSize = 12.sp
            )
            Text("${ui.gesture}  ·  ${ui.fps.toInt()} FPS  ·  ${ui.inferenceMs} ms inference", color = Color.White, fontSize = 12.sp)
            Spacer(modifier = Modifier.height(8.dp))
            if (ui.mode == Mode.FACE) {
                Text(
                    text = ui.face.text,
                    color = ui.face.kind.color(),
                    fontSize = 26.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Bottom controls: gesture hint + mode lock + camera switch
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp, start = 16.dp, end = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (ui.mode == Mode.HAND) {
                    "One hand: move  ·  Pinch: change shape  ·  Two hands: stretch and turn"
                } else {
                    "Show a hand to control the holo cube"
                },
                color = Color(0xFF00E5FF).copy(alpha = 0.9f),
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeButton("Auto", selected = ui.autoMode) { vm.setAutoMode(true) }
                ModeButton("Face", selected = !ui.autoMode && ui.mode == Mode.FACE) { vm.setMode(Mode.FACE) }
                ModeButton("Hand", selected = !ui.autoMode && ui.mode == Mode.HAND) { vm.setMode(Mode.HAND) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeButton("Switch cam", selected = false) { useFrontCamera = !useFrontCamera }
                ModeButton("Settings", selected = false) { showSettings = true }
                ModeButton("Capture", selected = false) {
                    val activity = context.findActivity()
                    if (activity == null || !hasPermission || activity.window.decorView.width == 0 || activity.window.decorView.height == 0) {
                        Toast.makeText(context, "Camera is not ready", Toast.LENGTH_SHORT).show()
                    } else {
                        val view = activity.window.decorView
                        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                        try {
                            PixelCopy.request(activity.window, bitmap, { result ->
                                if (result == PixelCopy.SUCCESS) {
                                    pendingCapture?.recycle()
                                    pendingCapture = bitmap
                                    saveCapture.launch("AI-Camera-${System.currentTimeMillis()}.png")
                                } else { bitmap.recycle(); Toast.makeText(context, "Screenshot failed", Toast.LENGTH_SHORT).show() }
                            }, Handler(Looper.getMainLooper()))
                        } catch (e: Exception) { bitmap.recycle(); Toast.makeText(context, "Screenshot failed", Toast.LENGTH_SHORT).show() }
                    }
                }
            }
        }

        if (!hasPermission) {
            Column(
                modifier = Modifier.fillMaxSize().background(Color.Black),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "Camera permission is needed for face and hand detection.",
                    color = Color.White,
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp)
                )
                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("Grant permission")
                }
            }
        }

        ui.error?.let { message ->
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = message,
                    color = Color(0xFFF44336),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = { vm.clearError() }) {
                    Text("Dismiss")
                }
            }
        }
    }
    if (showSettings) {
        AlertDialog(onDismissRequest = { showSettings = false }, title = { Text("Camera settings") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Battery saver", modifier = Modifier.weight(1f))
                        Switch(checked = ui.batterySaver, onCheckedChange = { vm.setBatterySaver(it); prefs.edit().putBoolean("battery", it).apply() })
                    }
                    Text("Lower analysis resolution and up to 10 FPS", fontSize = 12.sp)
                    Text("Tracking response: ${"%.2f".format(ui.smoothing)}")
                    Slider(value = ui.smoothing, onValueChange = { vm.setSmoothing(it); prefs.edit().putFloat("smoothing", it).apply() }, valueRange = 0.1f..1f)
                    Text("Pinch sensitivity: ${"%.2f".format(ui.pinchSensitivity)}")
                    Slider(value = ui.pinchSensitivity, onValueChange = { vm.setPinchSensitivity(it); prefs.edit().putFloat("pinch", it).apply() }, valueRange = 0.2f..0.8f)
                    Text("Gesture confidence: ${"%.2f".format(ui.gestureConfidence)}")
                    Slider(value = ui.gestureConfidence, onValueChange = { vm.setGestureConfidence(it); prefs.edit().putFloat("confidence", it).apply() }, valueRange = 0.3f..0.95f)
                }
            }, confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Done") } })
    }

}

@Composable
private fun ModeButton(text: String, selected: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Color(0xFF00E5FF) else Color(0xFF37474F),
            contentColor = if (selected) Color.Black else Color.White
        )
    ) {
        Text(text, fontSize = 12.sp)
    }
}

private fun FaceKind.color(): Color = when (this) {
    FaceKind.FOCUSED -> Color(0xFF4CAF50)
    FaceKind.AWAY -> Color(0xFFFF9800)
    FaceKind.CLOSE -> Color(0xFFF44336)
    FaceKind.NONE -> Color(0xFF9E9E9E)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
