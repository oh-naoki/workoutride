package app.cardbinder.ui.scan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.cardbinder.ocr.ParsedCard
import app.cardbinder.ocr.mergeWith
import app.cardbinder.platform.CameraCaptureHandle
import app.cardbinder.platform.CameraPreview
import app.cardbinder.platform.ScanOutcome
import app.cardbinder.platform.cardGuideRect
import app.cardbinder.ui.theme.BinderColors
import kotlinx.coroutines.launch

@Composable
fun ScanScreen(
    onClose: () -> Unit,
    onScanned: (ScanOutcome) -> Unit,
    onGallery: () -> Unit,
    onError: (String) -> Unit,
) {
    var live by remember { mutableStateOf(ParsedCard()) }
    var handle by remember { mutableStateOf<CameraCaptureHandle?>(null) }
    var capturing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        CameraPreview(
            modifier = Modifier.fillMaxSize(),
            onLiveResult = { live = it },
            onReady = { handle = it },
        )
        GuideOverlay(Modifier.fillMaxSize(), detected = live.setCode != null && live.number != null)

        // 上部：閉じる + ライブ読み取り結果
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onClose,
                    colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.4f)),
                ) { Icon(Icons.Default.Close, "閉じる", tint = Color.White) }
                Spacer(Modifier.size(8.dp))
                Text(
                    "カードを枠に合わせてください",
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Spacer(Modifier.size(8.dp))
            LiveResultPanel(live)
        }

        // 下部：ギャラリー / シャッター
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 28.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalIconButton(onClick = onGallery, modifier = Modifier.size(52.dp)) {
                Icon(Icons.Default.PhotoLibrary, "ギャラリーから選ぶ")
            }
            ShutterButton(
                enabled = handle != null && !capturing,
                busy = capturing,
                onClick = {
                    val h = handle ?: return@ShutterButton
                    capturing = true
                    scope.launch {
                        try {
                            val outcome = h.capture()
                            // 撮影画像で読めなかった項目はライブ結果で補完
                            onScanned(outcome.copy(parsed = outcome.parsed.mergeWith(live)))
                        } catch (e: Exception) {
                            onError("撮影に失敗しました: ${e.message}")
                        } finally {
                            capturing = false
                        }
                    }
                },
            )
            Spacer(Modifier.size(52.dp))
        }
    }
}

@Composable
private fun LiveResultPanel(live: ParsedCard) {
    Column(
        Modifier
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        LiveRow("弾", live.setCode)
        LiveRow("番号", live.number?.let { n -> live.rarity?.let { "$n  $it" } ?: n })
        LiveRow("名前", live.name)
    }
}

@Composable
private fun LiveRow(label: String, value: String?) {
    Row {
        Text("$label：", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
        Text(
            value ?: "…",
            color = if (value != null) BinderColors.AutoFilled else Color.White.copy(alpha = 0.5f),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun ShutterButton(enabled: Boolean, busy: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(78.dp)
            .border(4.dp, Color.White, CircleShape)
            .padding(8.dp)
            .background(if (enabled) Color.White else Color.White.copy(alpha = 0.4f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(32.dp), color = Color.Black, strokeWidth = 3.dp)
    }
}

/** カード型のガイド枠。枠外を暗くし、左下（弾記号・番号の位置）を強調する。 */
@Composable
private fun GuideOverlay(modifier: Modifier, detected: Boolean) {
    val frameColor = if (detected) BinderColors.AutoFilled else Color.White
    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val r = cardGuideRect(size.width, size.height)
        val radius = CornerRadius(14.dp.toPx())
        drawRect(Color.Black.copy(alpha = 0.5f))
        drawRoundRect(
            color = Color.Transparent,
            topLeft = r.topLeft,
            size = r.size,
            cornerRadius = radius,
            blendMode = BlendMode.Clear,
        )
        drawRoundRect(
            color = frameColor,
            topLeft = r.topLeft,
            size = r.size,
            cornerRadius = radius,
            style = Stroke(width = 3.dp.toPx()),
        )
        // 左下：弾記号・番号エリア
        val zone = Size(r.width * 0.5f, r.height * 0.07f)
        drawRoundRect(
            color = BinderColors.Gold,
            topLeft = Offset(r.left + r.width * 0.03f, r.bottom - zone.height - r.height * 0.015f),
            size = zone,
            cornerRadius = CornerRadius(6.dp.toPx()),
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}
