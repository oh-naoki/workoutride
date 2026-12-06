package app.cardbinder.platform

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.cardbinder.ocr.CardTextParser
import app.cardbinder.ocr.ParsedCard
import app.cardbinder.ocr.ScanAccumulator
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Composable
actual fun CameraPreview(
    modifier: Modifier,
    onLiveResult: (ParsedCard) -> Unit,
    onReady: (CameraCaptureHandle?) -> Unit,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var asked by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
    }
    LaunchedEffect(Unit) {
        if (!granted) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    if (!granted) {
        Column(
            modifier.padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "カードを読み取るにはカメラの許可が必要です",
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            if (asked) {
                Button(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }) { Text("設定を開く") }
                Spacer(Modifier.height(8.dp))
            }
            Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) { Text("許可する") }
        }
        return
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val live by rememberUpdatedState(onLiveResult)
    val ready by rememberUpdatedState(onReady)
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)

    DisposableEffect(lifecycleOwner) {
        val analysisExecutor = Executors.newSingleThreadExecutor()
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val scanner = CardScanner.get(context)
        val accumulator = ScanAccumulator()
        var disposed = false
        var provider: ProcessCameraProvider? = null

        fun bind(p: ProcessCameraProvider) {
            val ratio43 = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            val preview = Preview.Builder().setResolutionSelector(ratio43).build()
            preview.setSurfaceProvider(previewView.surfaceProvider)

            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(ratio43)
                .build()

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                        )
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            var lastRun = 0L
            analysis.setAnalyzer(analysisExecutor) { proxy ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastRun < 250) {
                    proxy.close()
                    return@setAnalyzer
                }
                lastRun = now
                analyzeFrame(proxy, scanner, previewView.width, previewView.height) { parsed ->
                    val best = accumulator.add(parsed)
                    mainExecutor.execute { if (!disposed) live(best) }
                }
            }

            val group = UseCaseGroup.Builder()
                .addUseCase(preview)
                .addUseCase(capture)
                .addUseCase(analysis)
                .apply { previewView.viewPort?.let { setViewPort(it) } }
                .build()

            p.unbindAll()
            p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, group)

            ready(
                CameraCaptureHandle {
                    val shot = capture.takePictureSuspending(analysisExecutor)
                    val card = withContext(Dispatchers.Default) {
                        cropCaptured(shot, previewView.width, previewView.height)
                    }
                    scanner.scanCardBitmap(card)
                },
            )
        }

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (disposed) return@addListener
            val p = future.get()
            provider = p
            previewView.doOnLayout {
                if (!disposed) {
                    runCatching { bind(p) }.onFailure { it.printStackTrace(); ready(null) }
                }
            }
        }, mainExecutor)

        onDispose {
            disposed = true
            ready(null)
            provider?.unbindAll()
            analysisExecutor.shutdown()
        }
    }
}

@OptIn(ExperimentalGetImage::class)
private fun analyzeFrame(
    proxy: ImageProxy,
    scanner: CardScanner,
    viewW: Int,
    viewH: Int,
    onParsed: (ParsedCard) -> Unit,
) {
    val media = proxy.image
    if (media == null || viewW == 0 || viewH == 0) {
        proxy.close()
        return
    }
    val rotation = proxy.imageInfo.rotationDegrees
    val guide = guideInUpright(proxy.cropRect, proxy.width, proxy.height, rotation, viewW, viewH)
    scanner.recognizer.process(InputImage.fromMediaImage(media, rotation))
        .addOnSuccessListener { text ->
            val lines = text.toOcrLines(guide.width(), guide.height(), guide.left, guide.top)
                .filter { l -> l.box == null || (l.box.centerX in -0.02f..1.02f && l.box.centerY in -0.02f..1.02f) }
            onParsed(CardTextParser.parse(lines))
        }
        .addOnCompleteListener { proxy.close() }
}

private class CapturedShot(val bitmap: Bitmap, val rotation: Int, val cropRect: Rect, val width: Int, val height: Int)

private suspend fun ImageCapture.takePictureSuspending(executor: java.util.concurrent.Executor): CapturedShot =
    suspendCancellableCoroutine { cont ->
        takePicture(
            executor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        val shot = CapturedShot(
                            bitmap = image.toBitmap(),
                            rotation = image.imageInfo.rotationDegrees,
                            cropRect = Rect(image.cropRect),
                            width = image.width,
                            height = image.height,
                        )
                        cont.resume(shot)
                    } catch (e: Throwable) {
                        cont.resumeWithException(e)
                    } finally {
                        image.close()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    cont.resumeWithException(exception)
                }
            },
        )
    }

