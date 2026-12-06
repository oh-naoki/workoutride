package app.cardbinder.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import app.cardbinder.ocr.CardTextParser
import app.cardbinder.ocr.NormRect
import app.cardbinder.ocr.OcrLine
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Android 版スキャナー：画像からカード部分を切り出し → ML Kit(日本語) で OCR → JPEG 保存。
 */
class CardScanner private constructor(private val context: Context) {

    val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    /** すでに上向き（回転補正済み）のカード画像を処理する。 */
    suspend fun scanCardBitmap(card: Bitmap): ScanOutcome {
        val text = recognize(InputImage.fromBitmap(card, 0))
        val lines = text.toOcrLines(card.width.toFloat(), card.height.toFloat(), offsetX = 0f, offsetY = 0f)
        val parsed = CardTextParser.parse(lines)
        val path = withContext(Dispatchers.IO) { saveJpeg(card) }
        return ScanOutcome(parsed = parsed, imagePath = path, rawText = text.text)
    }

    /** ギャラリー画像：EXIF 回転を反映 → 背景との差でカード領域を推定して切り出し。 */
    suspend fun scanUri(uri: Uri): ScanOutcome {
        val upright = withContext(Dispatchers.IO) { decodeUpright(uri, maxSide = 2400) }
            ?: error("画像を読み込めませんでした")
        val card = withContext(Dispatchers.Default) {
            CardCropper.detectCard(upright)?.let { Bitmap.createBitmap(upright, it.left, it.top, it.width(), it.height()) }
                ?: upright
        }
        return scanCardBitmap(card)
    }

    suspend fun recognize(image: InputImage): Text = suspendCancellableCoroutine { cont ->
        recognizer.process(image)
            .addOnSuccessListener { cont.resume(it) }
            .addOnFailureListener { cont.resumeWithException(it) }
    }

    private fun saveJpeg(src: Bitmap): String {
        val maxSide = 1200
        val scale = minOf(1f, maxSide.toFloat() / max(src.width, src.height))
        val bmp = if (scale < 1f) {
            Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true)
        } else {
            src
        }
        val dir = File(context.filesDir, "cards").apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.jpg")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return file.absolutePath
    }

    private fun decodeUpright(uri: Uri, maxSide: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bmp = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val rotation = resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        return bmp.rotate(rotation)
    }

    companion object {
        @Volatile private var instance: CardScanner? = null
        fun get(context: Context): CardScanner =
            instance ?: synchronized(this) {
                instance ?: CardScanner(context.applicationContext).also { instance = it }
            }
    }
}

fun Bitmap.rotate(degrees: Int): Bitmap {
    if (degrees % 360 == 0) return this
    val m = Matrix().apply { postRotate(degrees.toFloat()) }
    return Bitmap.createBitmap(this, 0, 0, width, height, m, true)
}

/**
 * ML Kit の結果を、カード領域 (offsetX, offsetY, width, height) を基準に 0..1 正規化した行に変換する。
 */
fun Text.toOcrLines(width: Float, height: Float, offsetX: Float, offsetY: Float): List<OcrLine> =
    textBlocks.flatMap { it.lines }.map { line ->
        val b = line.boundingBox
        OcrLine(
            text = line.text,
            box = b?.let {
                NormRect(
                    left = (it.left - offsetX) / width,
                    top = (it.top - offsetY) / height,
                    right = (it.right - offsetX) / width,
                    bottom = (it.bottom - offsetY) / height,
                )
            },
        )
    }

/**
 * 背景との色差からカードの外接矩形を推定する簡易検出。
 * 机などの単色に近い背景に置いて撮った写真を想定。見つからなければ null（=画像全体を使う）。
 */
object CardCropper {
    fun detectCard(src: Bitmap): Rect? {
        val target = 320f
        val scale = minOf(1f, target / max(src.width, src.height))
        val w = max(1, (src.width * scale).toInt())
        val h = max(1, (src.height * scale).toInt())
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)

        // 外周 3px を背景サンプルとして平均・ばらつきを求める
        val border = ArrayList<Int>()
        for (y in 0 until h) for (x in 0 until w) {
            if (x < 3 || y < 3 || x >= w - 3 || y >= h - 3) border += px[y * w + x]
        }
        val r = border.map { Color.red(it) }.median()
        val g = border.map { Color.green(it) }.median()
        val b = border.map { Color.blue(it) }.median()
        val spread = border.map { dist(it, r, g, b) }.sorted().let { it[(it.size * 0.8).toInt().coerceAtMost(it.size - 1)] }
        if (spread > 60) return null // 背景がごちゃごちゃしている

        val threshold = max(45.0, spread * 1.8)
        val rowCount = IntArray(h)
        val colCount = IntArray(w)
        for (y in 0 until h) for (x in 0 until w) {
            if (dist(px[y * w + x], r, g, b) > threshold) {
                rowCount[y]++
                colCount[x]++
            }
        }
        val top = rowCount.indexOfFirst { it > w * 0.25 }
        val bottom = rowCount.indexOfLast { it > w * 0.25 }
        val left = colCount.indexOfFirst { it > h * 0.25 }
        val right = colCount.indexOfLast { it > h * 0.25 }
        if (top < 0 || left < 0 || bottom <= top || right <= left) return null

        val bw = (right - left + 1).toFloat()
        val bh = (bottom - top + 1).toFloat()
        val areaRatio = bw * bh / (w * h)
        val aspect = bw / bh
        if (areaRatio < 0.12f || areaRatio > 0.97f) return null
        if (aspect !in 0.55f..0.90f) return null // 縦向きカードの比率 (≈0.716) から大きく外れたら諦める

        val inv = 1f / scale
        return Rect(
            (left * inv).toInt().coerceIn(0, src.width - 1),
            (top * inv).toInt().coerceIn(0, src.height - 1),
            ((right + 1) * inv).toInt().coerceIn(1, src.width),
            ((bottom + 1) * inv).toInt().coerceIn(1, src.height),
        )
    }

    private fun List<Int>.median(): Int = sorted()[size / 2]

    private fun dist(c: Int, r: Int, g: Int, b: Int): Double {
        val dr = (Color.red(c) - r).toDouble()
        val dg = (Color.green(c) - g).toDouble()
        val db = (Color.blue(c) - b).toDouble()
        return sqrt(dr * dr + dg * dg + db * db)
    }
}
