@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.cardbinder.platform

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.room.Room
import app.cardbinder.data.AppDatabase
import app.cardbinder.data.DATABASE_FILE_NAME
import app.cardbinder.data.buildDatabase
import app.cardbinder.ocr.ParsedCard
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSCalendarUnitMonth
import platform.Foundation.NSCalendarUnitYear
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.posix.memcpy

actual fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

actual fun localDateTimeParts(millis: Long): IntArray {
    val date = NSDate.dateWithTimeIntervalSince1970(millis / 1000.0)
    val c = NSCalendar.currentCalendar.components(
        NSCalendarUnitYear or NSCalendarUnitMonth or NSCalendarUnitDay or NSCalendarUnitHour or NSCalendarUnitMinute,
        fromDate = date,
    )
    return intArrayOf(c.year.toInt(), c.month.toInt(), c.day.toInt(), c.hour.toInt(), c.minute.toInt())
}

actual fun createImageStorage(): ImageStorage = object : ImageStorage {
    override fun delete(path: String) {
        NSFileManager.defaultManager.removeItemAtPath(path, null)
    }
}

actual fun createDatabase(): AppDatabase {
    val dir = NSFileManager.defaultManager.URLForDirectory(
        directory = NSDocumentDirectory,
        inDomain = NSUserDomainMask,
        appropriateForURL = null,
        create = true,
        error = null,
    )?.path ?: NSTemporaryDirectory()
    return buildDatabase(Room.databaseBuilder<AppDatabase>(name = "$dir/$DATABASE_FILE_NAME"))
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // iOS は画面内の戻るボタンで遷移する（スワイプバックは未対応）
}

/**
 * TODO(iOS): AVCaptureSession + VNRecognizeTextRequest(recognitionLanguages = ["ja-JP"]) で実装する。
 *  - VNRecognizedTextObservation.boundingBox は左下原点の 0..1 なので、
 *    OcrLine(text, NormRect(x, 1 - (y + h), x + w, 1 - y)) に変換して CardTextParser.parse() に渡せば
 *    Android と同じ解析ロジックがそのまま使える。
 *  - 切り出しは VNDetectRectanglesRequest が使える。
 */
@Composable
actual fun CameraPreview(
    modifier: Modifier,
    onLiveResult: (ParsedCard) -> Unit,
    onReady: (CameraCaptureHandle?) -> Unit,
) {
    LaunchedEffect(Unit) { onReady(null) }
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            "iOS のカメラ読み取りは未実装です\n（Vision フレームワークで実装予定）",
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(24.dp),
        )
    }
}

/** TODO(iOS): PHPickerViewController で画像を選び、Vision で OCR する。 */
@Composable
actual fun rememberGalleryScanner(
    onProcessing: (Boolean) -> Unit,
    onResult: (ScanOutcome?) -> Unit,
): () -> Unit = remember { { onResult(null) } }

@Composable
actual fun rememberCsvSharer(): (fileName: String, csv: String) -> Unit = remember {
    { fileName, csv ->
        val path = NSTemporaryDirectory() + fileName
        val bytes = csv.encodeToByteArray()
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        data.writeToFile(path, atomically = true)
        val vc = UIActivityViewController(activityItems = listOf(NSURL.fileURLWithPath(path)), applicationActivities = null)
        UIApplication.sharedApplication.keyWindow?.rootViewController?.presentViewController(vc, animated = true, completion = null)
    }
}

@Composable
actual fun rememberCardImage(path: String?, maxSizePx: Int): ImageBitmap? {
    val image by produceState<ImageBitmap?>(initialValue = null, path) {
        value = if (path == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val data = NSData.dataWithContentsOfFile(path) ?: return@withContext null
                val bytes = ByteArray(data.length.toInt())
                if (bytes.isNotEmpty()) {
                    bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
                }
                runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
            }
        }
    }
    return image
}
