package app.cardbinder.platform

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.room.Room
import app.cardbinder.data.AppDatabase
import app.cardbinder.data.DATABASE_FILE_NAME
import app.cardbinder.data.buildDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar

/** Android の ApplicationContext。MainActivity/Application の onCreate で [init] する。 */
@SuppressLint("StaticFieldLeak")
object AndroidPlatform {
    lateinit var appContext: Context
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
    }
}

actual fun currentTimeMillis(): Long = System.currentTimeMillis()

actual fun localDateTimeParts(millis: Long): IntArray {
    val c = Calendar.getInstance().apply { timeInMillis = millis }
    return intArrayOf(
        c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
        c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE),
    )
}

actual fun createImageStorage(): ImageStorage = object : ImageStorage {
    override fun delete(path: String) {
        ThumbnailCache.evict(path)
        runCatching { File(path).delete() }
    }
}

actual fun createDatabase(): AppDatabase {
    val ctx = AndroidPlatform.appContext
    val file = ctx.getDatabasePath(DATABASE_FILE_NAME)
    return buildDatabase(Room.databaseBuilder<AppDatabase>(context = ctx, name = file.absolutePath))
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}

@Composable
actual fun rememberCsvSharer(): (fileName: String, csv: String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context) {
        { fileName, csv ->
            scope.launch {
                val file = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "export").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() } // 古いエクスポートを掃除
                    File(dir, fileName).apply { writeText(csv, Charsets.UTF_8) }
                }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, fileName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(send, "CSV を共有").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }
}

@Composable
actual fun rememberGalleryScanner(
    onProcessing: (Boolean) -> Unit,
    onResult: (ScanOutcome?) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val processing by rememberUpdatedState(onProcessing)
    val result by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            result(null)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            processing(true)
            val outcome = runCatching { CardScanner.get(context).scanUri(uri) }
                .onFailure { it.printStackTrace() }
                .getOrNull()
            processing(false)
            result(outcome)
        }
    }
    return remember(launcher) {
        { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }
}

/** デコード済みサムネイルのメモリキャッシュ。 */
internal object ThumbnailCache {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bmp: Bitmap) { cache.put(key, bmp) }
    fun evict(path: String) {
        cache.snapshot().keys.filter { it.startsWith("$path@") }.forEach { cache.remove(it) }
    }
}

@Composable
actual fun rememberCardImage(path: String?, maxSizePx: Int): ImageBitmap? {
    val key = path?.let { "$it@$maxSizePx" }
    val image by produceState(initialValue = key?.let { ThumbnailCache.get(it)?.asImageBitmap() }, key) {
        if (path == null || key == null) {
            value = null
            return@produceState
        }
        ThumbnailCache.get(key)?.let { value = it.asImageBitmap(); return@produceState }
        val bmp = withContext(Dispatchers.IO) { decodeSampled(path, maxSizePx) }
        if (bmp != null) ThumbnailCache.put(key, bmp)
        value = bmp?.asImageBitmap()
    }
    return image
}

private fun decodeSampled(path: String, maxSizePx: Int): Bitmap? {
    if (!File(path).exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSizePx) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}
