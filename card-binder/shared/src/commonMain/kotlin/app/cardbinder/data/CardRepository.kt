package app.cardbinder.data

import app.cardbinder.model.Card
import app.cardbinder.platform.ImageStorage
import app.cardbinder.platform.currentTimeMillis
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 保存結果。既存カードに枚数を加算した場合は [merged] = true。 */
data class SaveResult(val card: Card, val merged: Boolean)

class CardRepository(
    private val dao: CardDao,
    private val imageStorage: ImageStorage,
) {
    fun observeCards(): Flow<List<Card>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    suspend fun getAll(): List<Card> = dao.getAll().map { it.toModel() }

    suspend fun find(id: Long): Card? = dao.findById(id)?.toModel()

    /**
     * 新規カードを保存する。弾・番号・状態が同じカードが既にあれば枚数を加算する。
     * 加算時、既存に画像・価格・名前などが無ければ新しい値で補完する。
     */
    suspend fun addOrMerge(input: Card): SaveResult {
        val now = currentTimeMillis()
        val card = input.normalized()
        val same = if (card.setCode.isNotBlank() && card.number.isNotBlank()) {
            dao.findSame(card.setCode, card.number, card.condition.name)?.toModel()
        } else {
            null
        }
        if (same != null) {
            val merged = same.copy(
                quantity = same.quantity + card.quantity,
                name = same.name.ifBlank { card.name },
                rarity = same.rarity.ifBlank { card.rarity },
                kind = if (same.kind == app.cardbinder.model.CardKind.UNKNOWN) card.kind else same.kind,
                price = card.price ?: same.price,
                note = listOf(same.note, card.note).filter { it.isNotBlank() }.distinct().joinToString("\n"),
                imagePath = same.imagePath ?: card.imagePath,
                updatedAt = now,
            )
            dao.update(merged.toEntity())
            // 既存画像を使う場合、今回撮影分は不要なので消す
            if (merged.imagePath != card.imagePath) card.imagePath?.let { imageStorage.delete(it) }
            return SaveResult(merged, merged = true)
        }
        val toInsert = card.copy(id = 0, createdAt = now, updatedAt = now)
        val id = dao.upsert(toInsert.toEntity())
        return SaveResult(toInsert.copy(id = id), merged = false)
    }

    /** 既存カードの更新。編集の結果、別の行と弾・番号・状態が一致したらその行へ統合する。 */
    suspend fun update(input: Card): SaveResult {
        val now = currentTimeMillis()
        val card = input.normalized()
        val same = if (card.setCode.isNotBlank() && card.number.isNotBlank()) {
            dao.findSame(card.setCode, card.number, card.condition.name, excludeId = card.id)?.toModel()
        } else {
            null
        }
        if (same != null) {
            val merged = same.copy(
                quantity = same.quantity + card.quantity,
                imagePath = same.imagePath ?: card.imagePath,
                price = card.price ?: same.price,
                updatedAt = now,
            )
            dao.update(merged.toEntity())
            dao.delete(card.toEntity())
            if (merged.imagePath != card.imagePath) card.imagePath?.let { imageStorage.delete(it) }
            return SaveResult(merged, merged = true)
        }
        val updated = card.copy(updatedAt = now)
        dao.update(updated.toEntity())
        return SaveResult(updated, merged = false)
    }

    /** 削除（取り消し用に画像ファイルはまだ消さない）。 */
    suspend fun delete(card: Card) {
        dao.delete(card.toEntity())
    }

    /** 取り消し：同じ ID のまま復元。 */
    suspend fun restore(card: Card) {
        dao.upsert(card.toEntity())
    }

    /** 取り消し期限が過ぎた削除の後片付け。 */
    fun purgeImage(card: Card) {
        card.imagePath?.let { imageStorage.delete(it) }
    }

    private fun Card.normalized(): Card = copy(
        name = name.trim(),
        setCode = setCode.trim(),
        number = number.trim().replace(" ", ""),
        rarity = rarity.trim().uppercase(),
        note = note.trim(),
        quantity = quantity.coerceAtLeast(1),
    )
}
