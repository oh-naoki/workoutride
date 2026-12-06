package app.cardbinder.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import app.cardbinder.data.AppDatabase
import app.cardbinder.ocr.ParsedCard

/*
 * プラットフォーム依存部分の expect 宣言。
 * - Android: CameraX + ML Kit 日本語テキスト認識 (androidMain)
 * - iOS:     今はスタブ。AVFoundation + Vision(VNRecognizeTextRequest) を入れる想定 (iosMain)
 * OCR 結果の解釈（弾記号・番号・名前の推定）は共通の CardTextParser が担当する。
 */

expect fun currentTimeMillis(): Long

/** カード画像ファイルの後始末。 */
interface ImageStorage {
    fun delete(path: String)
}

expect fun createImageStorage(): ImageStorage

expect fun createDatabase(): AppDatabase

/** 1 回のスキャン（撮影 or ギャラリー）の結果。 */
data class ScanOutcome(
    val parsed: ParsedCard,
    /** カード部分を切り出して保存した JPEG の絶対パス。 */
    val imagePath: String?,
    /** OCR の生テキスト（確認画面で修正の参考に表示）。 */
    val rawText: String,
)

/** 撮影を指示するためのハンドル。カメラ準備ができると [CameraPreview] から渡される。 */
fun interface CameraCaptureHandle {
    suspend fun capture(): ScanOutcome
}

/**
 * カメラプレビュー。[guideRect] の枠内をカードとして扱い、
 * ライブで読めた内容を [onLiveResult]、撮影ハンドルを [onReady] で返す。
 */
@Composable
expect fun CameraPreview(
    modifier: Modifier,
    onLiveResult: (ParsedCard) -> Unit,
    onReady: (CameraCaptureHandle?) -> Unit,
)

/**
 * ギャラリーから画像を選んでスキャンするランチャーを返す。
 * [onProcessing] で処理中表示、[onResult] で結果（キャンセル時は null）。
 */
@Composable
expect fun rememberGalleryScanner(
    onProcessing: (Boolean) -> Unit,
    onResult: (ScanOutcome?) -> Unit,
): () -> Unit

/** CSV を一時ファイルに書き出して共有シートを開く関数を返す。 */
@Composable
expect fun rememberCsvSharer(): (fileName: String, csv: String) -> Unit

/** サムネイル用に画像を読み込む（キャッシュ付き）。 */
@Composable
expect fun rememberCardImage(path: String?, maxSizePx: Int = 480): ImageBitmap?

@Composable
expect fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit)

/** カード（63×88mm）比率のガイド枠。プレビュー上の描画と撮影時の切り出しで共用する。 */
const val CARD_ASPECT = 63f / 88f

fun cardGuideRect(width: Float, height: Float): Rect {
    val maxW = width * 0.84f
    val maxH = height * 0.70f
    var w = maxW
    var h = w / CARD_ASPECT
    if (h > maxH) {
        h = maxH
        w = h * CARD_ASPECT
    }
    val left = (width - w) / 2f
    val top = (height - h) / 2f - height * 0.02f
    return Rect(left, top, left + w, top + h)
}

/** [年, 月, 日, 時, 分]（ローカルタイムゾーン）。 */
expect fun localDateTimeParts(millis: Long): IntArray
