package app.cardbinder.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.cardbinder.model.Card
import app.cardbinder.model.CardCondition
import app.cardbinder.model.CardKind

@Entity(
    tableName = "cards",
    indices = [Index(value = ["setCode", "number", "condition"])],
)
data class CardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val setCode: String,
    val number: String,
    val rarity: String,
    val kind: String,
    val condition: String,
    val quantity: Int,
    val price: Int?,
    val note: String,
    val imagePath: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

fun CardEntity.toModel() = Card(
    id = id,
    name = name,
    setCode = setCode,
    number = number,
    rarity = rarity,
    kind = CardKind.fromName(kind),
    condition = CardCondition.fromName(condition),
    quantity = quantity,
    price = price,
    note = note,
    imagePath = imagePath,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun Card.toEntity() = CardEntity(
    id = id,
    name = name,
    setCode = setCode,
    number = number,
    rarity = rarity,
    kind = kind.name,
    condition = condition.name,
    quantity = quantity,
    price = price,
    note = note,
    imagePath = imagePath,
    createdAt = createdAt,
    updatedAt = updatedAt,
)