/** 撮影画像からガイド枠（＋少し余白）を切り出し、可能なら背景差分でさらにカードに合わせる。 */
private fun cropCaptured(shot: CapturedShot, viewW: Int, viewH: Int): Bitmap {
    val bmp = shot.bitmap
    // ImageProxy とデコード後のビットマップのサイズが違う端末に備えてスケール
    val sx = bmp.width.toFloat() / shot.width
    val sy = bmp.height.toFloat() / shot.height
    val crop = Rect(
        (shot.cropRect.left * sx).toInt(), (shot.cropRect.top * sy).toInt(),
        (shot.cropRect.right * sx).toInt(), (shot.cropRect.bottom * sy).toInt(),
    )
    val upright = bmp.rotate(shot.rotation)
    val guide = guideInUpright(crop, bmp.width, bmp.height, shot.rotation, viewW, viewH)
    val bounds = RectF(0f, 0f, upright.width.toFloat(), upright.height.toFloat())

    val padX = guide.width() * 0.06f
    val padY = guide.height() * 0.06f
    val expanded = RectF(guide.left - padX, guide.top - padY, guide.right + padX, guide.bottom + padY)
    expanded.intersect(bounds)
    val region = upright.crop(expanded)

    val refined = CardCropper.detectCard(region)
    if (refined != null) {
        val refinedArea = refined.width().toFloat() * refined.height()
        val guideArea = guide.width() * guide.height()
        if (refinedArea > guideArea * 0.55f) {
            return Bitmap.createBitmap(region, refined.left, refined.top, refined.width(), refined.height())
        }
    }
    val exact = RectF(guide).apply { intersect(bounds) }
    return upright.crop(exact)
}

private fun Bitmap.crop(r: RectF): Bitmap {
    val left = r.left.toInt().coerceIn(0, width - 1)
    val top = r.top.toInt().coerceIn(0, height - 1)
    val w = r.width().toInt().coerceIn(1, width - left)
    val h = r.height().toInt().coerceIn(1, height - top)
    return Bitmap.createBitmap(this, left, top, w, h)
}

/**
 * プレビュー上のガイド枠が、上向きに回転した画像のどこに当たるかを求める。
 * cropRect（ViewPort による表示範囲）を回転し、さらにビューの縦横比で中央切り抜き（FILL_CENTER）する。
 */
internal fun guideInUpright(cropRect: Rect, imgW: Int, imgH: Int, rotation: Int, viewW: Int, viewH: Int): RectF {
    val visible = rotateRect(RectF(cropRect), imgW.toFloat(), imgH.toFloat(), rotation)
    val viewAspect = viewW.toFloat() / viewH
    val visAspect = visible.width() / visible.height()
    if (visAspect > viewAspect) {
        val newW = visible.height() * viewAspect
        val dx = (visible.width() - newW) / 2f
        visible.set(visible.left + dx, visible.top, visible.left + dx + newW, visible.bottom)
    } else if (visAspect < viewAspect) {
        val newH = visible.width() / viewAspect
        val dy = (visible.height() - newH) / 2f
        visible.set(visible.left, visible.top + dy, visible.right, visible.top + dy + newH)
    }
    val g = cardGuideRect(viewW.toFloat(), viewH.toFloat())
    return RectF(
        visible.left + g.left / viewW * visible.width(),
        visible.top + g.top / viewH * visible.height(),
        visible.left + g.right / viewW * visible.width(),
        visible.top + g.bottom / viewH * visible.height(),
    )
}

/** 画像座標の矩形を、時計回りに [rotation] 度回転した後の座標へ変換。 */
internal fun rotateRect(r: RectF, w: Float, h: Float, rotation: Int): RectF = when ((rotation % 360 + 360) % 360) {
    90 -> RectF(h - r.bottom, r.left, h - r.top, r.right)
    180 -> RectF(w - r.right, h - r.bottom, w - r.left, h - r.top)
    270 -> RectF(r.top, w - r.right, r.bottom, w - r.left)
    else -> RectF(r)
}
