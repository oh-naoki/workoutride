package app.cardbinder

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.cardbinder.data.CardDao
import app.cardbinder.data.CardEntity
import app.cardbinder.data.CardRepository
import app.cardbinder.model.Card
import app.cardbinder.model.CardCondition
import app.cardbinder.model.CardKind
import app.cardbinder.model.SortOrder
import app.cardbinder.ocr.ParsedCard
import app.cardbinder.platform.ImageStorage
import app.cardbinder.platform.ScanOutcome
import app.cardbinder.ui.edit.CardEditScreen
import app.cardbinder.ui.edit.CardEditViewModel
import app.cardbinder.ui.list.CardListScreen
import app.cardbinder.ui.list.CardListUiState
import app.cardbinder.ui.list.CollectionStats
import app.cardbinder.ui.theme.CardBinderTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val outDir = File("build/screenshots").apply { mkdirs() }

    private fun fakeCardImage(name: String, c1: Int, c2: Int): String {
        val bmp = Bitmap.createBitmap(315, 440, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFF2C94C.toInt()
        canvas.drawRect(0f, 0f, 315f, 440f, p)
        p.shader = LinearGradient(0f, 0f, 315f, 440f, c1, c2, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(14f, 14f, 301f, 426f), 10f, 10f, p)
        p.shader = null
        p.color = 0xFFFFFFFF.toInt()
        canvas.drawRoundRect(RectF(30f, 60f, 285f, 230f), 6f, 6f, p)
        val f = File(outDir, "$name.jpg")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return f.absolutePath
    }

    private fun sampleCards(): List<Card> {
        val colors = listOf(
            0xFFE57373 to 0xFFFFB74D, 0xFF64B5F6 to 0xFF81C784, 0xFFBA68C8 to 0xFF4DD0E1,
            0xFFFFD54F to 0xFFFF8A65, 0xFF90A4AE to 0xFF4DB6AC,
        )
        val base = listOf(
            Card(1, "ピカチュウex", "SV8a", "132/187", "SAR", CardKind.MONSTER, CardCondition.MINT, 1, 12800),
            Card(2, "ナンジャモ", "SV4a", "350/190", "SAR", CardKind.TRAINER, CardCondition.NEAR_MINT, 2, 9800),
            Card(3, "リザードンex", "SV3", "134/108", "SAR", CardKind.MONSTER, CardCondition.NEAR_MINT, 1, 15000),
            Card(4, "ボスの指令", "SV8a", "164/187", "U", CardKind.TRAINER, CardCondition.PLAYED, 4, 30),
            Card(5, "基本雷エネルギー", "SV8a", "", "", CardKind.ENERGY, CardCondition.NEAR_MINT, 12, null),
            Card(6, "ミュウex", "SV2a", "205/165", "SAR", CardKind.MONSTER, CardCondition.MINT, 1, 6200),
            Card(7, "ふしぎなアメ", "SV1S", "089/078", "U", CardKind.TRAINER, CardCondition.NEAR_MINT, 3, null),
        )
        return base.mapIndexed { i, c ->
            val (a, b) = colors[i % colors.size]
            if (i == 6) c else c.copy(imagePath = fakeCardImage("card$i", a.toInt(), b.toInt()))
        }
    }

    @Test
    fun listScreen() {
        val cards = sampleCards()
        val state = CardListUiState(
            cards = cards,
            sets = listOf("SV1S", "SV2a", "SV3", "SV4a", "SV8a"),
            sort = SortOrder.ADDED,
            stats = CollectionStats(cards.sumOf { it.quantity }, cards.size, cards.sumOf { it.totalPrice }),
            isLoading = false,
        )
        compose.setContent {
            CardBinderTheme {
                CardListScreen(state, SnackbarHostState(), {}, {}, {}, {}, {}, {}, {}, {})
            }
        }
        compose.waitForIdle()
        Thread.sleep(300)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(outDir, "list.png").path)
    }

    @Test
    fun emptyList() {
        compose.setContent {
            CardBinderTheme {
                CardListScreen(
                    CardListUiState(isLoading = false, isCollectionEmpty = true),
                    SnackbarHostState(), {}, {}, {}, {}, {}, {}, {}, {},
                )
            }
        }
        compose.onRoot().captureRoboImage(File(outDir, "list_empty.png").path)
    }

    @Test
    fun editScreenAfterScan() {
        val vm = CardEditViewModel(CardRepository(NoopDao, NoopStorage), NoopStorage)
        vm.startNew(
            ScanOutcome(
                parsed = ParsedCard(name = "ピカチュウex", setCode = "SV8a", number = "132/187", rarity = "SAR", kind = CardKind.MONSTER),
                imagePath = fakeCardImage("scan", 0xFFFFD54F.toInt(), 0xFFFF8A65.toInt()),
                rawText = "たね ピカチュウex HP200\nG SV8a 132/187 SAR",
            ),
        )
        compose.setContent {
            CardBinderTheme {
                val s = vm.state.value
                CardEditScreen(s, vm, {}, {}, {})
            }
        }
        compose.waitForIdle()
        Thread.sleep(300)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(outDir, "edit.png").path)
    }
}

private object NoopStorage : ImageStorage {
    override fun delete(path: String) = Unit
}

private object NoopDao : CardDao {
    override fun observeAll(): Flow<List<CardEntity>> = flowOf(emptyList())
    override suspend fun getAll(): List<CardEntity> = emptyList()
    override suspend fun findById(id: Long): CardEntity? = null
    override suspend fun findSame(setCode: String, number: String, condition: String, excludeId: Long): CardEntity? = null
    override suspend fun upsert(card: CardEntity): Long = 1
    override suspend fun update(card: CardEntity) = Unit
    override suspend fun delete(card: CardEntity) = Unit
}
